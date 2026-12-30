package com.grocery.pricetracker.domain

import com.grocery.pricetracker.model.Store
import java.time.LocalDate
import kotlin.math.abs

/**
 * Two-layer deduplication for receipts arriving from different sources
 * (Coles WebView sync, e-receipt emails/PDFs, or manual/OCR imports).
 *
 * Layer 1 (Primary key): normalized receipt / transaction / docket externalId.
 * Layer 2 (Content fingerprint fallback): same store, matching date (and within +-5 minutes
 * when both have timestamps), exact totalCents, same item count, and matching normalized
 * line-item price & name fingerprint.
 */
object OrderDedup {

    const val TIME_TOLERANCE_MINUTES = 5

    data class LineFingerprint(
        val rawName: String,
        val lineTotalCents: Long,
        val quantity: Double = 1.0,
    )

    data class OrderCandidate(
        val store: Store,
        val externalId: String?,
        val date: LocalDate,
        val timeMinutes: Int? = null,
        val totalCents: Long,
        val lines: List<LineFingerprint>,
    )

    data class ExistingOrder(
        val purchaseId: Long,
        val store: Store,
        val externalId: String?,
        val date: LocalDate,
        val timeMinutes: Int? = null,
        val totalCents: Long,
        val lines: List<LineFingerprint>,
    )

    enum class MatchKind {
        NONE,
        EXTERNAL_ID,
        CONTENT_FINGERPRINT,
    }

    data class MatchResult(
        val kind: MatchKind,
        val existing: ExistingOrder? = null,
    ) {
        val isDuplicate: Boolean get() = kind != MatchKind.NONE
    }

    /**
     * Normalizes a receipt/transaction/order ID into a canonical form such as "COLES:123456789".
     * Returns null when [rawId] is blank or contains no alphanumeric identifier.
     */
    fun normalizeExternalId(store: Store, rawId: String?): String? {
        val raw = rawId?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val strippedPrefix = raw
            .replace(Regex("""^(?i)(COLES|WOOLWORTHS|WW|MAIL|EMAIL|RECEIPT|DOCKET|TXN|ORDER)[:\s#-]+"""), "")
            .replace(Regex("""^(?i)(MAIL|EMAIL|RECEIPT|DOCKET)[:\s#-]+"""), "")
        val cleaned = strippedPrefix
            .uppercase()
            .replace(Regex("[^A-Z0-9]"), "")
        if (cleaned.length < 4) return null
        val prefix = when (store) {
            Store.COLES -> "COLES"
            Store.WOOLWORTHS -> "WW"
        }
        return "$prefix:$cleaned"
    }

    /**
     * Finds the first matching existing order using Layer 1 (externalId) then Layer 2 (fingerprint).
     */
    fun findDuplicate(
        candidate: OrderCandidate,
        existingOrders: List<ExistingOrder>,
        ignoredExternalIds: Set<String> = emptySet(),
    ): MatchResult {
        val candId = normalizeExternalId(candidate.store, candidate.externalId)
        if (candId != null) {
            val normalizedIgnored = ignoredExternalIds
                .mapNotNull { normalizeExternalId(candidate.store, it) ?: it.trim().uppercase().ifEmpty { null } }
                .toSet()
            if (candId in normalizedIgnored) {
                return MatchResult(MatchKind.EXTERNAL_ID, null)
            }
            for (ex in existingOrders) {
                val exId = normalizeExternalId(ex.store, ex.externalId)
                if (exId != null && exId == candId) {
                    return MatchResult(MatchKind.EXTERNAL_ID, ex)
                }
            }
        }

        for (ex in existingOrders) {
            if (matchesByFingerprint(candidate, ex)) {
                return MatchResult(MatchKind.CONTENT_FINGERPRINT, ex)
            }
        }
        return MatchResult(MatchKind.NONE, null)
    }

    fun matchesByFingerprint(candidate: OrderCandidate, existing: ExistingOrder): Boolean {
        if (candidate.store != existing.store) return false
        if (candidate.totalCents != existing.totalCents) return false
        if (!datesMatch(candidate.date, candidate.timeMinutes, existing.date, existing.timeMinutes)) {
            return false
        }
        val candLines = candidate.lines
        val exLines = existing.lines
        if (candLines.isEmpty() || exLines.isEmpty()) {
            // If neither side has line breakdown, fall back to store + date + exact total.
            return candLines.isEmpty() && exLines.isEmpty()
        }
        if (candLines.size != exLines.size) return false

        // Exact sorted line-total multiset must match (cents-accurate).
        val candTotals = candLines.map { it.lineTotalCents }.sorted()
        val exTotals = exLines.map { it.lineTotalCents }.sorted()
        if (candTotals != exTotals) return false

        // Normalized line-item token overlap handles minor abbreviation differences between
        // Coles e-receipts and Coles web order history while rejecting different orders.
        val candTokens = candLines.map { lineTokens(it.rawName) }
        val exTokens = exLines.map { lineTokens(it.rawName) }
        val matched = countMatchedLines(candLines, candTokens, exLines, exTokens)
        val required = if (candLines.size == 1) 1 else ((candLines.size * 60 + 99) / 100)
        return matched >= required
    }

    private fun datesMatch(
        d1: LocalDate,
        t1: Int?,
        d2: LocalDate,
        t2: Int?,
    ): Boolean {
        if (t1 != null && t2 != null) {
            val m1 = d1.toEpochDay() * 1440L + t1
            val m2 = d2.toEpochDay() * 1440L + t2
            return abs(m1 - m2) <= TIME_TOLERANCE_MINUTES
        }
        return d1 == d2
    }

    private fun lineTokens(rawName: String): Set<String> {
        val norm = normalizeProductName(rawName)
        return norm.split(' ')
            .asSequence()
            .map { it.trim() }
            .filter { it.length >= 2 }
            .filterNot { it in NOISE_TOKENS }
            .toSet()
    }

    private fun countMatchedLines(
        candLines: List<LineFingerprint>,
        candTokens: List<Set<String>>,
        exLines: List<LineFingerprint>,
        exTokens: List<Set<String>>,
    ): Int {
        val used = BooleanArray(exLines.size)
        var matched = 0
        for (i in candLines.indices) {
            val price = candLines[i].lineTotalCents
            val tokens = candTokens[i]
            var bestIdx = -1
            var bestScore = 0.0
            for (j in exLines.indices) {
                if (used[j] || exLines[j].lineTotalCents != price) continue
                val score = tokenSimilarity(tokens, exTokens[j])
                if (score > bestScore) {
                    bestScore = score
                    bestIdx = j
                }
            }
            if (bestIdx >= 0 && bestScore >= 0.34) {
                used[bestIdx] = true
                matched++
            }
        }
        return matched
    }

    private fun tokenSimilarity(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() && b.isEmpty()) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        var shared = 0
        for (ta in a) {
            if (ta in b || b.any { tb -> (ta.length >= 4 && tb.startsWith(ta)) || (tb.length >= 4 && ta.startsWith(tb)) }) {
                shared++
            }
        }
        val minSize = minOf(a.size, b.size)
        return shared.toDouble() / minSize.toDouble()
    }

    private val NOISE_TOKENS = setOf("coles", "woolworths", "ea", "each", "pack", "pk", "the", "and")
}
