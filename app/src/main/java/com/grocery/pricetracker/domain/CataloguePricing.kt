package com.grocery.pricetracker.domain

import com.grocery.pricetracker.data.PriceSnapshot
import com.grocery.pricetracker.model.UnitType
import kotlin.math.roundToLong

/**
 * Resolves the canonical tracked price and unit basis for a catalogue hit:
 * - Weighted produce/deli (UnitType.KG or hit.weighted): tracks the per-kg shelf price
 *   (scaling any "was" price onto the same per-kg basis so half-price ratios stay comparable).
 * - Fixed-pack items: tracks the pack's own shelf price without converting to /100g.
 */
object CataloguePricing {

    data class TrackedPrice(
        val priceCents: Long,
        val wasPriceCents: Long?,
        val basis: UnitBasis,
    )

    fun resolve(hit: CatalogueHit, productUnitType: UnitType): TrackedPrice? {
        val isWeightedTrack = productUnitType == UnitType.KG || hit.weighted
        if (isWeightedTrack) {
            val perKg = resolvePerKgCents(hit) ?: return null
            val rawNow = hit.priceCents
            val rawWas = hit.wasPriceCents?.takeIf { it > 0L }
            val scaledWas = when {
                rawWas == null -> null
                rawNow != null && rawNow > 0L && rawWas > rawNow && perKg != rawNow ->
                    (perKg.toDouble() * rawWas.toDouble() / rawNow.toDouble()).roundToLong()
                rawWas > perKg -> rawWas
                else -> null
            }
            return TrackedPrice(
                priceCents = perKg,
                wasPriceCents = scaledWas,
                basis = UnitBasis.PER_KG,
            )
        }
        val packNow = hit.priceCents?.takeIf { it > 0L } ?: return null
        val packWas = hit.wasPriceCents?.takeIf { it > packNow }
        return TrackedPrice(
            priceCents = packNow,
            wasPriceCents = packWas,
            basis = UnitBasis.EACH,
        )
    }

    private fun resolvePerKgCents(hit: CatalogueHit): Long? {
        val unitCents = hit.unitPriceCents?.takeIf { it > 0L }
        val measure = hit.unitMeasure?.lowercase()?.replace(" ", "").orEmpty()
        if (unitCents != null) {
            when {
                measure in setOf("1kg", "kg", "perkg", "/kg", "/1kg") -> return unitCents
                measure in setOf("100g", "per100g", "/100g") -> return unitCents * 10L
                hit.weighted && measure !in setOf("1ea", "ea", "each", "1l", "l", "100ml") ->
                    return unitCents
            }
        }
        return hit.priceCents?.takeIf { it > 0L }
    }

    fun format(cents: Long, basis: UnitBasis): String =
        if (basis == UnitBasis.PER_KG) UnitPrice.format(cents, basis) else Money.format(cents)

    data class StoreQuote(
        val storeCode: String,
        val storeName: String,
        val priceCents: Long,
        val wasPriceCents: Long?,
        val source: String,
    )

    data class MultiStoreSummary(
        val lowest: StoreQuote,
        val quotes: List<StoreQuote>,
        val isReceiptFallback: Boolean,
    )

    private fun trackedCents(snap: PriceSnapshot, isKg: Boolean): Long =
        if (isKg && snap.unitBasis == UnitBasis.PER_KG.name) snap.unitPriceCents else snap.priceCents

    /**
     * Summarizes the latest week's per-store quotes (sorted ascending by price).
     * Prefers local-store snapshots over national "default" fallback when both exist in the same week.
     */
    fun summarizeCurrentWeek(snapshots: List<PriceSnapshot>, isKg: Boolean): MultiStoreSummary? {
        if (snapshots.isEmpty()) return null
        val latestWeek = snapshots.maxOf { it.weekStart }
        val weekSnaps = snapshots.filter { it.weekStart == latestWeek }
        val onlineLocal = weekSnaps.filter {
            it.source != "receipt_fallback" && it.storeCode.isNotBlank() && it.storeCode != "default" && it.storeCode != "7674"
        }
        val active = when {
            onlineLocal.isNotEmpty() -> onlineLocal
            weekSnaps.any { it.source != "receipt_fallback" } -> weekSnaps.filter { it.source != "receipt_fallback" }
            else -> weekSnaps
        }
        val quotes = active
            .groupBy { it.storeCode.ifBlank { "local" } }
            .values
            .map { group ->
                val latest = group.maxBy { it.capturedAt }
                val code = latest.storeCode.ifBlank { "local" }
                StoreQuote(
                    storeCode = code,
                    storeName = ColesStores.displayName(code),
                    priceCents = trackedCents(latest, isKg),
                    wasPriceCents = latest.wasPriceCents,
                    source = latest.source,
                )
            }
            .sortedBy { it.priceCents }
        val lowest = quotes.firstOrNull() ?: return null
        val receiptOnly = active.all { it.source == "receipt_fallback" }
        return MultiStoreSummary(lowest = lowest, quotes = quotes, isReceiptFallback = receiptOnly)
    }

    /**
     * Builds weekly observations for cycle/deal analysis.
     * When multiple local stores are captured in the same week, uses the lowest local store price
     * for that week so alerts fire whenever any watched store hits a deal, while never mixing
     * national "default" fallback prices with local store history.
     */
    fun observationsFor(snapshots: List<PriceSnapshot>, isKg: Boolean): List<PriceObservation> {
        val basis = if (isKg) UnitBasis.PER_KG else UnitBasis.EACH
        val hasLocal = snapshots.any { it.storeCode.isNotBlank() && it.storeCode != "default" && it.storeCode != "7674" }
        val pool = if (hasLocal) {
            snapshots.filter { it.storeCode != "default" && it.storeCode != "7674" }
        } else {
            snapshots
        }
        return pool
            .groupBy { it.weekStart }
            .toSortedMap()
            .values
            .map { weekGroup ->
                val best = weekGroup.minBy { trackedCents(it, isKg) }
                val cents = trackedCents(best, isKg)
                PriceObservation(
                    weekStart = best.weekStart,
                    priceCents = cents,
                    wasPriceCents = best.wasPriceCents,
                    unitPriceCents = cents,
                    unitBasis = basis,
                    promoLabel = best.promoLabel,
                )
            }
    }
}
