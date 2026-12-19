package com.grocery.pricetracker

import com.grocery.pricetracker.domain.ColesCatalogue
import org.junit.Assert.assertEquals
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
    fun ignoresRowsWithoutAnImage() {
        val hits = ColesCatalogue.hitsFromNextData(
            """{"id":1,"name":"No picture","brand":"Coles","size":"1L"}""",
        )
        assertTrue(hits.isEmpty())
    }

    private companion object {
        const val SEARCH_HTML = """
            <html><script id="__NEXT_DATA__" type="application/json">
            {"props":{"pageProps":{"searchResults":{"results":[
              {"id":439693,"name":"Full Cream Milk","brand":"Coles","size":"2L","description":"COLES FULL CREAM MILK 2L",
               "imageUris":[{"uri":"/4/439693.jpg"}],"pricing":{"unit":{"isWeighted":false}}},
              {"id":9760091,"name":"Full Cream Milk","brand":"a2 Milk","size":"2L","description":"A2 MILK FULL CREAM MILK 2L",
               "imageUris":[{"uri":"/9/9760091.jpg"}],"pricing":{"unit":{"isWeighted":false}}}
            ]}}}}
            </script></html>
        """
    }
}
