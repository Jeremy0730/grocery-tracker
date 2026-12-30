package com.grocery.pricetracker

import com.grocery.pricetracker.domain.ColesCatalogue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ColesCatalogueTest {
    @Test
    fun readsBrandNameSizeAndImageFromNextData() {
        val hits = ColesCatalogue.hitsFromHtml(SEARCH_HTML)
        assertEquals(2, hits.size)
        assertEquals(439693, hits[0].id)
        assertEquals("Full Cream Milk", hits[0].name)
        assertEquals("Coles", hits[0].brand)
        assertEquals("2L", hits[0].size)
        assertEquals("/4/439693.jpg", hits[0].uri)
        assertEquals("a2 Milk", hits[1].brand)
        assertEquals("2L", hits[1].size)
    }

    @Test
    fun readsPricingWasUnitAndPromo() {
        val hits = ColesCatalogue.hitsFromHtml(SEARCH_HTML)
        assertEquals(350L, hits[0].priceCents)
        assertEquals(700L, hits[0].wasPriceCents)
        assertEquals(175L, hits[0].unitPriceCents)
        assertEquals("100g", hits[0].unitMeasure)
        assertEquals("1/2 Price", hits[0].promoLabel)

        assertEquals(450L, hits[1].priceCents)
        assertNull(hits[1].wasPriceCents)
        assertEquals(225L, hits[1].unitPriceCents)
        assertEquals("1L", hits[1].unitMeasure)
    }

    @Test
    fun ignoresRowsWithoutAnImage() {
        val hits = ColesCatalogue.hitsFromNextData(
            """{"id":1,"name":"No picture","brand":"Coles","size":"1L"}""",
        )
        assertTrue(hits.isEmpty())
    }

    @Test
    fun moneyToCentsHandlesNumbersAndStrings() {
        assertEquals(550L, ColesCatalogue.moneyToCents(5.5))
        assertEquals(225L, ColesCatalogue.moneyToCents("2.25"))
        assertNull(ColesCatalogue.moneyToCents(null))
    }

    private companion object {
        const val SEARCH_HTML = """
            <html><script id="__NEXT_DATA__" type="application/json">
            {"props":{"pageProps":{"searchResults":{"results":[
              {"id":439693,"name":"Full Cream Milk","brand":"Coles","size":"2L","description":"COLES FULL CREAM MILK 2L",
               "imageUris":[{"uri":"/4/439693.jpg"}],
               "pricing":{"now":3.5,"was":7.0,"offerDescription":"1/2 Price","promotionType":"SPECIAL",
                 "unit":{"isWeighted":false,"price":1.75,"ofMeasureQuantity":100,"ofMeasureUnits":"g"}}},
              {"id":9760091,"name":"Full Cream Milk","brand":"a2 Milk","size":"2L","description":"A2 MILK FULL CREAM MILK 2L",
               "imageUris":[{"uri":"/9/9760091.jpg"}],
               "pricing":{"now":4.5,"unit":{"isWeighted":false,"price":2.25,"ofMeasureQuantity":1,"ofMeasureUnits":"L"}}}
            ]}}}}
            </script></html>
        """
    }


    @Test
    fun extractsBuildIdAndDetectsErrorPage() {
        val okJson = """{"buildId":"abc123-build","page":"/search/products","props":{"pageProps":{}}}"""
        assertEquals("abc123-build", ColesCatalogue.extractBuildId(okJson))
        assertEquals(false, ColesCatalogue.isErrorNextData(okJson))

        val errJson = """{"props":{"pageProps":{"statusCode":500}},"page":"/_error","buildId":"abc123-build"}"""
        assertEquals("abc123-build", ColesCatalogue.extractBuildId(errJson))
        assertEquals(true, ColesCatalogue.isErrorNextData(errJson))
        assertEquals(0, ColesCatalogue.hitsFromNextData(errJson).size)
    }

    @Test
    fun parsesCapturedNextDataSearchJsonForProduce() {
        // Real structure returned by /_next/data/<buildId>/en/search/products.json?q=Iceberg%20Lettuce
        val payload = """
        {
          "pageProps": {
            "searchResults": {
              "results": [
                {
                  "_type": "PRODUCT",
                  "id": 401823,
                  "name": "Iceberg Lettuce",
                  "brand": "Coles",
                  "size": "1 each",
                  "imageUris": [{"uri": "/4/401823.jpg"}],
                  "pricing": {
                    "now": 3.5,
                    "was": 0,
                    "unit": {"price": 3.5, "ofMeasureQuantity": 1, "ofMeasureUnits": "ea"}
                  }
                },
                {
                  "_type": "PRODUCT",
                  "id": 1198515,
                  "name": "Thick & Creamy Mango Passionfruit Yoghurt",
                  "brand": "Dairy Farmers",
                  "size": "150g",
                  "imageUris": [{"uri": "/1/1198515.jpg"}],
                  "pricing": {
                    "now": 1.95,
                    "was": 3.3,
                    "promotionType": "SPECIAL",
                    "offerDescription": "1/2 Price",
                    "unit": {"price": 1.3, "ofMeasureQuantity": 100, "ofMeasureUnits": "g"}
                  }
                }
              ]
            }
          }
        }
        """.trimIndent()
        val hits = ColesCatalogue.hitsFromNextData(payload)
        assertEquals(2, hits.size)
        val lettuce = hits[0]
        assertEquals(401823, lettuce.id)
        assertEquals(350L, lettuce.priceCents)
        assertEquals(null, lettuce.wasPriceCents)
        val yoghurt = hits[1]
        assertEquals(1198515, yoghurt.id)
        assertEquals(195L, yoghurt.priceCents)
        assertEquals(330L, yoghurt.wasPriceCents)
        assertEquals(130L, yoghurt.unitPriceCents)
        assertEquals("100g", yoghurt.unitMeasure)
    }
}
