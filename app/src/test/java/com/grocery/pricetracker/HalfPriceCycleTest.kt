package com.grocery.pricetracker

import com.grocery.pricetracker.domain.DealState
import com.grocery.pricetracker.domain.HalfPriceCycle
import com.grocery.pricetracker.domain.PriceObservation
import com.grocery.pricetracker.domain.UnitBasis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class HalfPriceCycleTest {
    @Test
    fun wednesdayWeekStartLandOnWednesday() {
        // 2026-04-15 is a Wednesday
        assertEquals(LocalDate.of(2026, 4, 15), HalfPriceCycle.wednesdayWeekStart(LocalDate.of(2026, 4, 15)))
        assertEquals(LocalDate.of(2026, 4, 15), HalfPriceCycle.wednesdayWeekStart(LocalDate.of(2026, 4, 18)))
        assertEquals(LocalDate.of(2026, 4, 8), HalfPriceCycle.wednesdayWeekStart(LocalDate.of(2026, 4, 14)))
    }

    @Test
    fun detectsHalfPriceFromWasRatio() {
        val obs = PriceObservation(
            weekStart = 10,
            priceCents = 225,
            wasPriceCents = 450,
            unitPriceCents = 180,
            unitBasis = UnitBasis.PER_1L,
            promoLabel = "1/2 Price",
        )
        assertTrue(HalfPriceCycle.isHalfPrice(obs, historicalLowUnitCents = 180))
        assertEquals(0.5, HalfPriceCycle.ratioToWas(obs)!!, 0.001)
    }

    @Test
    fun rejectsMinorPromoAsHalfPrice() {
        val obs = PriceObservation(
            weekStart = 10,
            priceCents = 700,
            wasPriceCents = 800,
            unitPriceCents = 350,
            unitBasis = UnitBasis.PER_100G,
        )
        assertFalse(HalfPriceCycle.isHalfPrice(obs, historicalLowUnitCents = 200))
    }

    @Test
    fun recordLowWithinMargin() {
        assertTrue(HalfPriceCycle.isNearLow(205, 200))
        assertFalse(HalfPriceCycle.isNearLow(250, 200))
    }

    @Test
    fun medianIntervalBetweenHalfPriceWeeks() {
        // gaps 14, 21, 14 → median 14
        assertEquals(14L, HalfPriceCycle.medianIntervalDays(listOf(0, 14, 35, 49)))
        assertNull(HalfPriceCycle.medianIntervalDays(listOf(0)))
    }

    @Test
    fun classifiesStockUpOnHalfPrice() {
        val weeks = listOf(
            obs(0, 450, 450, 360),
            obs(14, 225, 450, 180, "1/2 Price"),
        )
        val verdict = HalfPriceCycle.analyse(weeks, today = LocalDate.ofEpochDay(14))
        assertTrue(verdict.state == DealState.HALF_PRICE || verdict.state == DealState.RECORD_LOW)
        assertTrue(verdict.isHalfPriceWeek)
        assertEquals(180L, verdict.stats.historicalLowUnitCents)
    }

    @Test
    fun classifiesBelowTarget() {
        // Current unit 280 is below target 285, but above the historical low 200 — not a record.
        val weeks = listOf(
            obs(0, 400, null, 200),
            obs(7, 480, null, 290),
            obs(14, 470, null, 280),
        )
        val verdict = HalfPriceCycle.analyse(weeks, today = LocalDate.ofEpochDay(14), targetUnitCents = 285)
        assertEquals(DealState.BELOW_TARGET, verdict.state)
    }

    @Test
    fun classifiesApproachingCycle() {
        // Half-price every 28 days; last one 22 days ago → 6 days remaining.
        val weeks = listOf(
            obs(0, 200, 400, 100, "1/2 Price"),
            obs(28, 200, 400, 100, "1/2 Price"),
            obs(50, 400, 400, 200),
        )
        val verdict = HalfPriceCycle.analyse(weeks, today = LocalDate.ofEpochDay(50))
        assertEquals(DealState.APPROACHING_CYCLE, verdict.state)
        assertEquals(28L, verdict.stats.medianIntervalDays)
        assertEquals(22L, verdict.stats.daysSinceHalfPrice)
    }

    @Test
    fun classifiesMinorPromo() {
        // 10% off this week, but well above the historical low of 200.
        val weeks = listOf(
            obs(0, 400, 800, 200),
            obs(7, 800, 800, 400),
            obs(14, 720, 800, 360),
        )
        val verdict = HalfPriceCycle.analyse(weeks, today = LocalDate.ofEpochDay(14))
        assertEquals(DealState.MINOR_PROMO, verdict.state)
    }

    @Test
    fun insufficientDataWhenSparse() {
        val verdict = HalfPriceCycle.analyse(emptyList())
        assertEquals(DealState.INSUFFICIENT_DATA, verdict.state)
        val one = HalfPriceCycle.analyse(listOf(obs(0, 500, null, 250)), today = LocalDate.ofEpochDay(0))
        assertEquals(DealState.INSUFFICIENT_DATA, one.state)
    }

    private fun obs(
        week: Long,
        price: Long,
        was: Long?,
        unit: Long,
        promo: String? = null,
    ) = PriceObservation(
        weekStart = week,
        priceCents = price,
        wasPriceCents = was,
        unitPriceCents = unit,
        unitBasis = UnitBasis.PER_100G,
        promoLabel = promo,
    )
}
