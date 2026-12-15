package com.grocery.pricetracker

import com.grocery.pricetracker.domain.matchesProductQuery
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductSearchTest {
    @Test
    fun wordsMatchInAnyOrder() {
        assertTrue(matchesProductQuery("Raw Prawn", null, "prawn raw"))
        assertTrue(matchesProductQuery("Raw Prawn", null, "prawns raw"))
        assertTrue(matchesProductQuery("KB's Raw Prawns Tail Off 1kg", null, "prawns raw"))
    }

    @Test
    fun everyWordMustAppear() {
        assertFalse(matchesProductQuery("Raw Prawn", null, "prawn cooked"))
    }

    @Test
    fun aWordCanMatchTheBarcode() {
        assertTrue(matchesProductQuery("Raw Prawn", "9300601234567", "930060 prawn"))
    }
}
