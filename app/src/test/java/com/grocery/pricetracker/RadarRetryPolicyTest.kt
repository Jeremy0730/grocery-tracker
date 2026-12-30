package com.grocery.pricetracker

import com.grocery.pricetracker.domain.RadarRetryPolicy
import com.grocery.pricetracker.domain.RadarRetryPolicy.RetryState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarRetryPolicyTest {

    @Test
    fun pendingItemsSkipsAlreadyCapturedUnlessForceRefreshAll() {
        val watches = listOf(1L, 2L, 3L, 4L)
        val already = setOf(1L, 3L)
        assertEquals(listOf(2L, 4L), RadarRetryPolicy.pendingItems(watches, already, { it }, forceRefreshAll = false))
        assertEquals(watches, RadarRetryPolicy.pendingItems(watches, already, { it }, forceRefreshAll = true))
    }

    @Test
    fun backoffProgressesAndCapsAtMaxRetries() {
        val week = 20446L
        val empty = RetryState(weekStart = week, retryCount = 0, nextRetryAtMillis = 0L, lastAttemptAtMillis = 0L, lastSuccessAtMillis = 0L, lastError = null)

        val d1 = RadarRetryPolicy.nextRetry(week, empty, pendingCount = 5)
        assertTrue(d1.shouldSchedule)
        assertEquals(1, d1.nextRetryCount)
        assertEquals(120L * 60_000L, d1.delayMillis)

        val d2 = RadarRetryPolicy.nextRetry(week, empty.copy(retryCount = 1), pendingCount = 3)
        assertTrue(d2.shouldSchedule)
        assertEquals(2, d2.nextRetryCount)
        assertEquals(180L * 60_000L, d2.delayMillis)

        val d3 = RadarRetryPolicy.nextRetry(week, empty.copy(retryCount = 2), pendingCount = 2)
        assertTrue(d3.shouldSchedule)
        assertEquals(3, d3.nextRetryCount)
        assertEquals(240L * 60_000L, d3.delayMillis)

        val capped = RadarRetryPolicy.nextRetry(week, empty.copy(retryCount = 3), pendingCount = 2)
        assertFalse(capped.shouldSchedule)
        assertEquals(3, capped.nextRetryCount)
    }

    @Test
    fun newWeekResetsRetryCounter() {
        val oldWeek = RetryState(weekStart = 20439L, retryCount = 3, nextRetryAtMillis = 0L, lastAttemptAtMillis = 0L, lastSuccessAtMillis = 0L, lastError = "blocked")
        val d = RadarRetryPolicy.nextRetry(currentWeekStart = 20446L, state = oldWeek, pendingCount = 4)
        assertTrue(d.shouldSchedule)
        assertEquals(1, d.nextRetryCount)
        assertEquals(120L * 60_000L, d.delayMillis)
    }

    @Test
    fun appOpenCatchUpRespectsCooldown() {
        val week = 20446L
        val now = 1_700_000_000_000L
        val recentAttempt = RetryState(weekStart = week, retryCount = 1, nextRetryAtMillis = 0L, lastAttemptAtMillis = now - 10 * 60_000L, lastSuccessAtMillis = 0L, lastError = "blocked")
        assertFalse(
            RadarRetryPolicy.shouldCatchUpOnAppOpen(
                currentWeekStart = week,
                lastCompletedWeek = week - 7,
                pastWednesdayRunTime = true,
                state = recentAttempt,
                nowMillis = now,
            ),
        )
        val staleAttempt = recentAttempt.copy(lastAttemptAtMillis = now - 45 * 60_000L)
        assertTrue(
            RadarRetryPolicy.shouldCatchUpOnAppOpen(
                currentWeekStart = week,
                lastCompletedWeek = week - 7,
                pastWednesdayRunTime = true,
                state = staleAttempt,
                nowMillis = now,
            ),
        )
    }
}
