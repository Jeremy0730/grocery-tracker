package com.grocery.pricetracker

import com.grocery.pricetracker.domain.OrderDedup
import com.grocery.pricetracker.domain.OrderDedup.ExistingOrder
import com.grocery.pricetracker.domain.OrderDedup.LineFingerprint
import com.grocery.pricetracker.domain.OrderDedup.MatchKind
import com.grocery.pricetracker.domain.OrderDedup.OrderCandidate
import com.grocery.pricetracker.model.Store
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class OrderDedupTest {

    private val day = LocalDate.of(2026, 12, 24)

    @Test
    fun normalizeExternalIdHandlesPrefixesAndPunctuation() {
        assertEquals("COLES:987654321", OrderDedup.normalizeExternalId(Store.COLES, "COLES:987654321"))
        assertEquals("COLES:987654321", OrderDedup.normalizeExternalId(Store.COLES, "Receipt #9876-54321"))
        assertEquals("COLES:987654321", OrderDedup.normalizeExternalId(Store.COLES, "MAIL: 987654321"))
        assertEquals("WW:ABC12345", OrderDedup.normalizeExternalId(Store.WOOLWORTHS, "WW:abc-12345"))
        assertNull(OrderDedup.normalizeExternalId(Store.COLES, "  "))
        assertNull(OrderDedup.normalizeExternalId(Store.COLES, "12"))
    }

    @Test
    fun layer1MatchesExactExternalIdRegardlessOfFormat() {
        val existing = listOf(
            ExistingOrder(
                purchaseId = 10L,
                store = Store.COLES,
                externalId = "COLES:TXN778899",
                date = day,
                totalCents = 1450,
                lines = listOf(LineFingerprint("Coles Milk 2L", 310), LineFingerprint("Cocobella Coconut Water 1L", 1140)),
            ),
        )
        val candidate = OrderCandidate(
            store = Store.COLES,
            externalId = "Docket #txn-778899",
            date = day,
            totalCents = 1450,
            lines = listOf(LineFingerprint("Milk 2L", 310), LineFingerprint("Coconut Water 1L", 1140)),
        )
        val result = OrderDedup.findDuplicate(candidate, existing)
        assertTrue(result.isDuplicate)
        assertEquals(MatchKind.EXTERNAL_ID, result.kind)
        assertEquals(10L, result.existing?.purchaseId)
    }

    @Test
    fun layer1SkipsPreviouslyDeletedIgnoredExternalId() {
        val candidate = OrderCandidate(
            store = Store.COLES,
            externalId = "COLES:55667788",
            date = day,
            totalCents = 500,
            lines = listOf(LineFingerprint("Tofu 300g", 500)),
        )
        val result = OrderDedup.findDuplicate(candidate, emptyList(), ignoredExternalIds = setOf("COLES:55667788"))
        assertTrue(result.isDuplicate)
        assertEquals(MatchKind.EXTERNAL_ID, result.kind)
        assertNull(result.existing)
    }

    @Test
    fun layer2MatchesSameOrderAcrossEmailAndWebViewWithDifferentIdsAndAbbreviatedNames() {
        val webOrder = ExistingOrder(
            purchaseId = 42L,
            store = Store.COLES,
            externalId = "COLES:WEBORDER9911",
            date = day,
            timeMinutes = 14 * 60 + 30,
            totalCents = 1260,
            lines = listOf(
                LineFingerprint("Coles Full Cream Milk 2L", 310),
                LineFingerprint("Cocobella Straight Up Coconut Water 1L", 400),
                LineFingerprint("Macro Organic Firm Tofu 300g", 550),
            ),
        )
        val emailOrder = OrderCandidate(
            store = Store.COLES,
            externalId = "COLES:DOCKET004412",
            date = day,
            timeMinutes = 14 * 60 + 34, // +4 minutes, within +-5 min
            totalCents = 1260,
            lines = listOf(
                LineFingerprint("FULL CREAM MILK 2L", 310),
                LineFingerprint("COCOBELLA COCONUT WATER 1L", 400),
                LineFingerprint("ORGANIC FIRM TOFU 300G", 550),
            ),
        )
        val result = OrderDedup.findDuplicate(emailOrder, listOf(webOrder))
        assertTrue(result.isDuplicate)
        assertEquals(MatchKind.CONTENT_FINGERPRINT, result.kind)
        assertEquals(42L, result.existing?.purchaseId)
    }

    @Test
    fun layer2RejectsOrdersOutsideFiveMinuteWindowWhenBothHaveTimestamps() {
        val existing = ExistingOrder(
            purchaseId = 1L,
            store = Store.COLES,
            externalId = null,
            date = day,
            timeMinutes = 9 * 60 + 0,
            totalCents = 310,
            lines = listOf(LineFingerprint("Coles Full Cream Milk 2L", 310)),
        )
        val later = OrderCandidate(
            store = Store.COLES,
            externalId = null,
            date = day,
            timeMinutes = 9 * 60 + 15, // 15 minutes later
            totalCents = 310,
            lines = listOf(LineFingerprint("Coles Full Cream Milk 2L", 310)),
        )
        assertFalse(OrderDedup.findDuplicate(later, listOf(existing)).isDuplicate)
    }

    @Test
    fun layer2RejectsGenuinelyDifferentOrdersOnSameDay() {
        val existing = ExistingOrder(
            purchaseId = 2L,
            store = Store.COLES,
            externalId = "COLES:AAA1111",
            date = day,
            totalCents = 850,
            lines = listOf(
                LineFingerprint("Coles Full Cream Milk 2L", 350),
                LineFingerprint("Free Range Eggs 12pk", 500),
            ),
        )
        val differentItemsSameTotal = OrderCandidate(
            store = Store.COLES,
            externalId = "COLES:BBB2222",
            date = day,
            totalCents = 850,
            lines = listOf(
                LineFingerprint("Bananas Cavendish", 350),
                LineFingerprint("Sourdough Bread Loaf", 500),
            ),
        )
        val roundingMismatch = OrderCandidate(
            store = Store.COLES,
            externalId = "COLES:CCC3333",
            date = day,
            totalCents = 851, // off by 1 cent
            lines = listOf(
                LineFingerprint("Coles Full Cream Milk 2L", 351),
                LineFingerprint("Free Range Eggs 12pk", 500),
            ),
        )
        assertFalse(OrderDedup.findDuplicate(differentItemsSameTotal, listOf(existing)).isDuplicate)
        assertFalse(OrderDedup.findDuplicate(roundingMismatch, listOf(existing)).isDuplicate)
    }
}
