package com.grocery.pricetracker.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.grocery.pricetracker.model.Store
import kotlinx.coroutines.flow.Flow

@Dao
interface TrackerDao {
    @Query(
        """
        SELECT p.id, p.name, p.normalizedName, p.unitType, p.createdAt,
          (SELECT pl.unitPriceCents FROM purchase_lines pl
            INNER JOIN purchases pu ON pu.id = pl.purchaseId
            WHERE pl.productId = p.id
            ORDER BY pu.purchasedAt DESC, pl.id DESC LIMIT 1) AS latestUnitPriceCents,
          (SELECT pl.unitType FROM purchase_lines pl
            INNER JOIN purchases pu ON pu.id = pl.purchaseId
            WHERE pl.productId = p.id
            ORDER BY pu.purchasedAt DESC, pl.id DESC LIMIT 1) AS latestUnitType,
          (SELECT pu.store FROM purchase_lines pl
            INNER JOIN purchases pu ON pu.id = pl.purchaseId
            WHERE pl.productId = p.id
            ORDER BY pu.purchasedAt DESC, pl.id DESC LIMIT 1) AS latestStore,
          (SELECT pu.purchasedAt FROM purchase_lines pl
            INNER JOIN purchases pu ON pu.id = pl.purchaseId
            WHERE pl.productId = p.id
            ORDER BY pu.purchasedAt DESC, pl.id DESC LIMIT 1) AS latestPurchasedAt,
          (SELECT MIN(pl.unitPriceCents) FROM purchase_lines pl WHERE pl.productId = p.id) AS minUnitPriceCents,
          (SELECT MAX(pl.unitPriceCents) FROM purchase_lines pl WHERE pl.productId = p.id) AS maxUnitPriceCents,
          (SELECT COUNT(*) FROM purchase_lines pl WHERE pl.productId = p.id) AS purchaseCount,
          (SELECT COUNT(*) FROM barcodes b WHERE b.productId = p.id) AS barcodeCount,
          (SELECT GROUP_CONCAT(pu.store) FROM purchase_lines pl
            INNER JOIN purchases pu ON pu.id = pl.purchaseId
            WHERE pl.productId = p.id) AS stores,
          (SELECT GROUP_CONCAT(b.code, ' ') FROM barcodes b WHERE b.productId = p.id) AS barcodeText,
          p.imagePath AS imagePath
        FROM products p
        """,
    )
    fun observeSummaries(): Flow<List<ProductSummary>>

    @Query("SELECT * FROM products ORDER BY name COLLATE NOCASE")
    fun observeProducts(): Flow<List<Product>>

    @Query("SELECT * FROM products WHERE id = :id")
    fun observeProduct(id: Long): Flow<Product?>

    @Query("SELECT * FROM products WHERE id = :id")
    suspend fun getProduct(id: Long): Product?

    @Query("SELECT * FROM products WHERE normalizedName = :name LIMIT 1")
    suspend fun findByNormalized(name: String): Product?

    @Query(
        """
        SELECT pl.id AS lineId, pl.purchaseId AS purchaseId, pu.store AS store,
          pu.purchasedAt AS purchasedAt, pl.quantity AS quantity, pl.unitType AS unitType,
          pl.unitPriceCents AS unitPriceCents, pl.lineTotalCents AS lineTotalCents,
          pl.rawName AS rawName, pu.imagePaths AS imagePaths
        FROM purchase_lines pl
        INNER JOIN purchases pu ON pu.id = pl.purchaseId
        WHERE pl.productId = :productId
        ORDER BY pu.purchasedAt DESC, pl.id DESC
        """,
    )
    fun observeHistory(productId: Long): Flow<List<PricePoint>>

    @Query(
        """
        SELECT pl.id AS lineId, pl.purchaseId AS purchaseId, pu.store AS store,
          pu.purchasedAt AS purchasedAt, pl.quantity AS quantity, pl.unitType AS unitType,
          pl.unitPriceCents AS unitPriceCents, pl.lineTotalCents AS lineTotalCents,
          pl.rawName AS rawName, pu.imagePaths AS imagePaths
        FROM purchase_lines pl
        INNER JOIN purchases pu ON pu.id = pl.purchaseId
        WHERE pl.productId = :productId
        ORDER BY pu.purchasedAt DESC, pl.id DESC
        """,
    )
    suspend fun history(productId: Long): List<PricePoint>

    @Query("SELECT * FROM barcodes WHERE productId = :productId ORDER BY code")
    fun observeBarcodes(productId: Long): Flow<List<Barcode>>

    @Query("SELECT * FROM barcodes WHERE code = :code")
    suspend fun findBarcode(code: String): Barcode?

    @Query("SELECT COUNT(*) FROM barcodes WHERE productId = :productId")
    suspend fun countBarcodes(productId: Long): Int

    @Query("SELECT * FROM shelf_checks WHERE productId = :productId ORDER BY checkedAt DESC LIMIT 1")
    fun observeLatestShelf(productId: Long): Flow<ShelfCheck?>

    @Query("SELECT * FROM shelf_checks WHERE productId = :productId ORDER BY checkedAt DESC LIMIT 1")
    suspend fun latestShelf(productId: Long): ShelfCheck?

    @Query("SELECT * FROM purchase_lines WHERE id = :id")
    suspend fun getLine(id: Long): PurchaseLine?

    @Query("SELECT COUNT(*) FROM purchase_lines WHERE purchaseId = :purchaseId")
    suspend fun countLinesForPurchase(purchaseId: Long): Int

    @Query("SELECT COUNT(*) FROM purchase_lines WHERE productId = :productId")
    suspend fun countLinesForProduct(productId: Long): Int

    @Query("SELECT DISTINCT purchaseId FROM purchase_lines WHERE productId = :productId")
    suspend fun purchaseIdsForProduct(productId: Long): List<Long>

    @Insert
    suspend fun insertProduct(product: Product): Long

    @Insert
    suspend fun insertPurchase(purchase: Purchase): Long

    @Insert
    suspend fun insertLine(line: PurchaseLine): Long

    @Insert
    suspend fun insertBarcode(barcode: Barcode)

    @Insert
    suspend fun insertShelf(check: ShelfCheck)

    @Update
    suspend fun updateLine(line: PurchaseLine)

    @Query("UPDATE products SET name = :name, normalizedName = :normalized WHERE id = :id")
    suspend fun renameProduct(id: Long, name: String, normalized: String)

    @Query("UPDATE purchases SET purchasedAt = :day WHERE id = :id")
    suspend fun updatePurchaseDate(id: Long, day: Long)

    @Query("DELETE FROM purchase_lines WHERE id = :id")
    suspend fun deleteLine(id: Long)

    @Query("DELETE FROM purchases WHERE id = :id")
    suspend fun deletePurchase(id: Long)

    @Query("DELETE FROM products WHERE id = :id")
    suspend fun deleteProduct(id: Long)

    @Query("DELETE FROM barcodes WHERE code = :code")
    suspend fun deleteBarcode(code: String)

    @Query(
        """
        SELECT pu.id AS id, pu.store AS store, pu.purchasedAt AS purchasedAt, pu.imagePaths AS imagePaths,
          COUNT(pl.id) AS itemCount, COALESCE(SUM(pl.lineTotalCents), 0) AS totalCents,
          pu.storeName AS storeName
        FROM purchases pu
        LEFT JOIN purchase_lines pl ON pl.purchaseId = pu.id
        GROUP BY pu.id
        ORDER BY pu.purchasedAt DESC, pu.id DESC
        """,
    )
    fun observeOrders(): Flow<List<OrderSummary>>

    @Query("SELECT * FROM purchases WHERE id = :id")
    fun observePurchase(id: Long): Flow<Purchase?>

    @Query("SELECT * FROM purchases WHERE id = :id")
    suspend fun getPurchase(id: Long): Purchase?

    @Query(
        """
        SELECT pl.id AS lineId, pl.productId AS productId, p.name AS productName, pl.rawName AS rawName,
          pl.quantity AS quantity, pl.unitType AS unitType, pl.unitPriceCents AS unitPriceCents,
          pl.lineTotalCents AS lineTotalCents, p.imagePath AS imagePath
        FROM purchase_lines pl
        INNER JOIN products p ON p.id = pl.productId
        WHERE pl.purchaseId = :purchaseId
        ORDER BY pl.id
        """,
    )
    fun observeOrderLines(purchaseId: Long): Flow<List<OrderLine>>

    @Query("SELECT DISTINCT productId FROM purchase_lines WHERE purchaseId = :purchaseId")
    suspend fun productIdsForPurchase(purchaseId: Long): List<Long>

    @Query("UPDATE purchases SET store = :store, purchasedAt = :day WHERE id = :id")
    suspend fun updatePurchase(id: Long, store: Store, day: Long)

    @Query("SELECT * FROM products") suspend fun allProducts(): List<Product>

    @Query(
        """
        SELECT DISTINCT p.* FROM products p
        INNER JOIN purchase_lines pl ON pl.productId = p.id
        INNER JOIN purchases pu ON pu.id = pl.purchaseId
        WHERE pu.store = :store AND (p.imagePath IS NULL OR p.imagePath = '')
        """,
    )
    suspend fun productsMissingPhotos(store: Store): List<Product>
    @Query("SELECT * FROM purchases") suspend fun allPurchases(): List<Purchase>
    @Query("SELECT * FROM purchase_lines") suspend fun allLines(): List<PurchaseLine>
    @Query("SELECT * FROM barcodes") suspend fun allBarcodes(): List<Barcode>
    @Query("SELECT * FROM shelf_checks") suspend fun allShelfChecks(): List<ShelfCheck>

    @Query("DELETE FROM shelf_checks") suspend fun clearShelfChecks()
    @Query("DELETE FROM barcodes") suspend fun clearBarcodes()
    @Query("DELETE FROM purchase_lines") suspend fun clearLines()
    @Query("DELETE FROM purchases") suspend fun clearPurchases()
    @Query("DELETE FROM products") suspend fun clearProducts()

    @Insert suspend fun insertProducts(items: List<Product>)
    @Insert suspend fun insertPurchases(items: List<Purchase>)
    @Insert suspend fun insertLines(items: List<PurchaseLine>)
    @Insert suspend fun insertBarcodes(items: List<Barcode>)
    @Insert suspend fun insertShelfChecks(items: List<ShelfCheck>)

    @Query("SELECT * FROM product_aliases WHERE normalizedName = :name")
    suspend fun findAlias(name: String): ProductAlias?

    @Query("SELECT * FROM product_aliases WHERE productId = :productId ORDER BY name COLLATE NOCASE")
    fun observeAliases(productId: Long): Flow<List<ProductAlias>>

    @Query("SELECT * FROM product_aliases")
    fun observeAllAliases(): Flow<List<ProductAlias>>

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun insertAlias(alias: ProductAlias)

    @Query("DELETE FROM product_aliases WHERE normalizedName = :name")
    suspend fun deleteAlias(name: String)

    @Query("SELECT * FROM product_aliases") suspend fun allAliases(): List<ProductAlias>
    @Query("DELETE FROM product_aliases") suspend fun clearAliases()
    @Insert suspend fun insertAliases(items: List<ProductAlias>)

    @Query("UPDATE purchase_lines SET productId = :keep WHERE productId = :drop")
    suspend fun moveLines(drop: Long, keep: Long)

    @Query("UPDATE barcodes SET productId = :keep WHERE productId = :drop")
    suspend fun moveBarcodes(drop: Long, keep: Long)

    @Query("UPDATE shelf_checks SET productId = :keep WHERE productId = :drop")
    suspend fun moveShelfChecks(drop: Long, keep: Long)

    @Query("UPDATE product_aliases SET productId = :keep WHERE productId = :drop")
    suspend fun moveAliases(drop: Long, keep: Long)

    @Query("SELECT externalId FROM purchases WHERE externalId IS NOT NULL")
    suspend fun externalIds(): List<String>

    @Query(
        """
        SELECT externalId FROM purchases
        WHERE store = :store AND externalId IS NOT NULL AND externalId != ''
          AND (storeName IS NULL OR TRIM(storeName) = '')
        """,
    )
    suspend fun externalIdsMissingStore(store: Store): List<String>

    @Query(
        """
        SELECT pu.id FROM purchases pu
        LEFT JOIN purchase_lines pl ON pl.purchaseId = pu.id
        WHERE pu.externalId IS NULL AND pu.store = :store AND pu.purchasedAt = :day
        GROUP BY pu.id
        HAVING COALESCE(SUM(pl.lineTotalCents), 0) = :totalCents
        LIMIT 1
        """,
    )
    suspend fun findUnsyncedPurchase(store: Store, day: Long, totalCents: Long): Long?

    @Query("UPDATE purchases SET externalId = :externalId WHERE id = :id")
    suspend fun setExternalId(id: Long, externalId: String)

    @Query("UPDATE purchases SET storeName = :storeName WHERE externalId = :externalId")
    suspend fun setStoreName(externalId: String, storeName: String)

    @Query("UPDATE products SET imagePath = :path WHERE id = :id")
    suspend fun setImagePath(id: Long, path: String?)

    @Query(
        """
        UPDATE products SET imagePath = :path, imageUrl = :url
        WHERE id = :id AND (imagePath IS NULL OR imagePath = '')
        """,
    )
    suspend fun attachPhotoIfMissing(id: Long, path: String, url: String?)

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun insertIgnored(item: IgnoredReceipt)

    @Query("SELECT externalId FROM ignored_receipts")
    suspend fun ignoredIds(): List<String>

    @Query(
        """
        SELECT w.id AS id, w.productId AS productId, w.store AS store, w.catalogueId AS catalogueId,
          w.catalogueSlug AS catalogueSlug, w.targetUnitPriceCents AS targetUnitPriceCents,
          w.enabled AS enabled, w.createdAt AS createdAt, p.name AS productName, p.unitType AS unitType,
          p.imagePath AS imagePath
        FROM watchlist w
        INNER JOIN products p ON p.id = w.productId
        ORDER BY p.name COLLATE NOCASE
        """,
    )
    fun observeWatchlist(): Flow<List<WatchItemRow>>

    @Query("SELECT * FROM watchlist WHERE productId = :productId")
    fun observeWatchForProduct(productId: Long): Flow<List<WatchItem>>

    @Query("SELECT * FROM watchlist WHERE productId = :productId AND store = :store LIMIT 1")
    suspend fun findWatch(productId: Long, store: Store): WatchItem?

    @Query("SELECT * FROM watchlist WHERE id = :id")
    suspend fun getWatch(id: Long): WatchItem?

    @Query("SELECT * FROM watchlist WHERE enabled = 1")
    suspend fun enabledWatches(): List<WatchItem>

    @Insert
    suspend fun insertWatch(item: WatchItem): Long

    @Update
    suspend fun updateWatch(item: WatchItem)

    @Query("UPDATE watchlist SET targetUnitPriceCents = :cents WHERE id = :id")
    suspend fun setWatchTarget(id: Long, cents: Long?)

    @Query("UPDATE watchlist SET enabled = :enabled WHERE id = :id")
    suspend fun setWatchEnabled(id: Long, enabled: Boolean)

    @Query(
        """
        UPDATE watchlist SET catalogueId = :catalogueId, catalogueSlug = :catalogueSlug
        WHERE id = :id
        """,
    )
    suspend fun setWatchCatalogue(id: Long, catalogueId: String?, catalogueSlug: String?)

    @Query("DELETE FROM watchlist WHERE id = :id")
    suspend fun deleteWatch(id: Long)

    @Query("DELETE FROM watchlist WHERE productId = :productId AND store = :store")
    suspend fun deleteWatchForStore(productId: Long, store: Store)

    @Query("SELECT * FROM price_snapshots WHERE watchId = :watchId ORDER BY weekStart DESC, capturedAt DESC")
    fun observeSnapshots(watchId: Long): Flow<List<PriceSnapshot>>

    @Query("SELECT * FROM price_snapshots WHERE watchId = :watchId ORDER BY weekStart ASC, capturedAt ASC")
    suspend fun snapshotsForWatch(watchId: Long): List<PriceSnapshot>

    @Query("SELECT * FROM price_snapshots WHERE productId = :productId ORDER BY weekStart DESC")
    suspend fun snapshotsForProduct(productId: Long): List<PriceSnapshot>

    @Query(
        """
        SELECT * FROM price_snapshots
        WHERE watchId = :watchId AND store = :store AND weekStart = :weekStart AND storeCode = :storeCode
        LIMIT 1
        """,
    )
    suspend fun snapshotForWeek(watchId: Long, store: Store, weekStart: Long, storeCode: String): PriceSnapshot?

    @Query(
        """
        SELECT storeName FROM purchases
        WHERE store = :store AND storeName IS NOT NULL AND TRIM(storeName) != ''
        """,
    )
    suspend fun receiptStoreNames(store: Store): List<String>

    @Query(
        """
        SELECT pl.unitPriceCents AS unitPriceCents, pl.unitType AS unitType,
               pu.purchasedAt AS purchasedAt, pu.storeName AS storeName
        FROM purchase_lines pl
        INNER JOIN purchases pu ON pu.id = pl.purchaseId
        WHERE pl.productId = :productId AND pu.store = :store AND pl.unitPriceCents > 0
        ORDER BY pu.purchasedAt DESC, pl.id DESC
        LIMIT 1
        """,
    )
    suspend fun latestReceiptPrice(productId: Long, store: Store): ReceiptPriceRow?

    @Insert
    suspend fun insertSnapshot(snapshot: PriceSnapshot): Long

    @Update
    suspend fun updateSnapshot(snapshot: PriceSnapshot)

    @Query("SELECT COUNT(*) FROM watchlist WHERE productId = :productId")
    suspend fun countWatches(productId: Long): Int

    @Query("SELECT * FROM watchlist") suspend fun allWatchlist(): List<WatchItem>
    @Query("SELECT * FROM price_snapshots") suspend fun allSnapshots(): List<PriceSnapshot>
    @Query("DELETE FROM price_snapshots") suspend fun clearSnapshots()
    @Query("DELETE FROM watchlist") suspend fun clearWatchlist()
    @Insert suspend fun insertWatchlist(items: List<WatchItem>)
    @Insert suspend fun insertSnapshots(items: List<PriceSnapshot>)

    @Query("SELECT * FROM watchlist WHERE productId = :productId")
    suspend fun watchesForProduct(productId: Long): List<WatchItem>

    @Query("UPDATE price_snapshots SET watchId = :keepWatch WHERE watchId = :dropWatch")
    suspend fun reassignSnapshots(dropWatch: Long, keepWatch: Long)

    @Query("UPDATE price_snapshots SET productId = :keep WHERE productId = :drop")
    suspend fun moveSnapshots(drop: Long, keep: Long)

    @Query("UPDATE watchlist SET productId = :keep WHERE id = :watchId")
    suspend fun reassignWatchProduct(watchId: Long, keep: Long)

    @Query("SELECT * FROM purchases WHERE store = :store AND purchasedAt BETWEEN :fromDay AND :toDay")
    suspend fun purchasesForStoreInRange(store: Store, fromDay: Long, toDay: Long): List<Purchase>

    @Query("SELECT * FROM purchase_lines WHERE purchaseId = :purchaseId")
    suspend fun linesForPurchase(purchaseId: Long): List<PurchaseLine>

    @Query("SELECT * FROM purchases WHERE externalId = :externalId LIMIT 1")
    suspend fun findPurchaseByExternalId(externalId: String): Purchase?

    @Query("UPDATE purchases SET storeName = :storeName WHERE id = :id AND (storeName IS NULL OR storeName = '')")
    suspend fun setStoreNameById(id: Long, storeName: String)

    @Query("SELECT * FROM price_snapshots WHERE weekStart = :weekStart")
    suspend fun snapshotsForWeek(weekStart: Long): List<PriceSnapshot>
}
