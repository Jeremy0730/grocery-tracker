package com.grocery.pricetracker.domain

import com.grocery.pricetracker.R
import com.grocery.pricetracker.str
import com.grocery.pricetracker.data.PricePoint
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class PriceStats(
    val count: Int,
    val minCents: Long?,
    val maxCents: Long?,
    val avgCents: Long?,
    val latest: PricePoint?,
)

fun priceStats(history: List<PricePoint>): PriceStats {
    if (history.isEmpty()) return PriceStats(0, null, null, null, null)
    val sorted = history.sortedWith(compareByDescending<PricePoint> { it.purchasedAt }.thenByDescending { it.lineId })
    val latest = sorted.first()
    val sameUnit = sorted.filter { it.unitType == latest.unitType }
    val prices = sameUnit.map { it.unitPriceCents }
    return PriceStats(
        count = sameUnit.size,
        minCents = prices.minOrNull(),
        maxCents = prices.maxOrNull(),
        avgCents = prices.average().roundToLong(),
        latest = latest,
    )
}

fun shelfComparison(shelfCents: Long, history: List<PricePoint>): String {
    val stats = priceStats(history)
    val latest = stats.latest ?: return str(R.string.shelf_no_history)
    val min = stats.minCents ?: return str(R.string.shelf_no_history)
    return str(
        R.string.shelf_join,
        describeDiff(shelfCents, latest.unitPriceCents, str(R.string.shelf_label_latest)),
        describeDiff(shelfCents, min, str(R.string.shelf_label_lowest)),
    )
}

private fun describeDiff(current: Long, base: Long, label: String): String {
    val diff = current - base
    if (abs(diff) <= 1L) return str(R.string.shelf_same_as, label)
    val amount = Money.format(abs(diff))
    val text = str(if (diff < 0) R.string.shelf_cheaper else R.string.shelf_dearer, amount, label)
    if (base <= 0L) return text
    val percent = (diff.toDouble() / base.toDouble() * 100).roundToInt()
    val signed = if (percent > 0) "+$percent%" else "$percent%"
    return str(R.string.shelf_with_percent, text, signed)
}
