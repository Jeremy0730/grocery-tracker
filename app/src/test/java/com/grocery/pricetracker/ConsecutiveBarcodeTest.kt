package com.grocery.pricetracker

import com.grocery.pricetracker.ui.ConsecutiveBarcode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConsecutiveBarcodeTest {
    @Test
    fun acceptsOnlyAfterTheSameCodeRepeats() {
        val gate = ConsecutiveBarcode(3)
        assertNull(gate.offer("9300000000001"))
        assertNull(gate.offer("9300000000001"))
        assertEquals("9300000000001", gate.offer("9300000000001"))
        assertNull(gate.offer("9300000000001"))
    }

    @Test
    fun aDifferentCodeOrAMissStartsOver() {
        val gate = ConsecutiveBarcode(3)
        assertNull(gate.offer("111"))
        assertNull(gate.offer("111"))
        assertNull(gate.offer("222"))
        assertNull(gate.offer("222"))
        assertNull(gate.offer(null))
        assertNull(gate.offer("222"))
        assertNull(gate.offer("222"))
        assertEquals("222", gate.offer("222"))
    }
}
