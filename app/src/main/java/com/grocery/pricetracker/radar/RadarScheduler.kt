package com.grocery.pricetracker.radar

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.grocery.pricetracker.domain.HalfPriceCycle
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Schedules the weekly half-price radar snapshot for Wednesday 07:45 Australia/Darwin (ACST, UTC+9:30).
 */
object RadarScheduler {
    val ZONE: ZoneId = ZoneId.of("Australia/Darwin")
    val RUN_TIME: LocalTime = LocalTime.of(7, 45)

    private const val PREFS = "radar_scheduler"
    private const val KEY_LAST_WEEK = "last_week_start"
    private const val REQ = 71045

    fun scheduleNext(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val triggerAt = nextRunMillis(ZonedDateTime.now(ZONE))
        val pi = pendingIntent(context)
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
            Log.i(TAG, "scheduled next run at $triggerAt")
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            Log.w(TAG, "exact alarm denied; using inexact", e)
        }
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
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_WEEK, weekStart)
            .apply()
    }

    /** True when this Wednesday's 07:45 run has passed and has not been recorded yet. */
    fun needsCatchUp(context: Context, now: ZonedDateTime = ZonedDateTime.now(ZONE)): Boolean {
        val week = currentWeekStart(now.toLocalDate())
        if (lastCompletedWeek(context) >= week) return false
        val thisWed = HalfPriceCycle.wednesdayWeekStart(now.toLocalDate())
        val runAt = thisWed.atTime(RUN_TIME).atZone(ZONE)
        return !now.isBefore(runAt)
    }

    private fun pendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, RadarAlarmReceiver::class.java).setAction(RadarAlarmReceiver.ACTION_RUN)
        return PendingIntent.getBroadcast(
            context,
            REQ,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private const val TAG = "RadarScheduler"
}
