package com.grocery.pricetracker

import com.grocery.pricetracker.domain.UnitBasis
import com.grocery.pricetracker.domain.UnitPrice
import com.grocery.pricetracker.model.UnitType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class UnitPriceTest {
    @Test
    fun parsesGramsAndNormalisesToPer100g() {
        val pack = UnitPrice.parsePackSize("Cadbury Dairy Milk 180g")
        assertNotNull(pack)
        assertEquals(180.0, pack!!.amount, 0.001)
        assertEquals(1, pack.packCount)
        val n = UnitPrice.normalise(550, "180g")
        // $5.50 / 180g → $3.055…/100g → 306¢
        assertEquals(UnitBasis.PER_100G, n.basis)
        assertEquals(306L, n.cents)
    }

    @Test
    fun parsesLitresAndNormalisesToPer1L() {
        val n = UnitPrice.normalise(450, "1.25L")
        // $4.50 / 1.25L → $3.60/1L
        assertEquals(UnitBasis.PER_1L, n.basis)
        assertEquals(360L, n.cents)
    }

    @Test
    fun parsesMultiPackBottles() {
        val pack = UnitPrice.parsePackSize("6x375ml")
        assertNotNull(pack)
        assertEquals(375.0, pack!!.amount, 0.001)
        assertEquals(6, pack.packCount)
        val n = UnitPrice.normalise(1200, "6x375ml")
        // $12 / 2250ml → $5.333…/1L → 533¢
        assertEquals(UnitBasis.PER_1L, n.basis)
        assertEquals(533L, n.cents)
    }

    @Test
    fun parsesKgAsGrams() {
        val pack = UnitPrice.parsePackSize("1.5kg")
        assertNotNull(pack)
        assertEquals(1500.0, pack!!.amount, 0.001)
        val n = UnitPrice.normalise(600, "1.5kg")
        assertEquals(UnitBasis.PER_100G, n.basis)
        assertEquals(40L, n.cents)
    }

    @Test
    fun fallsBackToEachOrKgWhenSizeUnknown() {
        assertEquals(UnitBasis.EACH, UnitPrice.normalise(299, null, UnitType.EACH).basis)
        assertEquals(UnitBasis.PER_KG, UnitPrice.normalise(1299, "bananas", UnitType.KG).basis)
        assertNull(UnitPrice.parsePackSize("loose bananas"))
    }

    @Test
    fun prefersCatalogueUnitPrice() {
        val n = UnitPrice.normalise(
            priceCents = 550,
            sizeText = "180g",
            catalogueUnitCents = 306,
            catalogueUnitMeasure = "100g",
        )
        assertEquals(UnitBasis.PER_100G, n.basis)
        assertEquals(306L, n.cents)
    }

    @Test
    fun convertsCataloguePer100mlToPerLitre() {
        val n = UnitPrice.catalogueUnit(25, "100mL")
        assertNotNull(n)
        assertEquals(UnitBasis.PER_1L, n!!.basis)
        assertEquals(250L, n.cents)
    }
}
