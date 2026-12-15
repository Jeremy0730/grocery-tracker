package com.grocery.pricetracker

import com.grocery.pricetracker.domain.productKeywords
import org.junit.Assert.assertEquals
import org.junit.Test

class ProductKeywordsTest {
    @Test
    fun prawnPackKeepsTheShortTitleWords() {
        val lines = listOf(
            "KBS",
            "LARGE",
            "RAW",
            "PRAWNS",
            "Our raw 'Yawns are snap frozen for freshness",
            "and are peeled and deveined for your cmvemence.",
            "Ikg",
            "1kg",
        )
        assertEquals(listOf("kbs", "large", "raw", "prawns", "1kg"), productKeywords(lines))
    }
}
