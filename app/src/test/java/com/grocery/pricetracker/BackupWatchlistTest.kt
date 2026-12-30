package com.grocery.pricetracker

import com.grocery.pricetracker.data.Backup
import com.grocery.pricetracker.data.Barcode
import com.grocery.pricetracker.data.PriceSnapshot
import com.grocery.pricetracker.data.Product
import com.grocery.pricetracker.data.WatchItem
import com.grocery.pricetracker.model.Store
import com.grocery.pricetracker.model.UnitType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupWatchlistTest {
    @Test
    fun roundTripsWatchlistAndSnapshots() {
        val json = Backup.export(
            products = listOf(Product(1, "Milk", "milk", UnitType.EACH, 1L)),
            purchases = emptyList(),
            lines = emptyList(),
            barcodes = listOf(Barcode("123", 1)),
            shelfChecks = emptyList(),
            aliases = emptyList(),
            watchlist = listOf(
                WatchItem(9, 1, Store.COLES, "439693", null, 175, true, 2L),
            ),
            snapshots = listOf(
                PriceSnapshot(3, 9, 1, Store.COLES, 10L, 5L, 350, 700, 175, "PER_1L", "1/2 Price", "coles_catalogue"),
            ),
        )
        val parsed = Backup.parse(json)
        assertEquals(1, parsed.watchlist.size)
        assertEquals(Store.COLES, parsed.watchlist[0].store)
        assertEquals(175L, parsed.watchlist[0].targetUnitPriceCents)
        assertEquals(1, parsed.snapshots.size)
        assertEquals("PER_1L", parsed.snapshots[0].unitBasis)
        assertEquals(700L, parsed.snapshots[0].wasPriceCents)
    }

    @Test
    fun olderBackupWithoutWatchlistStillParses() {
        val json = """
            {
              "format":"grocery-price-tracker",
              "version":1,
              "products":[{"id":1,"name":"Milk","normalizedName":"milk","unitType":"EACH","createdAt":1,"imageUrl":null,"imagePath":null}],
              "purchases":[],
              "lines":[],
              "barcodes":[],
              "shelfChecks":[],
              "aliases":[]
            }
        """.trimIndent()
        val parsed = Backup.parse(json)
        assertTrue(parsed.watchlist.isEmpty())
        assertTrue(parsed.snapshots.isEmpty())
        assertEquals(1, parsed.products.size)
    }
}
