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

    @Test
    fun matchesBrandNameAndSizeFromTheCatalogue() {
        val twoLitre = CatalogueHit(439693, "Full Cream Milk", "Coles", "2L", "COLES FULL CREAM MILK 2L", "/4/439693.jpg", false)
        val threeLitre = CatalogueHit(8150288, "Full Cream Milk", "Coles", "3L", "COLES FULL CREAM MILK 3L", "/8/8150288.jpg", false)
        assertEquals(twoLitre.id, ColesMatch.best("Coles Full Cream Milk 2L", listOf(threeLitre, twoLitre))?.id)
        assertNull(ColesMatch.best("Coles Full Cream Milk 2L", listOf(threeLitre)))
    }

    @Test
    fun buildsCdnAndNextImageUrls() {
        assertEquals(
            "https://cdn.productimages.coles.com.au/productimages/4/439693.jpg",
            ColesMatch.imageUrl("/4/439693.jpg"),
        )
        assertEquals(
            "https://cdn.productimages.coles.com.au/productimages/4/439693.jpg",
            ColesMatch.imageUrl("//cdn.productimages.coles.com.au/productimages/4/439693.jpg"),
        )
        assertEquals(
            "https://cdn.productimages.coles.com.au/productimages/4/439693.jpg",
            ColesMatch.imageUrl("https://www.coles.com.au/_next/image?url=https%3A%2F%2Fcdn.productimages.coles.com.au%2Fproductimages%2F4%2F439693.jpg&w=640&q=90"),
        )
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

    @Test
    fun matchesColesFreshProduceWithoutColesBrandAndWithSingularName() {
        val lettuce = CatalogueHit(449334, "Iceberg Lettuce", "", "1 each", "ICEBERG LETTUCE 1 EACH", "/4/449334.jpg", false, priceCents = 290)
        val cucumber = CatalogueHit(449335, "Continental Cucumber", "", "1 each", "CONTINENTAL CUCUMBER", "/4/449335.jpg", false, priceCents = 250)
        assertEquals(lettuce.id, ColesMatch.best("Coles Iceberg Lettuce 1 Each", listOf(lettuce))?.id)
        assertEquals(cucumber.id, ColesMatch.best("Coles Cucumbers Continental Loose 1 Each", listOf(cucumber))?.id)
    }

    @Test
    fun keepsYoghurtPackSizeStrictBetween150gAnd600g() {
        val small = CatalogueHit(1198515, "Thick & Creamy Yoghurt Mango & Passionfruit", "Dairy Farmers", "150g", "150g", "/1/1198515.jpg", false, priceCents = 195)
        val tub = CatalogueHit(1198435, "Thick & Creamy Yoghurt Mango & Passionfruit", "Dairy Farmers", "600g", "600g", "/1/1198435.jpg", false, priceCents = 525)
        assertEquals(tub.id, ColesMatch.best("Dairy Farmers Thick & Creamy Mango Passionfruit Yoghurt 600g", listOf(small, tub))?.id)
        assertEquals(small.id, ColesMatch.best("Dairy Farmers Thick & Creamy Mango Passionfruit Yoghurt 150g", listOf(small, tub))?.id)
        assertNull(ColesMatch.best("Dairy Farmers Thick & Creamy Mango Passionfruit Yoghurt 600g", listOf(small)))
    }

    @Test
    fun searchQueriesStripReceiptNoiseAndKeepPackSize() {
        assertEquals(
            listOf("Coles Iceberg Lettuce", "Iceberg Lettuce"),
            ColesMatch.searchQueries("Coles Iceberg Lettuce 1 Each"),
        )
        assertEquals(
            listOf("Coles Cucumbers Continental", "Cucumbers Continental"),
            ColesMatch.searchQueries("Coles Cucumbers Continental Loose 1 Each"),
        )
        assertEquals(
            listOf("Dairy Farmers Thick & Creamy Mango Passionfruit Yoghurt 600g"),
            ColesMatch.searchQueries("Dairy Farmers Thick & Creamy Mango Passionfruit Yoghurt 600g"),
        )
    }
}
