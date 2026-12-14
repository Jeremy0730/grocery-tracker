package com.grocery.pricetracker

import com.grocery.pricetracker.domain.CatalogueHit
import com.grocery.pricetracker.domain.ColesMatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ColesMatchTest {
    @Test
    fun rejectsDifferentSizeAndKeepsTheSameSize() {
        val small = hit("Coles Blueberries 125g", "125g")
        val same = hit("Coles Blueberries 300g", "300g")
        assertEquals(same.name, ColesMatch.best("Coles Blueberries 300g", listOf(small, same))?.name)
        assertNull(ColesMatch.best("Coles Blueberries 300g", listOf(small)))
    }

    @Test
    fun rejectsADifferentFlavour() {
        val other = hit("Chobani Greek Yogurt Strawberry 160g", "160g")
        assertNull(ColesMatch.best("Chobani Greek Yogurt Passionfruit 160g", listOf(other)))
    }

    @Test
    fun acceptsTheSameProduct() {
        val same = hit("Chobani Greek Yogurt Passionfruit 160g", "160g")
        assertEquals(same.name, ColesMatch.best("Chobani Greek Yogurt Passionfruit 160g", listOf(same))?.name)
    }

    private fun hit(name: String, size: String) = CatalogueHit(
        id = 1,
        name = name,
        brand = name.substringBefore(' '),
        size = size,
        description = name,
        uri = "1/1.jpg",
        weighted = false,
    )
}
