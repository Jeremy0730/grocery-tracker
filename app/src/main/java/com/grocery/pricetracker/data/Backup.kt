package com.grocery.pricetracker.data

import com.grocery.pricetracker.DatePrefs
import com.grocery.pricetracker.R
import com.grocery.pricetracker.str
import com.grocery.pricetracker.model.Store
import com.grocery.pricetracker.model.UnitType
import org.json.JSONArray
import org.json.JSONObject

data class BackupData(
    val products: List<Product>,
    val purchases: List<Purchase>,
    val lines: List<PurchaseLine>,
    val barcodes: List<Barcode>,
    val shelfChecks: List<ShelfCheck>,
    val aliases: List<ProductAlias> = emptyList(),
    val watchlist: List<WatchItem> = emptyList(),
    val snapshots: List<PriceSnapshot> = emptyList(),
    val dateOrder: String? = null,
    val dateSeparator: String? = null,
)

object Backup {
    private const val FORMAT = "grocery-price-tracker"
    private const val VERSION = 1

    fun export(d: BackupData): String =
        export(
            d.products, d.purchases, d.lines, d.barcodes, d.shelfChecks,
            d.aliases, d.watchlist, d.snapshots,
        )

    fun export(
        products: List<Product>,
        purchases: List<Purchase>,
        lines: List<PurchaseLine>,
        barcodes: List<Barcode>,
        shelfChecks: List<ShelfCheck>,
        aliases: List<ProductAlias>,
        watchlist: List<WatchItem> = emptyList(),
        snapshots: List<PriceSnapshot> = emptyList(),
    ): String {
        val root = JSONObject()
        root.put("format", FORMAT)
        root.put("version", VERSION)
        root.put("exportedAt", System.currentTimeMillis())
        root.put("dateOrder", DatePrefs.order.key)
        root.put("dateSeparator", DatePrefs.separator.key)
        root.put("products", JSONArray(products.map {
            JSONObject().put("id", it.id).put("name", it.name).put("normalizedName", it.normalizedName)
                .put("unitType", it.unitType.name).put("createdAt", it.createdAt)
                .put("imageUrl", it.imageUrl ?: JSONObject.NULL)
                .put("imagePath", it.imagePath ?: JSONObject.NULL)
        }))
        root.put("purchases", JSONArray(purchases.map {
            JSONObject().put("id", it.id).put("store", it.store.name).put("purchasedAt", it.purchasedAt)
                .put("imagePaths", it.imagePaths).put("createdAt", it.createdAt)
                .put("externalId", it.externalId ?: JSONObject.NULL)
                .put("storeName", it.storeName ?: JSONObject.NULL)
        }))
        root.put("lines", JSONArray(lines.map {
            JSONObject().put("id", it.id).put("purchaseId", it.purchaseId).put("productId", it.productId)
                .put("rawName", it.rawName).put("quantity", it.quantity).put("unitType", it.unitType.name)
                .put("unitPriceCents", it.unitPriceCents).put("lineTotalCents", it.lineTotalCents)
        }))
        root.put("barcodes", JSONArray(barcodes.map {
            JSONObject().put("code", it.code).put("productId", it.productId)
        }))
        root.put("shelfChecks", JSONArray(shelfChecks.map {
            JSONObject().put("id", it.id).put("productId", it.productId).put("priceCents", it.priceCents)
                .put("unitType", it.unitType.name).put("store", it.store?.name ?: JSONObject.NULL)
                .put("checkedAt", it.checkedAt)
        }))
        root.put("aliases", JSONArray(aliases.map {
            JSONObject().put("normalizedName", it.normalizedName).put("productId", it.productId).put("name", it.name)
        }))
        root.put("watchlist", JSONArray(watchlist.map {
            JSONObject().put("id", it.id).put("productId", it.productId).put("store", it.store.name)
                .put("catalogueId", it.catalogueId ?: JSONObject.NULL)
                .put("catalogueSlug", it.catalogueSlug ?: JSONObject.NULL)
                .put("targetUnitPriceCents", it.targetUnitPriceCents ?: JSONObject.NULL)
                .put("enabled", it.enabled).put("createdAt", it.createdAt)
        }))
        root.put("snapshots", JSONArray(snapshots.map {
            JSONObject().put("id", it.id).put("watchId", it.watchId).put("productId", it.productId)
                .put("store", it.store.name).put("capturedAt", it.capturedAt).put("weekStart", it.weekStart)
                .put("priceCents", it.priceCents)
                .put("wasPriceCents", it.wasPriceCents ?: JSONObject.NULL)
                .put("unitPriceCents", it.unitPriceCents).put("unitBasis", it.unitBasis)
                .put("promoLabel", it.promoLabel ?: JSONObject.NULL)
                .put("source", it.source)
        }))
        return root.toString(2)
    }

    fun parse(json: String): BackupData {
        val root = JSONObject(json)
        require(root.optString("format") == FORMAT) { str(R.string.err_not_backup) }
        fun objects(name: String): List<JSONObject> {
            val arr = root.optJSONArray(name) ?: return emptyList()
            return (0 until arr.length()).map { arr.getJSONObject(it) }
        }
        return BackupData(
            products = objects("products").map {
                Product(it.getLong("id"), it.getString("name"), it.getString("normalizedName"),
                    UnitType.valueOf(it.getString("unitType")), it.getLong("createdAt"),
                    imagePath = if (it.isNull("imagePath")) null else it.optString("imagePath").ifBlank { null },
                    imageUrl = if (it.isNull("imageUrl")) null else it.optString("imageUrl").ifBlank { null })
            },
            purchases = objects("purchases").map {
                Purchase(it.getLong("id"), Store.valueOf(it.getString("store")), it.getLong("purchasedAt"),
                    it.optString("imagePaths"), it.getLong("createdAt"),
                    if (it.isNull("externalId")) null else it.optString("externalId").ifBlank { null },
                    if (!it.has("storeName") || it.isNull("storeName")) null else it.optString("storeName").ifBlank { null })
            },
            lines = objects("lines").map {
                PurchaseLine(it.getLong("id"), it.getLong("purchaseId"), it.getLong("productId"),
                    it.getString("rawName"), it.getDouble("quantity"), UnitType.valueOf(it.getString("unitType")),
                    it.getLong("unitPriceCents"), it.getLong("lineTotalCents"))
            },
            barcodes = objects("barcodes").map { Barcode(it.getString("code"), it.getLong("productId")) },
            shelfChecks = objects("shelfChecks").map {
                ShelfCheck(it.getLong("id"), it.getLong("productId"), it.getLong("priceCents"),
                    UnitType.valueOf(it.getString("unitType")),
                    if (it.isNull("store")) null else Store.valueOf(it.getString("store")),
                    it.getLong("checkedAt"))
            },
            aliases = objects("aliases").map {
                ProductAlias(it.getString("normalizedName"), it.getLong("productId"), it.getString("name"))
            },
            // Missing keys (v7 backups) already yield empty lists.
            watchlist = objects("watchlist").map {
                WatchItem(
                    id = it.getLong("id"),
                    productId = it.getLong("productId"),
                    store = Store.valueOf(it.getString("store")),
                    catalogueId = if (it.isNull("catalogueId")) null else it.optString("catalogueId").ifBlank { null },
                    catalogueSlug = if (it.isNull("catalogueSlug")) null else it.optString("catalogueSlug").ifBlank { null },
                    targetUnitPriceCents = if (it.isNull("targetUnitPriceCents")) null else it.getLong("targetUnitPriceCents"),
                    enabled = it.optBoolean("enabled", true),
                    createdAt = it.getLong("createdAt"),
                )
            },
            snapshots = objects("snapshots").map {
                PriceSnapshot(
                    id = it.getLong("id"),
                    watchId = it.getLong("watchId"),
                    productId = it.getLong("productId"),
                    store = Store.valueOf(it.getString("store")),
                    capturedAt = it.getLong("capturedAt"),
                    weekStart = it.getLong("weekStart"),
                    priceCents = it.getLong("priceCents"),
                    wasPriceCents = if (it.isNull("wasPriceCents")) null else it.getLong("wasPriceCents"),
                    unitPriceCents = it.getLong("unitPriceCents"),
                    unitBasis = it.getString("unitBasis"),
                    promoLabel = if (it.isNull("promoLabel")) null else it.optString("promoLabel").ifBlank { null },
                    source = it.getString("source"),
                )
            },
            dateOrder = root.optString("dateOrder").ifBlank { null },
            dateSeparator = root.optString("dateSeparator").ifBlank { null },
        )
    }
}
