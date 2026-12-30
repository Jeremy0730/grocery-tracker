package com.grocery.pricetracker.radar

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.grocery.pricetracker.domain.HalfPriceCycle
import com.grocery.pricetracker.domain.RadarRetryPolicy
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Schedules the weekly Wednesday 07:45 ACST half-price radar snapshot, plus polite backoff
 * retries when a run is interrupted by Coles bot-check or transient network failures.
 */
object RadarScheduler {
    val ZONE: ZoneId = ZoneId.of("Australia/Darwin")
    val RUN_TIME: LocalTime = LocalTime.of(7, 45)

    private const val PREFS = "radar_scheduler"
    private const val KEY_LAST_WEEK = "last_week_start"
    private const val KEY_RETRY_WEEK = "retry_week_start"
    private const val KEY_RETRY_COUNT = "retry_count"
    private const val KEY_NEXT_RETRY_AT = "next_retry_at"
    private const val KEY_LAST_ATTEMPT_AT = "last_attempt_at"
    private const val KEY_LAST_SUCCESS_AT = "last_success_at"
    private const val KEY_LAST_ERROR = "last_error"
    private const val REQ = 71045
    private const val REQ_RETRY = 71046

    fun scheduleNext(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val triggerAt = nextRunMillis(ZonedDateTime.now(ZONE))
        val pi = pendingIntent(context, RadarAlarmReceiver.ACTION_RUN, REQ)
        scheduleAlarm(am, triggerAt, pi, "weekly")
    }

    fun scheduleRetry(context: Context, delayMillis: Long, nextRetryCount: Int, weekStart: Long, error: String?) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val triggerAt = System.currentTimeMillis() + delayMillis
        val pi = pendingIntent(context, RadarAlarmReceiver.ACTION_RETRY, REQ_RETRY)
        scheduleAlarm(am, triggerAt, pi, "retry #$nextRetryCount")
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_RETRY_WEEK, weekStart)
            .putInt(KEY_RETRY_COUNT, nextRetryCount)
            .putLong(KEY_NEXT_RETRY_AT, triggerAt)
            .putLong(KEY_LAST_ATTEMPT_AT, System.currentTimeMillis())
            .putString(KEY_LAST_ERROR, error)
            .apply()
    }

    fun cancelRetry(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java)
        am?.cancel(pendingIntent(context, RadarAlarmReceiver.ACTION_RETRY, REQ_RETRY))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_NEXT_RETRY_AT, 0L)
            .apply()
    }

    fun recordAttempt(context: Context, weekStart: Long, error: String? = null) {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val sameWeek = sp.getLong(KEY_RETRY_WEEK, -1L) == weekStart
        sp.edit()
            .putLong(KEY_RETRY_WEEK, weekStart)
            .putInt(KEY_RETRY_COUNT, if (sameWeek) sp.getInt(KEY_RETRY_COUNT, 0) else 0)
            .putLong(KEY_LAST_ATTEMPT_AT, System.currentTimeMillis())
            .putString(KEY_LAST_ERROR, error)
            .apply()
    }

    fun retryState(context: Context): RadarRetryPolicy.RetryState {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return RadarRetryPolicy.RetryState(
            weekStart = sp.getLong(KEY_RETRY_WEEK, -1L),
            retryCount = sp.getInt(KEY_RETRY_COUNT, 0),
            nextRetryAtMillis = sp.getLong(KEY_NEXT_RETRY_AT, 0L),
            lastAttemptAtMillis = sp.getLong(KEY_LAST_ATTEMPT_AT, 0L),
            lastSuccessAtMillis = sp.getLong(KEY_LAST_SUCCESS_AT, 0L),
            lastError = sp.getString(KEY_LAST_ERROR, null),
        )
    }

    fun nextRunMillis(now: ZonedDateTime = ZonedDateTime.now(ZONE)): Long {
        var day = now.toLocalDate()
        var candidate = day.atTime(RUN_TIME).atZone(ZONE)
        if (now.dayOfWeek != DayOfWeek.WEDNESDAY || !now.isBefore(candidate)) {
            day = day.plusDays(1)
            while (day.dayOfWeek != DayOfWeek.WEDNESDAY) day = day.plusDays(1)
            candidate = day.atTime(RUN_TIME).atZone(ZONE)
        }
        return candidate.toInstant().toEpochMilli()
    }

    fun currentWeekStart(date: LocalDate = LocalDate.now(ZONE)): Long =
        HalfPriceCycle.wednesdayWeekStartEpochDay(date)

    fun lastCompletedWeek(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_LAST_WEEK, -1L)

    fun markCompleted(context: Context, weekStart: Long = currentWeekStart()) {
        val now = System.currentTimeMillis()
        cancelRetry(context)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_LAST_WEEK, weekStart)
            .putLong(KEY_RETRY_WEEK, weekStart)
            .putInt(KEY_RETRY_COUNT, 0)
            .putLong(KEY_NEXT_RETRY_AT, 0L)
            .putLong(KEY_LAST_ATTEMPT_AT, now)
            .putLong(KEY_LAST_SUCCESS_AT, now)
            .remove(KEY_LAST_ERROR)
            .apply()
    }

    fun markPartialSuccess(context: Context, weekStart: Long = currentWeekStart()) {
        val now = System.currentTimeMillis()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_RETRY_WEEK, weekStart)
            .putLong(KEY_LAST_ATTEMPT_AT, now)
            .putLong(KEY_LAST_SUCCESS_AT, now)
            .apply()
    }

    /** True when this Wednesday's 07:45 run has passed, is incomplete, and cooldown elapsed. */
    fun needsCatchUp(context: Context, now: ZonedDateTime = ZonedDateTime.now(ZONE)): Boolean {
        val week = currentWeekStart(now.toLocalDate())
        val thisWed = HalfPriceCycle.wednesdayWeekStart(now.toLocalDate())
        val runAt = thisWed.atTime(RUN_TIME).atZone(ZONE)
        val pastRunTime = !now.isBefore(runAt)
        return RadarRetryPolicy.shouldCatchUpOnAppOpen(
            currentWeekStart = week,
            lastCompletedWeek = lastCompletedWeek(context),
            pastWednesdayRunTime = pastRunTime,
            state = retryState(context),
            nowMillis = now.toInstant().toEpochMilli(),
        )
    }

    private fun scheduleAlarm(am: AlarmManager, triggerAt: Long, pi: PendingIntent, label: String) {
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
            Log.i(TAG, "scheduled $label run at $triggerAt")
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            Log.w(TAG, "exact alarm denied for $label; using inexact", e)
        }
    }

    private fun pendingIntent(context: Context, action: String, req: Int): PendingIntent {
        val intent = Intent(context, RadarAlarmReceiver::class.java).setAction(action)
        return PendingIntent.getBroadcast(
            context,
            req,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private const val TAG = "RadarScheduler"
}
