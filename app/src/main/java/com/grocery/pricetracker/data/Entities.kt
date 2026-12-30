package com.grocery.pricetracker.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.grocery.pricetracker.model.Store
import com.grocery.pricetracker.model.UnitType

@Entity(
    tableName = "products",
    indices = [Index(value = ["normalizedName"])],
)
data class Product(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val normalizedName: String,
    val unitType: UnitType,
    val createdAt: Long,
    /** Local file path of the product photo saved in the app. */
    val imagePath: String? = null,
    /** Where the photo comes from (e.g. the Coles image of this product); downloaded later. */
    val imageUrl: String? = null,
)

@Entity(tableName = "purchases")
data class Purchase(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val store: Store,
    val purchasedAt: Long,
    val imagePaths: String = "",
    val createdAt: Long,
    /** Receipt id from an online sync (e.g. "WW:<receiptKey>"), used to skip receipts already imported. */
    val externalId: String? = null,
    /** Branch name from the receipt, such as "Darwin" or "Casuarina". */
    val storeName: String? = null,
)

@Entity(
    tableName = "purchase_lines",
    foreignKeys = [
        ForeignKey(
            entity = Product::class,
            parentColumns = ["id"],
            childColumns = ["productId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = Purchase::class,
            parentColumns = ["id"],
            childColumns = ["purchaseId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("productId"), Index("purchaseId")],
)
data class PurchaseLine(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val purchaseId: Long,
    val productId: Long,
    val rawName: String,
    val quantity: Double,
    val unitType: UnitType,
    val unitPriceCents: Long,
    val lineTotalCents: Long,
)

@Entity(
    tableName = "barcodes",
    foreignKeys = [
        ForeignKey(
            entity = Product::class,
            parentColumns = ["id"],
            childColumns = ["productId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("productId")],
)
data class Barcode(
    @PrimaryKey val code: String,
    val productId: Long,
)

@Entity(
    tableName = "shelf_checks",
    foreignKeys = [
        ForeignKey(
            entity = Product::class,
            parentColumns = ["id"],
            childColumns = ["productId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("productId")],
)
data class ShelfCheck(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val productId: Long,
    val priceCents: Long,
    val unitType: UnitType,
    val store: Store?,
    val checkedAt: Long,
)

data class ProductSummary(
    val id: Long,
    val name: String,
    val normalizedName: String,
    val unitType: UnitType,
    val createdAt: Long,
    val latestUnitPriceCents: Long?,
    val latestUnitType: UnitType?,
    val latestStore: Store?,
    val latestPurchasedAt: Long?,
    val minUnitPriceCents: Long?,
    val maxUnitPriceCents: Long?,
    val purchaseCount: Int,
    val barcodeCount: Int,
    val stores: String?,
    val barcodeText: String?,
    val imagePath: String?,
)

data class PricePoint(
    val lineId: Long,
    val purchaseId: Long,
    val store: Store,
    val purchasedAt: Long,
    val quantity: Double,
    val unitType: UnitType,
    val unitPriceCents: Long,
    val lineTotalCents: Long,
    val rawName: String,
    val imagePaths: String,
)

data class OrderSummary(
    val id: Long,
    val store: Store,
    val purchasedAt: Long,
    val imagePaths: String,
    val itemCount: Int,
    val totalCents: Long,
    val storeName: String?,
)

data class OrderLine(
    val lineId: Long,
    val productId: Long,
    val productName: String,
    val rawName: String,
    val quantity: Double,
    val unitType: UnitType,
    val unitPriceCents: Long,
    val lineTotalCents: Long,
    val imagePath: String?,
)

/** A synced receipt the user deleted: later syncs skip it instead of importing it again. */
@Entity(tableName = "ignored_receipts")
data class IgnoredReceipt(
    @PrimaryKey val externalId: String,
    val deletedAt: Long,
)

/** Another name of a product: order lines with this name are counted as that product. */
@Entity(
    tableName = "product_aliases",
    foreignKeys = [
        ForeignKey(
            entity = Product::class,
            parentColumns = ["id"],
            childColumns = ["productId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("productId")],
)
data class ProductAlias(
    @PrimaryKey val normalizedName: String,
    val productId: Long,
    val name: String,
)

/**
 * A product the shopper wants the half-price radar to watch at one store.
 * [catalogueId] / [catalogueSlug] optionally pin a Coles catalogue row.
 * [targetUnitPriceCents] is the shopper's own "good buy" normalised unit price.
 */
@Entity(
    tableName = "watchlist",
    foreignKeys = [
        ForeignKey(
            entity = Product::class,
            parentColumns = ["id"],
            childColumns = ["productId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("productId"),
        Index(value = ["productId", "store"], unique = true),
    ],
)
data class WatchItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val productId: Long,
    val store: Store,
    val catalogueId: String? = null,
    val catalogueSlug: String? = null,
    val targetUnitPriceCents: Long? = null,
    val enabled: Boolean = true,
    val createdAt: Long,
)

/**
 * One weekly price capture for a watched item.
 * Deduplicated per watch / store / Wednesday week ([weekStart] is that Wednesday's epoch day).
 */
@Entity(
    tableName = "price_snapshots",
    foreignKeys = [
        ForeignKey(
            entity = WatchItem::class,
            parentColumns = ["id"],
            childColumns = ["watchId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = Product::class,
            parentColumns = ["id"],
            childColumns = ["productId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("watchId"),
        Index("productId"),
        Index(value = ["watchId", "store", "weekStart", "storeCode"], unique = true),
    ],
)
data class PriceSnapshot(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val watchId: Long,
    val productId: Long,
    val store: Store,
    val capturedAt: Long,
    /** Epoch day of the Wednesday that starts this specials week. */
    val weekStart: Long,
    val priceCents: Long,
    val wasPriceCents: Long? = null,
    val unitPriceCents: Long,
    /** [com.grocery.pricetracker.domain.UnitBasis] name. */
    val unitBasis: String,
    val promoLabel: String? = null,
    /** `coles_catalogue`, `shelf_check`, or `manual`. */
    val source: String,
    /** Local store ID (e.g. "0404") or "default" when national fallback was used. */
    val storeCode: String = "",
)

data class WatchItemRow(
    val id: Long,
    val productId: Long,
    val store: Store,
    val catalogueId: String?,
    val catalogueSlug: String?,
    val targetUnitPriceCents: Long?,
    val enabled: Boolean,
    val createdAt: Long,
    val productName: String,
    val unitType: UnitType,
    val imagePath: String?,
)


data class ReceiptPriceRow(
    val unitPriceCents: Long,
    val unitType: UnitType,
    val purchasedAt: Long,
    val storeName: String?,
)
