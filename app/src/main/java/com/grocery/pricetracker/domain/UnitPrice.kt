package com.grocery.pricetracker.domain

import com.grocery.pricetracker.model.UnitType
import kotlin.math.roundToLong

/** How a normalised unit price is expressed. */
enum class UnitBasis(val label: String) {
    PER_100G("$/100g"),
    PER_1L("$/1L"),
    PER_KG("$/kg"),
    EACH("$/each"),
}

data class PackSize(
    /** Amount of the base measure in one sellable unit (grams or millilitres). */
    val amount: Double,
    val measure: Measure,
    /** How many sellable units are in the pack (e.g. 6 in "6x375ml"). */
    val packCount: Int = 1,
) {
    enum class Measure { G, ML, EACH }

    val totalAmount: Double get() = amount * packCount.coerceAtLeast(1)
}

data class NormalisedUnitPrice(
    val cents: Long,
    val basis: UnitBasis,
)

/**
 * Parses pack sizes and turns shelf prices into comparable unit prices
 * (`$/100g`, `$/1L`, `$/kg`, or `$/each`).
 */
object UnitPrice {
    private val multiPack = Regex("""(?i)(\d+)\s*[x×]\s*(\d+(?:\.\d+)?)\s*(kg|g|ml|l)\b""")
    private val packOf = Regex("""(?i)(\d+(?:\.\d+)?)\s*(kg|g|ml|l)\s*[x×]?\s*(\d+)\s*(?:pack|pk)\b""")
    private val packSuffix = Regex("""(?i)(\d+)\s*(?:pack|pk)\b.*?(\d+(?:\.\d+)?)\s*(kg|g|ml|l)\b""")
    private val single = Regex("""(?i)(\d+(?:\.\d+)?)\s*(kg|g|ml|l)\b""")
    private val eachHint = Regex("""(?i)\b(each|ea|1ea)\b""")

    fun parsePackSize(text: String?): PackSize? {
        if (text.isNullOrBlank()) return null
        multiPack.find(text)?.let { m ->
            val count = m.groupValues[1].toIntOrNull() ?: return@let
            val raw = m.groupValues[2].toDoubleOrNull() ?: return@let
            val (amount, measure) = toBase(raw, m.groupValues[3]) ?: return@let
            return PackSize(amount, measure, count.coerceAtLeast(1))
        }
        packOf.find(text)?.let { m ->
            val raw = m.groupValues[1].toDoubleOrNull() ?: return@let
            val (amount, measure) = toBase(raw, m.groupValues[2]) ?: return@let
            val count = m.groupValues[3].toIntOrNull() ?: return@let
            return PackSize(amount, measure, count.coerceAtLeast(1))
        }
        packSuffix.find(text)?.let { m ->
            val count = m.groupValues[1].toIntOrNull() ?: return@let
            val raw = m.groupValues[2].toDoubleOrNull() ?: return@let
            val (amount, measure) = toBase(raw, m.groupValues[3]) ?: return@let
            return PackSize(amount, measure, count.coerceAtLeast(1))
        }
        single.find(text)?.let { m ->
            val raw = m.groupValues[1].toDoubleOrNull() ?: return@let
            val (amount, measure) = toBase(raw, m.groupValues[2]) ?: return@let
            return PackSize(amount, measure, 1)
        }
        if (eachHint.containsMatchIn(text)) {
            return PackSize(1.0, PackSize.Measure.EACH, 1)
        }
        return null
    }

    /**
     * Normalises [priceCents] for one sellable item described by [sizeText].
     * When Coles already publishes a unit price, prefer that via [catalogueUnitCents]/[catalogueUnitMeasure].
     * When the pack size is unknown, falls back to [unitType]: `KG` → `$/kg`, else `$/each`.
     */
    fun normalise(
        priceCents: Long,
        sizeText: String?,
        unitType: UnitType = UnitType.EACH,
        catalogueUnitCents: Long? = null,
        catalogueUnitMeasure: String? = null,
    ): NormalisedUnitPrice {
        catalogueUnit(catalogueUnitCents, catalogueUnitMeasure)?.let { return it }
        val pack = parsePackSize(sizeText)
        if (pack != null) {
            val total = pack.totalAmount
            return when (pack.measure) {
                PackSize.Measure.G -> NormalisedUnitPrice(scale(priceCents, total, 100.0), UnitBasis.PER_100G)
                PackSize.Measure.ML -> NormalisedUnitPrice(scale(priceCents, total, 1000.0), UnitBasis.PER_1L)
                PackSize.Measure.EACH -> NormalisedUnitPrice(priceCents, UnitBasis.EACH)
            }
        }
        return when (unitType) {
            UnitType.KG -> NormalisedUnitPrice(priceCents, UnitBasis.PER_KG)
            UnitType.EACH -> NormalisedUnitPrice(priceCents, UnitBasis.EACH)
        }
    }

    /** Prefer Coles' own unit-price figure when it is present and usable. */
    fun catalogueUnit(unitCents: Long?, measureText: String?): NormalisedUnitPrice? {
        if (unitCents == null || unitCents < 0L) return null
        val measure = measureText?.trim()?.lowercase().orEmpty()
        if (measure.isEmpty()) return null
        return when {
            measure.contains("100g") || measure == "g" || measure == "100 g" ->
                NormalisedUnitPrice(unitCents, UnitBasis.PER_100G)
            measure.contains("100ml") || measure.contains("100 ml") ->
                NormalisedUnitPrice(unitCents * 10, UnitBasis.PER_1L)
            measure.contains("1l") || measure == "l" || measure.contains("1 l") ||
                measure.endsWith("/l") || measure == "per l" ->
                NormalisedUnitPrice(unitCents, UnitBasis.PER_1L)
            measure.contains("1kg") || measure == "kg" || measure.contains("1 kg") ||
                measure.endsWith("/kg") || measure == "per kg" ->
                NormalisedUnitPrice(unitCents, UnitBasis.PER_KG)
            measure.contains("ea") || measure.contains("each") ->
                NormalisedUnitPrice(unitCents, UnitBasis.EACH)
            else -> null
        }
    }

    fun format(cents: Long, basis: UnitBasis): String =
        "${Money.format(cents)}/${basis.label.removePrefix("$/")}"

    private fun toBase(value: Double, unit: String): Pair<Double, PackSize.Measure>? = when (unit.lowercase()) {
        "g" -> value to PackSize.Measure.G
        "kg" -> (value * 1000.0) to PackSize.Measure.G
        "ml" -> value to PackSize.Measure.ML
        "l" -> (value * 1000.0) to PackSize.Measure.ML
        else -> null
    }

    private fun scale(priceCents: Long, totalAmount: Double, perUnits: Double): Long {
        if (totalAmount <= 0.0) return priceCents
        return (priceCents.toDouble() * perUnits / totalAmount).roundToLong()
    }
}
