package com.grocery.pricetracker

import com.grocery.pricetracker.domain.LayoutParser
import com.grocery.pricetracker.domain.OcrBox
import com.grocery.pricetracker.domain.OcrPage
import com.grocery.pricetracker.model.UnitType
import org.junit.Assert.assertEquals
import org.junit.Test

class LayoutParserTest {
    private fun b(text: String, left: Int, cy: Int, right: Int, h: Int = 22) =
        OcrBox(text, left, cy - h / 2, right, cy + h / 2)

    private fun s(text: String, left: Int, cy: Int, right: Int) = b(text, left, cy, right, 14)

    @Test
    fun colesScreenshot() {
        val boxes = listOf(
            b("Your items", 78, 109, 212), b("Options", 483, 109, 555),
            s("Purchased", 22, 220, 108), s("9 items", 503, 220, 560),
            b("Coles Simply Cling Wrap 60M", 83, 279, 350), s("% *", 352, 270, 380), b("$1.50", 512, 278, 560),
            b("Bananas per kg", 83, 344, 222), s("0.871 Kg @ $3.50/Kg", 83, 367, 217), b("$3.05", 512, 354, 560),
            b("Coles Free Range Eggs 12 Pack 700g", 83, 432, 418), b("$6.70", 512, 432, 560),
            b("Chobani Greek Yogurt Passionfruit 160g", 83, 509, 440), s("Chobani", 26, 514, 56), b("$3.24", 512, 509, 560),
            b("YoPro High Protein Yoghurt No Added Sugar", 83, 576, 478), b("$2.50", 512, 590, 560),
            b("Limited Edition 160g *", 83, 608, 285),
            b("Tomatoes Gourmet per kg *", 83, 669, 333), s("0.421 Kg @ $3.90/Kg", 83, 692, 217), b("$1.64", 512, 677, 560),
            b("Orange Navel per kg *", 83, 750, 285), s("1.566 Kg @ $3.90/Kg", 83, 774, 217), b("$6.11", 510, 758, 560),
            b("Coles Bean Shoots Prepacked 350g", 83, 838, 398), b("$2.90", 512, 838, 560),
            b("KB's Raw Prawn Tail Off 1Kg *", 83, 914, 345), b("$26.00", 500, 914, 560),
            s("% Taxable items * Specials", 22, 985, 242),
        )
        val items = LayoutParser.parse(OcrPage(582, 1280, boxes))!!
        items.forEach { println(it) }
        assertEquals(9, items.size)
        assertEquals("Coles Simply Cling Wrap 60M", items[0].name)
        assertEquals("Chobani Greek Yogurt Passionfruit 160g", items[3].name)
        assertEquals(UnitType.KG, items[1].unitType)
        assertEquals(0.871, items[1].quantity, 1e-9)
        assertEquals(350L, items[1].unitPriceCents)
        assertEquals(305L, items[1].lineTotalCents)
        assertEquals("YoPro High Protein Yoghurt No Added Sugar Limited Edition 160g", items[4].name)
        assertEquals(250L, items[4].lineTotalCents)
        assertEquals(UnitType.EACH, items[8].unitType)
        assertEquals("KB's Raw Prawn Tail Off 1Kg", items[8].name)
        assertEquals(2600L, items[8].lineTotalCents)
    }
}
