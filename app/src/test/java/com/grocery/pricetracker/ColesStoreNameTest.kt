package com.grocery.pricetracker

import com.grocery.pricetracker.sync.colesStoreName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ColesStoreNameTest {
    @Test
    fun readsTheBranchFromTheReceipt() {
        val order = mapOf(
            "storeName" to "Darwin",
            "items" to listOf(mapOf("name" to "Milk")),
        )
        assertEquals("Darwin", colesStoreName(order))
    }

    @Test
    fun readsANestedStoreObject() {
        val order = mapOf("store" to mapOf("name" to "Casuarina", "storeId" to "123"))
        assertEquals("Casuarina", colesStoreName(order))
    }

    @Test
    fun readsTheBranchInsideOrderAttributes() {
        val order = mapOf(
            "orderAttributes" to mapOf(
                "orderTotalPrice" to 62.56,
                "fulfilmentStoreName" to "Coles Darwin",
            ),
        )
        assertEquals("Coles Darwin", colesStoreName(order))
    }

    @Test
    fun ignoresProductNamesAndABareChainName() {
        val order = mapOf(
            "storeName" to "Coles",
            "items" to listOf(mapOf("name" to "Bananas", "storeName" to "Should not win")),
        )
        assertNull(colesStoreName(order))
    }
}
