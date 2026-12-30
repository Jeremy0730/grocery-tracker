package com.grocery.pricetracker

import com.grocery.pricetracker.domain.SpendChart
import com.grocery.pricetracker.domain.SpendGrain
import com.grocery.pricetracker.domain.SpendPoint
import com.grocery.pricetracker.domain.SpendPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit

class SpendChartTest {
    private val today = LocalDate.of(2026, 12, 15)

    @Test
    fun presetsKeepTheirStep() {
        assertEquals(SpendGrain.DAY, SpendChart.grain(SpendPreset.WEEK, 400))
        assertEquals(SpendGrain.WEEK, SpendChart.grain(SpendPreset.MONTH, 8))
        assertEquals(SpendGrain.BIWEEK, SpendChart.grain(SpendPreset.QUARTER, 8))
        assertEquals(SpendGrain.MONTH, SpendChart.grain(SpendPreset.YEAR, 8))
    }

    @Test
    fun allTimeUsesTheSameStepsAsThePresets() {
        assertEquals(SpendGrain.DAY, SpendChart.grain(SpendPreset.AUTO, 1))
        assertEquals(SpendGrain.DAY, SpendChart.grain(SpendPreset.AUTO, 8))
        assertEquals(SpendGrain.WEEK, SpendChart.grain(SpendPreset.AUTO, 9))
        assertEquals(SpendGrain.WEEK, SpendChart.grain(SpendPreset.AUTO, 31))
        assertEquals(SpendGrain.BIWEEK, SpendChart.grain(SpendPreset.AUTO, 32))
        assertEquals(SpendGrain.BIWEEK, SpendChart.grain(SpendPreset.AUTO, 91))
        assertEquals(SpendGrain.MONTH, SpendChart.grain(SpendPreset.AUTO, 92))
        assertEquals(SpendGrain.MONTH, SpendChart.grain(SpendPreset.AUTO, 366))
    }

    @Test
    fun weekFilterIsOneBarPerDayIncludingZeros() {
        val start = today.minusDays(7)
        val day = start.plusDays(2)
        val points = SpendChart.points(
            listOf(day.toEpochDay() to 1000L, day.toEpochDay() to 500L, today.toEpochDay() to 300L),
            start,
            today,
            SpendChart.grain(SpendPreset.WEEK, SpendChart.spanDays(start, today)),
        )
        assertEquals(8, points.size)
        assertEquals(start, points.first().start)
        assertEquals(today, points.last().start)
        assertEquals(1500L, points[2].cents)
        assertEquals(300L, points.last().cents)
        assertEquals(0L, points[0].cents)
    }

    @Test
    fun weeksStartOnMondayAndIgnorePurchasesOutsideTheWindow() {
        val start = LocalDate.of(2026, 12, 9)
        val end = LocalDate.of(2026, 12, 15)
        val points = SpendChart.points(
            listOf(
                LocalDate.of(2026, 12, 7).toEpochDay() to 100L,
                LocalDate.of(2026, 12, 9).toEpochDay() to 200L,
                LocalDate.of(2026, 12, 10).toEpochDay() to 50L,
                LocalDate.of(2026, 12, 14).toEpochDay() to 300L,
                LocalDate.of(2026, 12, 16).toEpochDay() to 999L,
            ),
            start,
            end,
            SpendGrain.WEEK,
        )
        assertEquals(
            listOf(
                SpendPoint(LocalDate.of(2026, 12, 7), 250L, LocalDate.of(2026, 12, 9), LocalDate.of(2026, 12, 13)),
                SpendPoint(LocalDate.of(2026, 12, 14), 300L, LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 15)),
            ),
            points,
        )
        assertTrue(points.all { it.start.dayOfWeek == DayOfWeek.MONDAY })
    }

    @Test
    fun monthsGroupCalendarMonths() {
        val points = SpendChart.points(
            listOf(
                LocalDate.of(2026, 10, 31).toEpochDay() to 50L,
                LocalDate.of(2026, 11, 20).toEpochDay() to 100L,
                LocalDate.of(2026, 12, 1).toEpochDay() to 400L,
            ),
            LocalDate.of(2026, 11, 15),
            LocalDate.of(2026, 12, 15),
            SpendGrain.MONTH,
        )
        assertEquals(
            listOf(
                SpendPoint(LocalDate.of(2026, 11, 1), 100L, LocalDate.of(2026, 11, 15), LocalDate.of(2026, 11, 30)),
                SpendPoint(LocalDate.of(2026, 12, 1), 400L, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 15)),
            ),
            points,
        )
    }

    @Test
    fun yearFilterIsMonthlyAcrossTheWholeWindow() {
        val start = today.minusDays(365)
        val grain = SpendChart.grain(SpendPreset.YEAR, SpendChart.spanDays(start, today))
        val points = SpendChart.points(
            listOf(start.toEpochDay() to 50L, today.toEpochDay() to 100L),
            start,
            today,
            grain,
        )
        assertEquals(SpendGrain.MONTH, grain)
        assertEquals(13, points.size)
        assertEquals(
            SpendPoint(LocalDate.of(2025, 12, 1), 50L, LocalDate.of(2025, 12, 15), LocalDate.of(2025, 12, 31)),
            points.first(),
        )
        assertEquals(
            SpendPoint(LocalDate.of(2026, 12, 1), 100L, LocalDate.of(2026, 12, 1), today),
            points.last(),
        )
        assertEquals(0L, points[1].cents)
    }

    @Test
    fun allTimeRunsFromTheFirstOrderThroughToday() {
        val first = LocalDate.of(2026, 12, 1)
        val window = SpendChart.window(null, null, listOf(first.toEpochDay(), LocalDate.of(2026, 12, 10).toEpochDay()), today)
        assertEquals(first to today, window)
        val span = SpendChart.spanDays(window!!.first, window.second)
        assertEquals(SpendGrain.WEEK, SpendChart.grain(SpendPreset.AUTO, span))
        assertNull(SpendChart.window(null, null, emptyList(), today))
    }

    @Test
    fun aSpanLongerThanAYearPagesByMonth() {
        assertFalse(SpendChart.pagedMonths(SpendPreset.YEAR, 366))
        assertFalse(SpendChart.pagedMonths(SpendPreset.AUTO, 366))
        assertFalse(SpendChart.pagedMonths(SpendPreset.AUTO, 90))
        assertTrue(SpendChart.pagedMonths(SpendPreset.AUTO, 367))
        assertEquals(SpendGrain.MONTH, SpendChart.grain(SpendPreset.AUTO, 367))
        assertEquals(SpendGrain.DAY, SpendChart.grain(SpendPreset.AUTO, 8))
        assertEquals(SpendGrain.BIWEEK, SpendChart.grain(SpendPreset.AUTO, 40))
    }

    @Test
    fun quarterUsesFortnightsOfFourteenDays() {
        val start = today.minusDays(90)
        val points = SpendChart.points(emptyList(), start, today, SpendGrain.BIWEEK)
        assertTrue(points.all { it.start.dayOfWeek == DayOfWeek.MONDAY })
        assertTrue(points.all { ChronoUnit.DAYS.between(it.start, it.start.plusDays(13)) == 13L })
        val full = points.filter { it.from == it.start && it.to == it.start.plusDays(13) }
        assertTrue(full.isNotEmpty())
        assertEquals(14, ChronoUnit.DAYS.between(full.first().from, full.first().to) + 1)
    }

    @Test
    fun fixedWindowIsUsedAsGiven() {
        val start = LocalDate.of(2026, 12, 8)
        val end = LocalDate.of(2026, 12, 1)
        assertEquals(LocalDate.of(2026, 12, 1) to start, SpendChart.window(start, end, emptyList(), today))
    }
}
