package com.grocery.pricetracker.data

import com.grocery.pricetracker.R
import com.grocery.pricetracker.str
import androidx.room.withTransaction
import com.grocery.pricetracker.domain.normalizeProductName
import com.grocery.pricetracker.model.Store
import com.grocery.pricetracker.model.UnitType
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

data class SavedLine(
    val name: String,
    val productId: Long?,
    val quantity: Double,
    val unitType: UnitType,
    val unitPriceCents: Long,
    val lineTotalCents: Long,
)

sealed interface BarcodeLink {
    data object Saved : BarcodeLink
    data object AlreadyOnProduct : BarcodeLink
    data class UsedByOther(val productName: String) : BarcodeLink
}

sealed interface RenameResult {
    data object Done : RenameResult
    data class Error(val message: String) : RenameResult
    /** Another product already has this name (or alias): offer to merge the two. */
    data class Conflict(val other: Product, val newName: String) : RenameResult
}

data class BarcodeLookup(
    val code: String,
    val product: Product,
    val history: List<PricePoint>,
    val shelf: ShelfCheck?,
)


sealed interface ImportReceiptResult {
    data class Imported(val purchaseId: Long, val itemCount: Int) : ImportReceiptResult
    data class Duplicate(val kind: com.grocery.pricetracker.domain.OrderDedup.MatchKind, val existingId: Long?) : ImportReceiptResult
    data object Empty : ImportReceiptResult
}

class Repository(private val db: AppDatabase) {
    private val dao = db.trackerDao()

    fun observeSummaries(): Flow<List<ProductSummary>> = dao.observeSummaries()

    fun observeProducts(): Flow<List<Product>> = dao.observeProducts()

    fun observeProduct(id: Long): Flow<Product?> = dao.observeProduct(id)

    fun observeHistory(id: Long): Flow<List<PricePoint>> = dao.observeHistory(id)

    fun observeBarcodes(id: Long): Flow<List<Barcode>> = dao.observeBarcodes(id)

    fun observeLatestShelf(id: Long): Flow<ShelfCheck?> = dao.observeLatestShelf(id)

    suspend fun savePurchase(
        store: Store,
        date: LocalDate,
        imagePaths: List<String>,
        lines: List<SavedLine>,
        externalId: String? = null,
        storeName: String? = null,
    ): Long = db.withTransaction {
        val now = System.currentTimeMillis()
        val purchaseId = dao.insertPurchase(
            Purchase(
                store = store,
                purchasedAt = date.toEpochDay(),
                imagePaths = imagePaths.joinToString("\n"),
                createdAt = now,
                externalId = externalId,
                storeName = storeName?.trim()?.ifEmpty { null },
            ),
        )
        for (line in lines) {
            val productId = resolveProduct(line, now)
            dao.insertLine(
                PurchaseLine(
                    purchaseId = purchaseId,
                    productId = productId,
                    rawName = line.name.trim(),
                    quantity = line.quantity,
                    unitType = line.unitType,
                    unitPriceCents = line.unitPriceCents,
                    lineTotalCents = line.lineTotalCents,
                ),
            )
        }
        purchaseId
    }

    private suspend fun resolveProduct(line: SavedLine, now: Long): Long {
        line.productId?.let { return it }
        val normalized = normalizeProductName(line.name)
        findByName(normalized)?.let { return it.id }
        return dao.insertProduct(
            Product(
                name = line.name.trim(),
                normalizedName = normalized,
                unitType = line.unitType,
                createdAt = now,
            ),
        )
    }

    suspend fun createProduct(name: String, unitType: UnitType): Long {
        val normalized = normalizeProductName(name)
        findByName(normalized)?.let { return it.id }
        return dao.insertProduct(
            Product(
                name = name.trim(),
                normalizedName = normalized,
                unitType = unitType,
                createdAt = System.currentTimeMillis(),
            ),
        )
    }

    /** A product by its name or one of its aliases (normalized). */
    private suspend fun findByName(normalized: String): Product? =
        dao.findByNormalized(normalized) ?: dao.findAlias(normalized)?.let { dao.getProduct(it.productId) }

    suspend fun findProductNamed(name: String): Product? = findByName(normalizeProductName(name))

    fun observeAliases(productId: Long): Flow<List<ProductAlias>> = dao.observeAliases(productId)

    fun observeAllAliases(): Flow<List<ProductAlias>> = dao.observeAllAliases()

    suspend fun removeAlias(normalized: String) = dao.deleteAlias(normalized)

    suspend fun renameProduct(id: Long, name: String): RenameResult {
        val trimmed = name.trim()
        if (trimmed.length < 2) return RenameResult.Error(str(R.string.err_name_too_short))
        val normalized = normalizeProductName(trimmed)
        val existing = findByName(normalized)
        if (existing != null && existing.id != id) return RenameResult.Conflict(existing, trimmed)
        db.withTransaction {
            dao.deleteAlias(normalized) // renamed to one of its own aliases
            dao.renameProduct(id, trimmed, normalized)
        }
        return RenameResult.Done
    }

    /**
     * Merges product [dropId] into [keepId]: purchases, barcodes, shelf prices, aliases and radar
     * watches move over, the product gets [mainName], and [aliasName] is kept as its alias.
     * Returns the dropped product's image path when it is no longer used, so the caller can delete
     * the file.
     */
    suspend fun mergeProducts(keepId: Long, dropId: Long, mainName: String, aliasName: String): String? =
        db.withTransaction {
            val keep = dao.getProduct(keepId) ?: return@withTransaction null
            val drop = dao.getProduct(dropId) ?: return@withTransaction null
            dao.moveLines(dropId, keepId)
            dao.moveBarcodes(dropId, keepId)
            dao.moveShelfChecks(dropId, keepId)
            dao.moveAliases(dropId, keepId)
            mergeRadar(dropId, keepId)
            dao.deleteProduct(dropId)
            val mainNormalized = normalizeProductName(mainName)
            dao.deleteAlias(mainNormalized)
            dao.renameProduct(keepId, mainName.trim(), mainNormalized)
            for (n in listOf(aliasName, keep.name, drop.name)) {
                val normalized = normalizeProductName(n)
                if (normalized != mainNormalized && dao.findAlias(normalized) == null) {
                    dao.insertAlias(ProductAlias(normalized, keepId, n.trim()))
                }
            }
            if (keep.imagePath.isNullOrBlank() && !drop.imagePath.isNullOrBlank()) {
                dao.setImagePath(keepId, drop.imagePath)
                null
            } else {
                drop.imagePath?.takeIf { it != keep.imagePath }
            }
        }

    suspend fun deleteProduct(id: Long) = db.withTransaction {
        val purchaseIds = dao.purchaseIdsForProduct(id)
        dao.deleteProduct(id)
        for (purchaseId in purchaseIds) {
            if (dao.countLinesForPurchase(purchaseId) == 0) {
                dao.deletePurchase(purchaseId)
            }
        }
    }

    suspend fun updateLine(
        lineId: Long,
        quantity: Double,
        unitType: UnitType,
        unitPriceCents: Long,
        lineTotalCents: Long,
        date: LocalDate,
    ) = db.withTransaction {
        val line = dao.getLine(lineId) ?: return@withTransaction
        dao.updateLine(
            line.copy(
                quantity = quantity,
                unitType = unitType,
                unitPriceCents = unitPriceCents,
                lineTotalCents = lineTotalCents,
            ),
        )
        dao.updatePurchaseDate(line.purchaseId, date.toEpochDay())
    }

    suspend fun deleteLine(lineId: Long) = db.withTransaction {
        val line = dao.getLine(lineId) ?: return@withTransaction
        dao.deleteLine(lineId)
        if (dao.countLinesForPurchase(line.purchaseId) == 0) {
            dao.deletePurchase(line.purchaseId)
        }
        if (dao.countLinesForProduct(line.productId) == 0 &&
            dao.countBarcodes(line.productId) == 0 &&
            dao.countWatches(line.productId) == 0
        ) {
            dao.deleteProduct(line.productId)
        }
    }

    suspend fun addBarcode(productId: Long, rawCode: String): BarcodeLink {
        val code = rawCode.trim()
        if (code.length < 4) return BarcodeLink.UsedByOther(str(R.string.err_barcode_too_short))
        val existing = dao.findBarcode(code)
        if (existing != null) {
            if (existing.productId == productId) return BarcodeLink.AlreadyOnProduct
            val other = dao.getProduct(existing.productId)
            return BarcodeLink.UsedByOther(other?.name ?: str(R.string.other_product))
        }
        dao.insertBarcode(Barcode(code = code, productId = productId))
        return BarcodeLink.Saved
    }

    suspend fun removeBarcode(code: String) {
        dao.deleteBarcode(code)
    }

    suspend fun lookupBarcode(rawCode: String): BarcodeLookup? {
        val code = rawCode.trim()
        val barcode = dao.findBarcode(code) ?: return null
        val product = dao.getProduct(barcode.productId) ?: return null
        return BarcodeLookup(
            code = code,
            product = product,
            history = dao.history(product.id),
            shelf = dao.latestShelf(product.id),
        )
    }

    suspend fun saveShelf(productId: Long, priceCents: Long, unitType: UnitType, store: Store?) {
        dao.insertShelf(
            ShelfCheck(
                productId = productId,
                priceCents = priceCents,
                unitType = unitType,
                store = store,
                checkedAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun getProduct(id: Long): Product? = dao.getProduct(id)

    suspend fun setProductImage(id: Long, path: String?) = dao.setImagePath(id, path)

    /** Fills in a product photo only when that product does not already have one. */
    suspend fun attachPhotoIfMissing(id: Long, path: String, url: String?) =
        dao.attachPhotoIfMissing(id, path, url)

    /** Writes a group of photos in one transaction, so the product list refreshes once for the group. */
    suspend fun attachPhotosIfMissing(photos: List<Triple<Long, String, String?>>) {
        if (photos.isEmpty()) return
        db.withTransaction {
            photos.forEach { (id, path, url) -> dao.attachPhotoIfMissing(id, path, url) }
        }
    }

    suspend fun productsMissingPhotos(store: Store) = dao.productsMissingPhotos(store)

    suspend fun externalIds(): Set<String> = (dao.externalIds() + dao.ignoredIds()).toSet()

    /** Synced orders that still have no branch, so the next sync can fill the name in. */
    suspend fun externalIdsMissingStore(store: Store): Set<String> =
        dao.externalIdsMissingStore(store).filter { it.isNotBlank() }.toSet()

    /**
     * Saves a synced receipt. Skips it when it has no items, or links it to an order that was
     * imported from a screenshot with the same store, day and total. Returns true if saved.
     */
    suspend fun importSynced(
        store: Store,
        externalId: String,
        date: LocalDate,
        lines: List<SavedLine>,
        storeName: String? = null,
    ): Boolean = importReceipt(
        store = store,
        externalId = externalId,
        date = date,
        timeMinutes = null,
        lines = lines,
        storeName = storeName,
    ) is ImportReceiptResult.Imported

    /**
     * Saves a receipt from any source (WebView sync, e-receipt email/PDF/text, or IMAP) using
     * two-layer deduplication: Layer 1 normalized externalId, Layer 2 content fingerprint.
     */
    suspend fun importReceipt(
        store: Store,
        externalId: String?,
        date: LocalDate,
        timeMinutes: Int? = null,
        lines: List<SavedLine>,
        storeName: String? = null,
    ): ImportReceiptResult {
        if (lines.isEmpty()) return ImportReceiptResult.Empty
        val normalizedId = com.grocery.pricetracker.domain.OrderDedup.normalizeExternalId(store, externalId)
            ?: externalId?.trim()?.ifEmpty { null }
        val total = lines.sumOf { it.lineTotalCents }
        val name = storeName?.trim()?.ifEmpty { null }

        val candidate = com.grocery.pricetracker.domain.OrderDedup.OrderCandidate(
            store = store,
            externalId = normalizedId,
            date = date,
            timeMinutes = timeMinutes,
            totalCents = total,
            lines = lines.map {
                com.grocery.pricetracker.domain.OrderDedup.LineFingerprint(
                    rawName = it.name,
                    lineTotalCents = it.lineTotalCents,
                    quantity = it.quantity,
                )
            },
        )

        val nearbyPurchases = dao.purchasesForStoreInRange(
            store = store,
            fromDay = date.toEpochDay() - 1L,
            toDay = date.toEpochDay() + 1L,
        )
        val byId = normalizedId?.let { dao.findPurchaseByExternalId(it) }
        val allCandidates = LinkedHashMap<Long, Purchase>()
        byId?.let { allCandidates[it.id] = it }
        nearbyPurchases.forEach { allCandidates[it.id] = it }

        val existingOrders = allCandidates.values.map { p ->
            val pLines = dao.linesForPurchase(p.id)
            com.grocery.pricetracker.domain.OrderDedup.ExistingOrder(
                purchaseId = p.id,
                store = p.store,
                externalId = p.externalId,
                date = LocalDate.ofEpochDay(p.purchasedAt),
                timeMinutes = null,
                totalCents = pLines.sumOf { it.lineTotalCents },
                lines = pLines.map {
                    com.grocery.pricetracker.domain.OrderDedup.LineFingerprint(
                        rawName = it.rawName,
                        lineTotalCents = it.lineTotalCents,
                        quantity = it.quantity,
                    )
                },
            )
        }

        val match = com.grocery.pricetracker.domain.OrderDedup.findDuplicate(
            candidate = candidate,
            existingOrders = existingOrders,
            ignoredExternalIds = dao.ignoredIds().toSet(),
        )
        if (match.isDuplicate) {
            val ex = match.existing
            if (ex != null) {
                if (ex.externalId.isNullOrBlank() && normalizedId != null) {
                    dao.setExternalId(ex.purchaseId, normalizedId)
                }
                if (name != null) {
                    dao.setStoreNameById(ex.purchaseId, name)
                }
            }
            return ImportReceiptResult.Duplicate(match.kind, ex?.purchaseId)
        }

        // Legacy fallback: match unsynced screenshot purchase by exact store + day + total
        val unsynced = dao.findUnsyncedPurchase(store, date.toEpochDay(), total)
        if (unsynced != null) {
            if (normalizedId != null) dao.setExternalId(unsynced, normalizedId)
            if (name != null) dao.setStoreNameById(unsynced, name)
            return ImportReceiptResult.Duplicate(
                com.grocery.pricetracker.domain.OrderDedup.MatchKind.CONTENT_FINGERPRINT,
                unsynced,
            )
        }

        val id = savePurchase(store, date, emptyList(), lines, normalizedId, name)
        return ImportReceiptResult.Imported(id, lines.size)
    }

    /** Writes the branch onto an order that was imported earlier. No row yet means nothing to update. */
    suspend fun rememberStore(externalId: String, storeName: String) {
        val name = storeName.trim()
        if (externalId.isBlank() || name.isEmpty()) return
        dao.setStoreName(externalId, name)
    }

    suspend fun deleteOrders(ids: Collection<Long>) {
        for (id in ids) deleteOrder(id)
    }

    /** An order imported earlier (e.g. from a screenshot) that matches a synced receipt. */
    suspend fun findUnsyncedPurchase(store: Store, date: LocalDate, totalCents: Long): Long? =
        dao.findUnsyncedPurchase(store, date.toEpochDay(), totalCents)

    suspend fun linkExternal(purchaseId: Long, externalId: String) = dao.setExternalId(purchaseId, externalId)

    fun observeOrders(): Flow<List<OrderSummary>> = dao.observeOrders()

    fun observePurchase(id: Long): Flow<Purchase?> = dao.observePurchase(id)

    fun observeOrderLines(id: Long): Flow<List<OrderLine>> = dao.observeOrderLines(id)

    suspend fun updateOrder(id: Long, store: Store, date: LocalDate) =
        dao.updatePurchase(id, store, date.toEpochDay())

    /** Deletes the order, its screenshots, and products left with no purchases and no barcode. */
    suspend fun deleteOrder(id: Long) {
        val images = db.withTransaction {
            val purchase = dao.getPurchase(id) ?: return@withTransaction emptyList()
            val productIds = dao.productIdsForPurchase(id)
            purchase.externalId?.let { dao.insertIgnored(IgnoredReceipt(it, System.currentTimeMillis())) }
            dao.deletePurchase(id)
            for (productId in productIds) {
                if (dao.countLinesForProduct(productId) == 0 &&
                    dao.countBarcodes(productId) == 0 &&
                    dao.countWatches(productId) == 0
                ) {
                    dao.deleteProduct(productId)
                }
            }
            purchase.imagePaths.split('\n').filter { it.isNotBlank() }
        }
        images.forEach { java.io.File(it).delete() }
    }

    /** Moves radar rows from [dropId] onto [keepId], folding duplicate store watches. */
    private suspend fun mergeRadar(dropId: Long, keepId: Long) {
        dao.moveSnapshots(dropId, keepId)
        for (watch in dao.watchesForProduct(dropId)) {
            val existing = dao.findWatch(keepId, watch.store)
            if (existing != null) {
                dao.reassignSnapshots(watch.id, existing.id)
                if (existing.targetUnitPriceCents == null && watch.targetUnitPriceCents != null) {
                    dao.setWatchTarget(existing.id, watch.targetUnitPriceCents)
                }
                if (existing.catalogueId.isNullOrBlank() && !watch.catalogueId.isNullOrBlank()) {
                    dao.setWatchCatalogue(existing.id, watch.catalogueId, watch.catalogueSlug)
                }
                dao.deleteWatch(watch.id)
            } else {
                dao.reassignWatchProduct(watch.id, keepId)
            }
        }
    }

    fun observeWatchlist(): Flow<List<WatchItemRow>> = dao.observeWatchlist()

    fun observeWatchForProduct(productId: Long): Flow<List<WatchItem>> = dao.observeWatchForProduct(productId)

    fun observeSnapshots(watchId: Long): Flow<List<PriceSnapshot>> = dao.observeSnapshots(watchId)

    suspend fun snapshotsForWatch(watchId: Long): List<PriceSnapshot> = dao.snapshotsForWatch(watchId)

    suspend fun enabledWatches(): List<WatchItem> = dao.enabledWatches()

    suspend fun getWatch(id: Long): WatchItem? = dao.getWatch(id)

    /** Adds or updates a watch for [productId] at [store]. */
    suspend fun upsertWatch(
        productId: Long,
        store: Store,
        targetUnitPriceCents: Long? = null,
        catalogueId: String? = null,
        catalogueSlug: String? = null,
        enabled: Boolean = true,
    ): Long = db.withTransaction {
        val existing = dao.findWatch(productId, store)
        if (existing != null) {
            dao.updateWatch(
                existing.copy(
                    targetUnitPriceCents = targetUnitPriceCents ?: existing.targetUnitPriceCents,
                    catalogueId = catalogueId ?: existing.catalogueId,
                    catalogueSlug = catalogueSlug ?: existing.catalogueSlug,
                    enabled = enabled,
                ),
            )
            existing.id
        } else {
            dao.insertWatch(
                WatchItem(
                    productId = productId,
                    store = store,
                    catalogueId = catalogueId,
                    catalogueSlug = catalogueSlug,
                    targetUnitPriceCents = targetUnitPriceCents,
                    enabled = enabled,
                    createdAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    suspend fun setWatchTarget(watchId: Long, cents: Long?) = dao.setWatchTarget(watchId, cents)

    suspend fun setWatchEnabled(watchId: Long, enabled: Boolean) = dao.setWatchEnabled(watchId, enabled)

    suspend fun setWatchCatalogue(watchId: Long, catalogueId: String?, catalogueSlug: String?) =
        dao.setWatchCatalogue(watchId, catalogueId, catalogueSlug)

    suspend fun removeWatch(watchId: Long) = dao.deleteWatch(watchId)

    suspend fun removeWatch(productId: Long, store: Store) = dao.deleteWatchForStore(productId, store)

    /**
     * Records one snapshot for the Wednesday week of [capturedAt].
     * A second capture in the same week updates the existing row instead of inserting another.
     * Returns true when a new row was inserted.
     */
    suspend fun recordSnapshot(
        watchId: Long,
        productId: Long,
        store: Store,
        priceCents: Long,
        wasPriceCents: Long?,
        unitPriceCents: Long,
        unitBasis: String,
        promoLabel: String?,
        source: String,
        capturedAt: Long = System.currentTimeMillis(),
        weekStart: Long? = null,
        storeCode: String? = null,
    ): Boolean {
        val week = weekStart ?: run {
            val zone = java.time.ZoneId.of("Australia/Darwin")
            val day = java.time.Instant.ofEpochMilli(capturedAt).atZone(zone).toLocalDate()
            com.grocery.pricetracker.domain.HalfPriceCycle.wednesdayWeekStartEpochDay(day)
        }
        val code = storeCode?.trim().orEmpty()
        return db.withTransaction {
            val existing = dao.snapshotForWeek(watchId, store, week, code)
            if (existing != null) {
                dao.updateSnapshot(
                    existing.copy(
                        capturedAt = capturedAt,
                        priceCents = priceCents,
                        wasPriceCents = wasPriceCents,
                        unitPriceCents = unitPriceCents,
                        unitBasis = unitBasis,
                        promoLabel = promoLabel,
                        source = source,
                        storeCode = code,
                    ),
                )
                false
            } else {
                dao.insertSnapshot(
                    PriceSnapshot(
                        watchId = watchId,
                        productId = productId,
                        store = store,
                        capturedAt = capturedAt,
                        weekStart = week,
                        priceCents = priceCents,
                        wasPriceCents = wasPriceCents,
                        unitPriceCents = unitPriceCents,
                        unitBasis = unitBasis,
                        promoLabel = promoLabel,
                        source = source,
                        storeCode = code,
                    ),
                )
                true
            }
        }
    }

    /**
     * Turns the latest shelf check into a weekly snapshot when online fetch is skipped or blocked.
     * Returns true when a snapshot was written or updated.
     */

    suspend fun receiptStoreNames(store: Store): List<String> = dao.receiptStoreNames(store)

    /**
     * Falls back to the latest receipt unit price when an item's pack size is not listed online.
     */
    suspend fun snapshotFromReceipt(watch: WatchItem): Boolean {
        val latest = dao.latestReceiptPrice(watch.productId, watch.store) ?: return false
        val product = dao.getProduct(watch.productId) ?: return false
        val basis = if (product.unitType == UnitType.KG || latest.unitType == UnitType.KG) {
            com.grocery.pricetracker.domain.UnitBasis.PER_KG
        } else {
            com.grocery.pricetracker.domain.UnitBasis.EACH
        }
        val code = com.grocery.pricetracker.domain.ColesStores.resolve(latest.storeName)?.id
            ?: com.grocery.pricetracker.radar.ColesStorePrefs.STORE_CODE_RECEIPT
        recordSnapshot(
            watchId = watch.id,
            productId = watch.productId,
            store = watch.store,
            priceCents = latest.unitPriceCents,
            wasPriceCents = null,
            unitPriceCents = latest.unitPriceCents,
            unitBasis = basis.name,
            promoLabel = null,
            source = SOURCE_RECEIPT,
            storeCode = code,
        )
        return true
    }

    suspend fun snapshotFromShelf(watch: WatchItem): Boolean {
        val shelf = dao.latestShelf(watch.productId) ?: return false
        if (shelf.store != null && shelf.store != watch.store) return false
        val product = dao.getProduct(watch.productId) ?: return false
        val basis = if (product.unitType == UnitType.KG || shelf.unitType == UnitType.KG) {
            com.grocery.pricetracker.domain.UnitBasis.PER_KG
        } else {
            com.grocery.pricetracker.domain.UnitBasis.EACH
        }
        recordSnapshot(
            watchId = watch.id,
            productId = watch.productId,
            store = watch.store,
            priceCents = shelf.priceCents,
            wasPriceCents = null,
            unitPriceCents = shelf.priceCents,
            unitBasis = basis.name,
            promoLabel = null,
            source = SOURCE_SHELF,
            capturedAt = shelf.checkedAt,
        )
        return true
    }

    suspend fun exportData(): BackupData = db.withTransaction {
        BackupData(
            dao.allProducts(), dao.allPurchases(), dao.allLines(), dao.allBarcodes(), dao.allShelfChecks(),
            dao.allAliases(), dao.allWatchlist(), dao.allSnapshots(),
        )
    }

    /** Replaces every record with the backup's. Returns the number of products imported. */
    suspend fun importData(data: BackupData): Int {
        db.withTransaction {
            dao.clearSnapshots()
            dao.clearWatchlist()
            dao.clearShelfChecks()
            dao.clearAliases()
            dao.clearBarcodes()
            dao.clearLines()
            dao.clearPurchases()
            dao.clearProducts()
            dao.insertProducts(data.products)
            dao.insertPurchases(data.purchases)
            dao.insertLines(data.lines)
            dao.insertBarcodes(data.barcodes)
            dao.insertShelfChecks(data.shelfChecks)
            dao.insertAliases(data.aliases)
            dao.insertWatchlist(data.watchlist)
            dao.insertSnapshots(data.snapshots)
        }
        return data.products.size
    }


    /** Watch IDs that already have an online catalogue snapshot (Coles or Woolworths) for [weekStart]. */
    suspend fun capturedColesWatchIdsForWeek(weekStart: Long): Set<Long> =
        dao.snapshotsForWeek(weekStart)
            .asSequence()
            .filter { it.source == SOURCE_COLES || it.source == SOURCE_WOOLWORTHS }
            .map { it.watchId }
            .toSet()

    /** Watch IDs that have any snapshot (online or shelf fallback) for [weekStart]. */
    suspend fun syncedWatchIdsForWeek(weekStart: Long): Set<Long> =
        dao.snapshotsForWeek(weekStart)
            .asSequence()
            .map { it.watchId }
            .toSet()

    companion object {
        const val SOURCE_COLES = "coles_catalogue"
        const val SOURCE_WOOLWORTHS = "woolworths_catalogue"
        const val SOURCE_SHELF = "shelf_check"
        const val SOURCE_RECEIPT = "receipt_fallback"
        const val SOURCE_MANUAL = "manual"
    }
}


