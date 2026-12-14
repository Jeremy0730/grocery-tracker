package com.grocery.pricetracker.domain

import java.util.Locale

/** One printed line of an e-receipt: text on the left, amount (may be blank) on the right. */
data class ReceiptRow(val description: String, val amount: String)

/**
 * Turns e-receipt rows into items. Handles both layouts seen on Woolworths receipts:
 * a quantity/weight line before the item, or the item name followed by the weight line that holds the amount.
 */
object ReceiptRowParser {
    private val amountRegex = Regex("^-?\\$?\\s*\\d+(?:\\.\\d{1,2})?$")
    private val qtyLine = Regex(
        "(\\d+(?:\\.\\d+)?\\s*(?:kg|kgs)\\b)|(\\d+(?:\\.\\d+)?\\s*@)|(^\\s*qty\\b)",
        RegexOption.IGNORE_CASE,
    )
    private val skipPrefixes = listOf(
        "subtotal", "sub total", "total", "eft", "eftpos", "visa", "mastercard", "amex", "cash", "change",
        "gst", "rounding", "balance", "everyday rewards", "points", "card", "account", "auth", "tax invoice",
        "abn", "thank", "store", "promotional", "you saved", "your savings", "total savings",
    )

    fun parse(rows: List<ReceiptRow>): List<ParsedItem> {
        val items = mutableListOf<ParsedItem>()
        var pendingQty: String? = null
        var pendingName: String? = null
        for (row in rows) {
            val desc = normalizeSpace(row.description)
            val amountText = row.amount.trim().replace(",", "")
            if (desc.isEmpty() && amountText.isEmpty()) continue
            val lower = desc.lowercase(Locale.US)
            if (skipPrefixes.any { lower.startsWith(it) }) {
                pendingQty = null
                pendingName = null
                continue
            }
            val amount = amountText.takeIf { amountRegex.matches(it) }?.let { parseSigned(it) }
            if (lower.startsWith("price reduced") || lower.startsWith("special") || lower.contains("discount")) {
                // A negative amount here is a reduction on the previous item.
                if (amount != null && amount < 0 && items.isNotEmpty()) {
                    val last = items.removeAt(items.lastIndex)
                    val total = (last.lineTotalCents + amount).coerceAtLeast(0)
                    val unit = if (last.quantity == 1.0) total else last.unitPriceCents
                    items += last.copy(lineTotalCents = total, unitPriceCents = unit)
                }
                continue
            }
            val isQty = qtyLine.containsMatchIn(desc) && cleanQtyName(desc).count { it.isLetter() } < 3
            if (amount == null) {
                if (isQty) pendingQty = desc else pendingName = desc
                continue
            }
            val price = "$" + Money.formatPlain(kotlin.math.abs(amount))
            val item = when {
                isQty && pendingName != null -> ReceiptParser.buildItem(pendingName, listOf(desc, price))
                pendingQty != null -> ReceiptParser.buildItem(desc, listOf(pendingQty, price))
                else -> ReceiptParser.buildItem(desc, listOf(price))
            }
            if (item != null && amount >= 0) items += item
            pendingQty = null
            pendingName = null
        }
        return items
    }

    private fun cleanQtyName(text: String): String = text
        .replace(Regex("(?i)\\b(kg|kgs|net|qty|each|ea|@|per)\\b"), " ")
        .replace(Regex("[\\d.$/@]"), " ")

    private fun parseSigned(text: String): Long? {
        val negative = text.startsWith("-")
        val cents = Money.parse(text.removePrefix("-")) ?: return null
        return if (negative) -cents else cents
    }
}
