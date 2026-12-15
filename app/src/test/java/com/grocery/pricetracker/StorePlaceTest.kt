package com.grocery.pricetracker

import com.grocery.pricetracker.domain.StorePlace
import com.grocery.pricetracker.model.Store
import org.junit.Assert.assertEquals
import org.junit.Test

class StorePlaceTest {
    @Test
    fun branchesStaySeparate() {
        assertEquals("Coles Darwin", StorePlace.label(Store.COLES, "Darwin"))
        assertEquals("Coles Casuarina", StorePlace.label(Store.COLES, "Casuarina"))
        assertEquals("Coles Darwin", StorePlace.label(Store.COLES, "Coles Darwin"))
        assertEquals("Coles casuarina", StorePlace.label(Store.COLES, "coles  casuarina"))
    }

    @Test
    fun aMissingBranchIsJustTheChain() {
        assertEquals("Coles", StorePlace.label(Store.COLES, null))
        assertEquals("Coles", StorePlace.label(Store.COLES, "  "))
        assertEquals("Woolworths", StorePlace.label(Store.WOOLWORTHS, "Woolworths"))
    }
}
