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

    fun observationsFor(snapshots: List<PriceSnapshot>, isKg: Boolean): List<PriceObservation> {
        val basis = if (isKg) UnitBasis.PER_KG else UnitBasis.EACH
        val latestStore = snapshots.maxByOrNull { it.weekStart }?.storeCode
        val consistent = if (latestStore != null) {
            // Keep history on the same store pricing basis (avoid mixing national fallback with local store).
            val filtered = snapshots.filter { it.storeCode == latestStore || (it.storeCode == null && latestStore != "default") }
            filtered.ifEmpty { snapshots }
        } else {
            snapshots
        }
        return consistent.map { snap ->
            val trackedCents = if (isKg && snap.unitBasis == UnitBasis.PER_KG.name) {
                snap.unitPriceCents
            } else {
                snap.priceCents
            }
            PriceObservation(
                weekStart = snap.weekStart,
                priceCents = trackedCents,
                wasPriceCents = snap.wasPriceCents,
                unitPriceCents = trackedCents,
                unitBasis = basis,
                promoLabel = snap.promoLabel,
            )
        }
    }
}
