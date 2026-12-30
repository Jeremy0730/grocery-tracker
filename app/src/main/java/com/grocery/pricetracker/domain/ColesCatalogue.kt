package com.grocery.pricetracker.domain

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToLong

/** Reads Coles catalogue rows out of a search or product page's `__NEXT_DATA__` or `_next/data` JSON. */
object ColesCatalogue {
    private val nextData = Regex(
        """<script id="__NEXT_DATA__" type="application/json">([\s\S]*?)</script>""",
    )

    fun hitsFromHtml(html: String): List<CatalogueHit> {
        val json = nextData.find(html)?.groupValues?.get(1) ?: return emptyList()
        return hitsFromNextData(json)
    }

    fun hitsFromNextData(json: String): List<CatalogueHit> {
        if (json.isBlank()) return emptyList()
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
        if (isErrorRoot(root)) return emptyList()
        val found = LinkedHashMap<Int, CatalogueHit>()
        walk(root, found)
        return found.values.take(24)
    }

    fun extractBuildId(json: String): String? {
        if (json.isBlank()) return null
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        return root.optString("buildId").trim().ifBlank { null }
    }

    private val storeIdRe = Regex(""""(?:fulfillmentStoreId|storeId)"\s*:\s*"0*(\d{1,5})[^"]*"""")

    /** Extracts the active Coles 4-digit storeId (e.g. "0404", "7674") from __NEXT_DATA__ JSON. */
    fun extractStoreId(json: String): String? {
        val matches = storeIdRe.findAll(json).map { it.groupValues[1].padStart(4, '0') }.toList()
        return matches.firstOrNull { it != "7674" }
    }

    fun isErrorNextData(json: String): Boolean {
        if (json.isBlank()) return false
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return false
        return isErrorRoot(root)
    }

    private fun isErrorRoot(root: JSONObject): Boolean {
        if (root.optString("page") == "/_error") return true
        val err = root.optJSONObject("err")
        if (err != null && err.optInt("statusCode") >= 500) return true
        return false
    }

    private fun walk(node: Any?, found: LinkedHashMap<Int, CatalogueHit>) {
        when (node) {
            is JSONObject -> {
                hitOf(node)?.let { hit -> if (hit.id !in found) found[hit.id] = hit }
                val keys = node.keys()
                while (keys.hasNext()) walk(node.opt(keys.next()), found)
            }
            is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i), found)
        }
    }

    private fun hitOf(node: JSONObject): CatalogueHit? {
        val id = node.opt("id") as? Number ?: return null
        val name = node.optString("name")
        if (name.isBlank()) return null
        val uris = node.optJSONArray("imageUris") ?: return null
        val uri = uris.optJSONObject(0)?.optString("uri")?.ifBlank { null } ?: return null
        val pricing = node.optJSONObject("pricing")
        val unit = pricing?.optJSONObject("unit")
        val priceFields = pricingFields(pricing)
        return CatalogueHit(
            id = id.toInt(),
            name = name,
            brand = node.optString("brand"),
            size = node.optString("size"),
            description = node.optString("description").take(160),
            uri = uri,
            weighted = unit?.optBoolean("isWeighted") == true,
            priceCents = priceFields.nowCents,
            wasPriceCents = priceFields.wasCents,
            unitPriceCents = priceFields.unitCents,
            unitMeasure = priceFields.unitMeasure,
            promoLabel = priceFields.promoLabel,
        )
    }

    /**
     * Pulls current / was / unit prices and a short promo label from Coles' `pricing` object.
     * Amounts in the JSON are dollars; we store cents.
     */
    private val comparableRe = Regex(
        """\$\s*(\d+(?:\.\d+)?)\s*(?:/|per)\s*(\d*\s*(?:kg|g|ml|l|ea|each))""",
        RegexOption.IGNORE_CASE,
    )

    fun pricingFields(pricing: JSONObject?): PricingFields {
        if (pricing == null) return PricingFields()
        val now = moneyToCents(pricing.opt("now"))
            ?: moneyToCents(pricing.opt("price"))
        val was = (moneyToCents(pricing.opt("was"))
            ?: moneyToCents(pricing.opt("wasPrice")))
            ?.takeIf { it > 0L && (now == null || it > now) }
        val unit = pricing.optJSONObject("unit")
        val isWeighted = unit?.optBoolean("isWeighted") == true
        val comparableText = pricing.optString("comparable").trim()
        val compMatch = comparableRe.find(comparableText)
        val compCents = compMatch?.groupValues?.get(1)?.let { moneyToCents(it) }
        val compMeasure = compMatch?.groupValues?.get(2)?.lowercase()?.replace(" ", "")

        val unitCents = moneyToCents(unit?.opt("price"))
            ?: moneyToCents(pricing.opt("unitPrice"))
            ?: compCents
        val rawMeasure = unitMeasureOf(unit)
        val rawNorm = rawMeasure?.lowercase()?.replace(" ", "")
        // Coles weighted produce JSON often reports ofMeasureQuantity=1, ofMeasureUnits="g"
        // even when unit.price is per 1kg and comparable is "$4.00/ 1kg".
        val measure = when {
            compMeasure != null && (rawNorm == null || rawNorm == "1g" || isWeighted) -> compMeasure
            isWeighted && (rawNorm == null || rawNorm == "1g") -> "1kg"
            rawMeasure != null -> rawMeasure
            else -> pricing.optString("unitPriceDescription").ifBlank { null }
                ?: comparableText.ifBlank { null }
        }
        val promo = sequenceOf(
            pricing.optString("offerDescription"),
            pricing.optString("specialType"),
            pricing.optString("promotionType"),
        ).map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.equals("null", true) }
        return PricingFields(
            nowCents = now,
            wasCents = was,
            unitCents = unitCents,
            unitMeasure = measure,
            promoLabel = promo,
        )
    }

    data class PricingFields(
        val nowCents: Long? = null,
        val wasCents: Long? = null,
        val unitCents: Long? = null,
        val unitMeasure: String? = null,
        val promoLabel: String? = null,
    )

    private fun unitMeasureOf(unit: JSONObject?): String? {
        if (unit == null) return null
        val qty = unit.opt("ofMeasureQuantity") as? Number
        val units = unit.optString("ofMeasureUnits").ifBlank { null } ?: return null
        return if (qty != null) {
            val q = qty.toDouble()
            val qText = if (q == q.toLong().toDouble()) q.toLong().toString() else q.toString()
            "$qText$units"
        } else {
            units
        }
    }

    /** Coles prices are dollars (number or string). Returns cents, or null when missing. */
    fun moneyToCents(value: Any?): Long? = when (value) {
        null, JSONObject.NULL -> null
        is Number -> {
            val dollars = value.toDouble()
            if (dollars.isNaN() || dollars < 0) null else (dollars * 100.0).roundToLong()
        }
        is String -> Money.parse(value)
        else -> null
    }
}
