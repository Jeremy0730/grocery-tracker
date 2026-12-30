package com.grocery.pricetracker.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** How spending bars are grouped on the orders header chart. */
enum class SpendGrain { DAY, WEEK, BIWEEK, MONTH }

/**
 * The date filter the chart is following.
 * [AUTO] picks a grain from the length of the window so it stays on the same steps as the presets:
 * up to a week by day, up to a month by week, up to three months by two weeks, longer by month.
 */
enum class SpendPreset { WEEK, MONTH, QUARTER, YEAR, AUTO }

/** [start] is the bucket's calendar start. [from] and [to] are the days inside the selected window. */
data class SpendPoint(val start: LocalDate, val cents: Long, val from: LocalDate, val to: LocalDate)

object SpendChart {
    /** Today and the 7 days before it: the week filter. */
    private const val WEEK_SPAN_DAYS = 8L

    /** Today and the 30 days before it: the month filter. */
    private const val MONTH_SPAN_DAYS = 31L

    /** Today and the 90 days before it: the three-month filter. */
    private const val QUARTER_SPAN_DAYS = 91L

    /** Today and the 365 days before it: the year filter. */
    private const val YEAR_SPAN_DAYS = 366L

    fun grain(preset: SpendPreset, inclusiveDays: Long): SpendGrain = when (preset) {
        SpendPreset.WEEK -> SpendGrain.DAY
        SpendPreset.MONTH -> SpendGrain.WEEK
        SpendPreset.QUARTER -> SpendGrain.BIWEEK
        SpendPreset.YEAR -> SpendGrain.MONTH
        SpendPreset.AUTO -> when {
            inclusiveDays <= WEEK_SPAN_DAYS -> SpendGrain.DAY
            inclusiveDays <= MONTH_SPAN_DAYS -> SpendGrain.WEEK
            inclusiveDays <= QUARTER_SPAN_DAYS -> SpendGrain.BIWEEK
            else -> SpendGrain.MONTH
        }
    }

    /**
     * All-time and custom ranges longer than a year stay monthly, but the chart shows twelve
     * months at a time and the rest slide sideways.
     */
    fun pagedMonths(preset: SpendPreset, inclusiveDays: Long): Boolean =
        preset == SpendPreset.AUTO && inclusiveDays > YEAR_SPAN_DAYS

    /**
     * Inclusive window. A fixed filter uses [start] and [end]. All time runs from the earliest
     * purchase through [today] (or the latest purchase, when that is later).
     */
    fun window(start: LocalDate?, end: LocalDate?, epochDays: List<Long>, today: LocalDate): Pair<LocalDate, LocalDate>? {
        if (start != null && end != null) {
            return if (end.isBefore(start)) end to start else start to end
        }
        if (epochDays.isEmpty()) return null
        val earliest = LocalDate.ofEpochDay(epochDays.min())
        val latest = LocalDate.ofEpochDay(epochDays.max())
        val close = if (latest.isAfter(today)) latest else today
        return earliest to if (close.isBefore(earliest)) earliest else close
    }

    /** One bar per day, Monday-start week, fortnight, or calendar month. Days inside the window with no orders are 0. */
    fun points(purchases: List<Pair<Long, Long>>, start: LocalDate, end: LocalDate, grain: SpendGrain): List<SpendPoint> {
        val from = if (end.isBefore(start)) end else start
        val to = if (end.isBefore(start)) start else end
        val sums = HashMap<LocalDate, Long>()
        for ((day, cents) in purchases) {
            val date = LocalDate.ofEpochDay(day)
            if (date.isBefore(from) || date.isAfter(to)) continue
            val key = align(date, grain)
            sums[key] = (sums[key] ?: 0L) + cents
        }
        val out = ArrayList<SpendPoint>()
        var cursor = align(from, grain)
        val last = align(to, grain)
        var guard = 0
        while (!cursor.isAfter(last) && guard++ < 2000) {
            val bucketEnd = lastDay(cursor, grain)
            val visibleFrom = if (cursor.isBefore(from)) from else cursor
            val visibleTo = if (bucketEnd.isAfter(to)) to else bucketEnd
            out += SpendPoint(cursor, sums[cursor] ?: 0L, visibleFrom, visibleTo)
            cursor = advance(cursor, grain)
        }
        return out
    }

    fun spanDays(start: LocalDate, end: LocalDate): Long = ChronoUnit.DAYS.between(start, end) + 1

    private fun align(date: LocalDate, grain: SpendGrain): LocalDate = when (grain) {
        SpendGrain.DAY -> date
        SpendGrain.WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        SpendGrain.BIWEEK -> {
            val monday = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            val weeks = ChronoUnit.WEEKS.between(LocalDate.of(1970, 1, 5), monday)
            if (Math.floorMod(weeks, 2) == 0) monday else monday.minusWeeks(1)
        }
        SpendGrain.MONTH -> date.withDayOfMonth(1)
    }

    private fun lastDay(start: LocalDate, grain: SpendGrain): LocalDate = when (grain) {
        SpendGrain.DAY -> start
        SpendGrain.WEEK -> start.plusDays(6)
        SpendGrain.BIWEEK -> start.plusDays(13)
        SpendGrain.MONTH -> start.plusMonths(1).minusDays(1)
    }

    private fun advance(date: LocalDate, grain: SpendGrain): LocalDate = when (grain) {
        SpendGrain.DAY -> date.plusDays(1)
        SpendGrain.WEEK -> date.plusWeeks(1)
        SpendGrain.BIWEEK -> date.plusWeeks(2)
        SpendGrain.MONTH -> date.plusMonths(1)
    }
}
