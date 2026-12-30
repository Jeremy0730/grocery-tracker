package com.grocery.pricetracker

import com.grocery.pricetracker.domain.ColesMatch
import com.grocery.pricetracker.domain.WoolworthsCatalogue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WoolworthsCatalogueTest {

    @Test
    fun parsesSearchProductsWithHalfPriceAndUnitPricing() {
        val searchJson = """
        {
          "Products": [
            {
              "Products": [
                {
                  "Stockcode": 258124,
                  "Name": "Cadbury Dairy Milk Chocolate Block",
                  "DisplayName": "Cadbury Dairy Milk Chocolate Block 180g",
                  "Brand": "Cadbury",
                  "PackageSize": "180g",
                  "Price": 3.50,
                  "WasPrice": 7.00,
                  "IsOnSpecial": true,
                  "IsHalfPrice": true,
                  "CupPrice": 1.94,
                  "CupMeasure": "100G",
                  "MediumImageFile": "https://cdn0.woolworths.media/content/wowproductimages/medium/258124.jpg"
                },
                {
                  "Stockcode": 133211,
                  "Name": "Woolworths Iceberg Lettuce",
                  "DisplayName": "Woolworths Iceberg Lettuce Each",
                  "Brand": "Woolworths",
                  "PackageSize": "Each",
                  "Price": 3.50,
                  "WasPrice": 3.50,
                  "IsOnSpecial": false,
                  "IsHalfPrice": false,
                  "CupPrice": 3.50,
                  "CupMeasure": "1EA"
                }
              ]
            }
          ]
        }
        """.trimIndent()

        val hits = WoolworthsCatalogue.hitsFromSearchJson(searchJson)
        assertEquals(2, hits.size)

        val choc = hits[0]
        assertEquals(258124, choc.id)
        assertEquals(350L, choc.priceCents)
        assertEquals(700L, choc.wasPriceCents)
        assertEquals(194L, choc.unitPriceCents)
        assertEquals("100g", choc.unitMeasure)
        assertEquals("1/2 Price", choc.promoLabel)

        val lettuce = hits[1]
        assertEquals(133211, lettuce.id)
        assertEquals(350L, lettuce.priceCents)
        assertNull(lettuce.wasPriceCents)
        assertEquals("1ea", lettuce.unitMeasure)
    }

    @Test
    fun parsesProductDetailJson() {
        val detailJson = """
        {
          "Product": {
            "Stockcode": 144607,
            "DisplayName": "Dairy Farmers Thick & Creamy Mango Passionfruit Yoghurt 150g",
            "Brand": "Dairy Farmers",
            "PackageSize": "150g",
            "Price": 1.95,
            "WasPrice": 3.30,
            "IsOnSpecial": true,
            "IsHalfPrice": false,
            "CupPrice": 1.30,
            "CupMeasure": "100G"
          }
        }
        """.trimIndent()

        val hit = WoolworthsCatalogue.hitsFromSearchJson(detailJson).firstOrNull()
        assertNotNull(hit)
        assertEquals(144607, hit!!.id)
        assertEquals(195L, hit.priceCents)
        assertEquals(330L, hit.wasPriceCents)
        assertEquals("SPECIAL", hit.promoLabel)
    }

    @Test
    fun stripsWoolworthsPrefixInSearchQueries() {
        val queries = ColesMatch.searchQueries("Woolworths Iceberg Lettuce 1 Each")
        assertTrue(queries.contains("Iceberg Lettuce"))
    }

    @Test
    fun handlesEmptyOrMalformedJsonSafely() {
        assertTrue(WoolworthsCatalogue.hitsFromSearchJson("").isEmpty())
        assertTrue(WoolworthsCatalogue.hitsFromSearchJson("{}").isEmpty())
        assertTrue(WoolworthsCatalogue.hitsFromSearchJson("not json").isEmpty())
    }
}
