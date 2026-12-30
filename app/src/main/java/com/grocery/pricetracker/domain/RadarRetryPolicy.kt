package com.grocery.pricetracker.domain

/**
 * Pure-Kotlin state and backoff policy for resumable weekly half-price radar syncs.
 *
 * When a Wednesday capture is interrupted by Coles bot-check or transient network failures,
 * already-captured items are kept and only remaining items are retried after a polite backoff
 * (2h -> 3h -> 4h, capped at MAX_RETRIES per Wednesday week).
 */
object RadarRetryPolicy {

    const val MAX_RETRIES = 3
    private val BACKOFF_MINUTES = longArrayOf(120L, 180L, 240L)
    const val APP_OPEN_CATCHUP_COOLDOWN_MS = 30L * 60L * 1000L

    data class RetryState(
        val weekStart: Long,
        val retryCount: Int,
        val nextRetryAtMillis: Long,
        val lastAttemptAtMillis: Long,
        val lastSuccessAtMillis: Long,
        val lastError: String?,
    )

    data class RetryDecision(
        val shouldSchedule: Boolean,
        val delayMillis: Long,
        val nextRetryCount: Int,
    )

    /** Filters enabled watches to those that still need a Coles catalogue snapshot this week. */
    fun <T> pendingItems(
        allEnabled: List<T>,
        alreadyCapturedIds: Set<Long>,
        idOf: (T) -> Long,
        forceRefreshAll: Boolean = false,
    ): List<T> {
        if (forceRefreshAll) return allEnabled
        return allEnabled.filter { idOf(it) !in alreadyCapturedIds }
    }

    /** Computes the next backoff retry delay when [pendingCount] items still need capture. */
    fun nextRetry(
        currentWeekStart: Long,
        state: RetryState,
        pendingCount: Int,
    ): RetryDecision {
        if (pendingCount <= 0) {
            return RetryDecision(shouldSchedule = false, delayMillis = 0L, nextRetryCount = 0)
        }
        val effectiveCount = if (state.weekStart == currentWeekStart) state.retryCount else 0
        if (effectiveCount >= MAX_RETRIES) {
            return RetryDecision(shouldSchedule = false, delayMillis = 0L, nextRetryCount = effectiveCount)
        }
        val minutes = BACKOFF_MINUTES[effectiveCount.coerceAtMost(BACKOFF_MINUTES.lastIndex)]
        return RetryDecision(
            shouldSchedule = true,
            delayMillis = minutes * 60L * 1000L,
            nextRetryCount = effectiveCount + 1,
        )
    }

    /**
     * Whether opening the app should automatically kick off an incremental catch-up run.
     * Avoids hammering Coles if we already attempted within the cooldown window.
     */
    fun shouldCatchUpOnAppOpen(
        currentWeekStart: Long,
        lastCompletedWeek: Long,
        pastWednesdayRunTime: Boolean,
        state: RetryState,
        nowMillis: Long,
    ): Boolean {
        if (!pastWednesdayRunTime) return false
        if (lastCompletedWeek >= currentWeekStart) return false
        if (state.weekStart == currentWeekStart && state.lastAttemptAtMillis > 0L) {
            if (nowMillis - state.lastAttemptAtMillis < APP_OPEN_CATCHUP_COOLDOWN_MS) {
                return false
            }
        }
        return true
    }
}
