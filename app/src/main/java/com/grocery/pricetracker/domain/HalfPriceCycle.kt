package com.grocery.pricetracker.domain

import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToLong

/** What the radar should tell the shopper about a watched item right now. */
enum class DealState {
    /** At or very near the historical lowest unit price — stock up. */
    RECORD_LOW,
    /** Clearly half-price versus the usual / "was" price — stock up. */
    HALF_PRICE,
    /** Below the shopper's own target unit price. */
    BELOW_TARGET,
    /** Close to the next expected half-price week — wait if you can. */
    APPROACHING_CYCLE,
    /** A small discount that is not a real half-price cycle. */
    MINOR_PROMO,
    /** Not enough snapshots yet to judge the cycle. */
    INSUFFICIENT_DATA,
    /** Watching, nothing special this week. */
    WATCHING,
}

data class PriceObservation(
    /** Epoch day of the Wednesday that starts this specials week. */
    val weekStart: Long,
    val priceCents: Long,
    val wasPriceCents: Long? = null,
    val unitPriceCents: Long,
    val unitBasis: UnitBasis,
    val promoLabel: String? = null,
)

data class CycleStats(
    val historicalLowUnitCents: Long?,
    val medianIntervalDays: Long?,
    val daysSinceHalfPrice: Long?,
    val halfPriceWeekCount: Int,
    val halfPriceWeeks: List<Long>,
)

data class DealVerdict(
    val state: DealState,
    val stats: CycleStats,
    val currentUnitCents: Long?,
    val currentBasis: UnitBasis?,
    val currentWasCents: Long? = null,
    val isHalfPriceWeek: Boolean,
    val ratioToWas: Double?,
    val note: String = "",
)

/**
 * Pure half-price cycle analysis for the radar.
 *
 * A week counts as half-price when the shelf price is ≤ ~55% of the "was"/usual price,
 * or when the normalised unit price sits within a small margin of the historical low.
 */
object HalfPriceCycle {
    /** Treat ≤ 55% of "was" as half-price (covers 50% plus a little rounding/noise). */
    const val HALF_PRICE_RATIO = 0.55

    /** Within 3% (or 2¢) of the historical low counts as a record-low week. */
    const val RECORD_LOW_MARGIN = 0.03
    const val RECORD_LOW_CENTS = 2L

    /** A "minor" promo is still discounted, but not near half-price. */
    const val MINOR_PROMO_RATIO = 0.90

    /** Suggest waiting when the next expected cycle is within this many days. */
    const val APPROACHING_DAYS = 10L

    /** Need at least this many half-price weeks before interval stats are meaningful. */
    const val MIN_HALF_PRICE_SAMPLES = 2

    fun wednesdayWeekStart(date: LocalDate): LocalDate {
        val offset = (date.dayOfWeek.value - DayOfWeek.WEDNESDAY.value + 7) % 7
        return date.minusDays(offset.toLong())
    }

    fun wednesdayWeekStartEpochDay(date: LocalDate = LocalDate.now()): Long =
        wednesdayWeekStart(date).toEpochDay()

    fun analyse(
        observations: List<PriceObservation>,
        today: LocalDate = LocalDate.now(),
        targetUnitCents: Long? = null,
    ): DealVerdict {
        if (observations.isEmpty()) {
            return DealVerdict(
                state = DealState.INSUFFICIENT_DATA,
                stats = CycleStats(null, null, null, 0, emptyList()),
                currentUnitCents = null,
                currentBasis = null,
                isHalfPriceWeek = false,
                ratioToWas = null,
            )
        }

        val ordered = observations.sortedBy { it.weekStart }
        val basis = dominantBasis(ordered)
        val sameBasis = ordered.filter { it.unitBasis == basis }
        val usable = sameBasis.ifEmpty { ordered }

        val low = usable.minOfOrNull { it.unitPriceCents }
        val halfWeeks = usable.filter { isHalfPrice(it, low) }.map { it.weekStart }.distinct().sorted()
        val medianInterval = medianIntervalDays(halfWeeks)
        val lastHalf = halfWeeks.lastOrNull()
        val daysSince = lastHalf?.let { (today.toEpochDay() - it).coerceAtLeast(0L) }

        val stats = CycleStats(
            historicalLowUnitCents = low,
            medianIntervalDays = medianInterval,
            daysSinceHalfPrice = daysSince,
            halfPriceWeekCount = halfWeeks.size,
            halfPriceWeeks = halfWeeks,
        )

        val current = usable.maxByOrNull { it.weekStart }!!
        val currentWeek = wednesdayWeekStartEpochDay(today)
        val latestIsCurrent = current.weekStart >= currentWeek - 7 // allow last week's row if none yet
        val ratio = ratioToWas(current)
        val halfNow = isHalfPrice(current, low)
        val nearLow = low != null && isNearLow(current.unitPriceCents, low)
        val belowTarget = targetUnitCents != null && current.unitPriceCents <= targetUnitCents

        val enoughHistory = usable.size >= 2
        val state = when {
            !enoughHistory && !halfNow && !belowTarget -> DealState.INSUFFICIENT_DATA
            enoughHistory && nearLow -> DealState.RECORD_LOW
            halfNow -> DealState.HALF_PRICE
            belowTarget -> DealState.BELOW_TARGET
            isApproaching(daysSince, medianInterval) -> DealState.APPROACHING_CYCLE
            ratio != null && ratio <= MINOR_PROMO_RATIO && ratio > HALF_PRICE_RATIO -> DealState.MINOR_PROMO
            else -> if (!enoughHistory) DealState.INSUFFICIENT_DATA else DealState.WATCHING
        }

        return DealVerdict(
            state = state,
            stats = stats,
            currentUnitCents = current.unitPriceCents,
            currentBasis = current.unitBasis,
            currentWasCents = current.wasPriceCents,
            isHalfPriceWeek = halfNow,
            ratioToWas = ratio,
        )
    }

    fun isHalfPrice(observation: PriceObservation, historicalLowUnitCents: Long?): Boolean {
        val ratio = ratioToWas(observation)
        if (ratio != null && ratio <= HALF_PRICE_RATIO) return true
        if (looksLikeHalfPriceLabel(observation.promoLabel)) return true
        // Near the historical low without a "was" price is a record-low signal, not half-price.
        val low = historicalLowUnitCents ?: return false
        return isNearLow(observation.unitPriceCents, low) && ratio != null && ratio <= 0.70
    }

    fun ratioToWas(observation: PriceObservation): Double? {
        val was = observation.wasPriceCents ?: return null
        if (was <= 0L || observation.priceCents < 0L) return null
        return observation.priceCents.toDouble() / was.toDouble()
    }

    fun isNearLow(unitCents: Long, lowCents: Long): Boolean {
        if (lowCents <= 0L) return unitCents <= 0L
        val margin = maxOf(RECORD_LOW_CENTS, (lowCents * RECORD_LOW_MARGIN).roundToLong())
        return unitCents <= lowCents + margin
    }

    fun medianIntervalDays(halfPriceWeekStarts: List<Long>): Long? {
        if (halfPriceWeekStarts.size < MIN_HALF_PRICE_SAMPLES) return null
        val gaps = halfPriceWeekStarts.zipWithNext { a, b -> b - a }.filter { it > 0 }
        if (gaps.isEmpty()) return null
        val sorted = gaps.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 0) {
            ((sorted[mid - 1] + sorted[mid]) / 2.0).roundToLong()
        } else {
            sorted[mid]
        }
    }

    private fun isApproaching(daysSince: Long?, medianInterval: Long?): Boolean {
        if (daysSince == null || medianInterval == null || medianInterval <= 0L) return false
        val remaining = medianInterval - daysSince
        return remaining in 1..APPROACHING_DAYS
    }

    private fun dominantBasis(rows: List<PriceObservation>): UnitBasis =
        rows.groupingBy { it.unitBasis }.eachCount().maxByOrNull { it.value }?.key
            ?: rows.last().unitBasis

    private fun looksLikeHalfPriceLabel(label: String?): Boolean {
        if (label.isNullOrBlank()) return false
        val t = label.lowercase()
        return t.contains("1/2") || t.contains("half") || t.contains("50%")
    }
}

/** Absolute day gap helper kept package-visible for tests that assert week spacing. */
fun absDayGap(a: Long, b: Long): Long = abs(a - b)

