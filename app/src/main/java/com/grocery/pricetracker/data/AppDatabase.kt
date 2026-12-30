package com.grocery.pricetracker.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        Product::class,
        Purchase::class,
        PurchaseLine::class,
        Barcode::class,
        ShelfCheck::class,
        IgnoredReceipt::class,
        ProductAlias::class,
        WatchItem::class,
        PriceSnapshot::class,
    ],
    version = 11,
    exportSchema = false,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun trackerDao(): TrackerDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE purchases ADD COLUMN externalId TEXT")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE products ADD COLUMN imagePath TEXT")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE products ADD COLUMN imageUrl TEXT")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `ignored_receipts` " +
                        "(`externalId` TEXT NOT NULL, `deletedAt` INTEGER NOT NULL, PRIMARY KEY(`externalId`))",
                )
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `product_aliases` (`normalizedName` TEXT NOT NULL, " +
                        "`productId` INTEGER NOT NULL, `name` TEXT NOT NULL, PRIMARY KEY(`normalizedName`), " +
                        "FOREIGN KEY(`productId`) REFERENCES `products`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_product_aliases_productId` ON `product_aliases` (`productId`)")
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE purchases ADD COLUMN storeName TEXT")
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `watchlist` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`productId` INTEGER NOT NULL, `store` TEXT NOT NULL, `catalogueId` TEXT, " +
                        "`catalogueSlug` TEXT, `targetUnitPriceCents` INTEGER, `enabled` INTEGER NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`productId`) REFERENCES `products`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_watchlist_productId` ON `watchlist` (`productId`)")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_watchlist_productId_store` " +
                        "ON `watchlist` (`productId`, `store`)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `price_snapshots` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`watchId` INTEGER NOT NULL, `productId` INTEGER NOT NULL, `store` TEXT NOT NULL, " +
                        "`capturedAt` INTEGER NOT NULL, `weekStart` INTEGER NOT NULL, `priceCents` INTEGER NOT NULL, " +
                        "`wasPriceCents` INTEGER, `unitPriceCents` INTEGER NOT NULL, `unitBasis` TEXT NOT NULL, " +
                        "`promoLabel` TEXT, `source` TEXT NOT NULL, " +
                        "FOREIGN KEY(`watchId`) REFERENCES `watchlist`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, " +
                        "FOREIGN KEY(`productId`) REFERENCES `products`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_price_snapshots_watchId` ON `price_snapshots` (`watchId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_price_snapshots_productId` ON `price_snapshots` (`productId`)")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_price_snapshots_watchId_store_weekStart` " +
                        "ON `price_snapshots` (`watchId`, `store`, `weekStart`)",
                )
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Earlier versions stored Coles weighted per-each estimates (e.g. $0.68 for a banana)
                // under unitBasis = PER_KG. Drop those polluted online rows so historical lows and
                // target-price alerts re-populate cleanly with real per-kg prices on next sync.
                db.execSQL(
                    "DELETE FROM price_snapshots WHERE source = 'coles_catalogue' AND unitBasis = 'PER_KG'",
                )
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE price_snapshots ADD COLUMN storeCode TEXT")
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS price_snapshots_new (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        watchId INTEGER NOT NULL,
                        productId INTEGER NOT NULL,
                        store TEXT NOT NULL,
                        capturedAt INTEGER NOT NULL,
                        weekStart INTEGER NOT NULL,
                        priceCents INTEGER NOT NULL,
                        wasPriceCents INTEGER,
                        unitPriceCents INTEGER NOT NULL,
                        unitBasis TEXT NOT NULL,
                        promoLabel TEXT,
                        source TEXT NOT NULL,
                        storeCode TEXT NOT NULL DEFAULT '',
                        FOREIGN KEY(watchId) REFERENCES watchlist(id) ON UPDATE NO ACTION ON DELETE CASCADE,
                        FOREIGN KEY(productId) REFERENCES products(id) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT INTO price_snapshots_new (
                        id, watchId, productId, store, capturedAt, weekStart,
                        priceCents, wasPriceCents, unitPriceCents, unitBasis, promoLabel, source, storeCode
                    )
                    SELECT
                        id, watchId, productId, store, capturedAt, weekStart,
                        priceCents, wasPriceCents, unitPriceCents, unitBasis, promoLabel, source,
                        COALESCE(storeCode, '')
                    FROM price_snapshots
                    """.trimIndent(),
                )
                db.execSQL("DROP TABLE price_snapshots")
                db.execSQL("ALTER TABLE price_snapshots_new RENAME TO price_snapshots")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_price_snapshots_watchId ON price_snapshots (watchId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_price_snapshots_productId ON price_snapshots (productId)")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_price_snapshots_watchId_store_weekStart_storeCode " +
                        "ON price_snapshots (watchId, store, weekStart, storeCode)",
                )
            }
        }

        @Volatile
        private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "grocery-prices.db",
                ).addMigrations(
                    MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5,
                    MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11,
                ).build().also { instance = it }
            }
        }
    }
}
