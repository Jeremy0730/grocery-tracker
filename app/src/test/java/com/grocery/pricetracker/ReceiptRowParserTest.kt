package com.grocery.pricetracker

import com.grocery.pricetracker.domain.ReceiptRow
import com.grocery.pricetracker.domain.ReceiptRowParser
import com.grocery.pricetracker.model.UnitType
import org.junit.Assert.assertEquals
import org.junit.Test

class ReceiptRowParserTest {
    @Test
    fun weightBeforeAndAfter() {
        val items = ReceiptRowParser.parse(
            listOf(
                ReceiptRow("WW Full Cream Milk 3L", "4.65"),
                ReceiptRow("Qty 2 @ \$2.50 each", ""),
                ReceiptRow("Arnott's Tim Tam Original 200g", "5.00"),
                ReceiptRow("Bananas Cavendish", ""),
                ReceiptRow("0.512 kg NET @ \$3.90/kg", "2.00"),
                ReceiptRow("Lindt Excellence 100g", "6.00"),
                ReceiptRow("PRICE REDUCED", "-1.50"),
                ReceiptRow("SUBTOTAL", "17.65"),
                ReceiptRow("TOTAL", "16.15"),
            ),
        )
        items.forEach { println(it) }
        assertEquals(4, items.size)
        assertEquals(465L, items[0].lineTotalCents)
        assertEquals(2.0, items[1].quantity, 1e-9)
        assertEquals(250L, items[1].unitPriceCents)
        assertEquals("Bananas Cavendish", items[2].name)
        assertEquals(UnitType.KG, items[2].unitType)
        assertEquals(390L, items[2].unitPriceCents)
        assertEquals(200L, items[2].lineTotalCents)
        assertEquals(450L, items[3].lineTotalCents)
    }
}
