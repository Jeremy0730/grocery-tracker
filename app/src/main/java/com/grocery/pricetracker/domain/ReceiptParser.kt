package com.grocery.pricetracker.domain

import com.grocery.pricetracker.model.Store
import com.grocery.pricetracker.model.UnitType
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs

data class ParsedItem(
    val name: String,
    val quantity: Double,
    val quantityText: String,
    val unitType: UnitType,
    val unitPriceCents: Long,
    val lineTotalCents: Long,
)

object ReceiptParser {
    private val money = Regex("\\$\\s*(\\d+\\.\\d{2})")
    private val perKg = Regex("\\$\\s*(\\d+\\.\\d{2})\\s*(?:/|per)\\s*kgs?", RegexOption.IGNORE_CASE)
    private val kgQty = Regex("(\\d+(?:\\.\\d+)?)\\s*kgs?\\b", RegexOption.IGNORE_CASE)
    private val atEach = Regex("(\\d+(?:\\.\\d+)?)\\s*@\\s*\\$?\\s*(\\d+\\.\\d{2})")
    private val qtyLabel = Regex("(?:qty|quantity)\\s*:?\\s*(\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE)
    private val eachWord = Regex("\\$\\s*(\\d+\\.\\d{2})\\s*(?:ea|each)\\b", RegexOption.IGNORE_CASE)
    private val timesPrice = Regex("(\\d+(?:\\.\\d+)?)\\s*[x×]\\s*\\$?\\s*(\\d+\\.\\d{2})", RegexOption.IGNORE_CASE)
    private val forDeal = Regex("(\\d+(?:\\.\\d+)?)\\s*for\\s*\\$\\s*(\\d+\\.\\d{2})", RegexOption.IGNORE_CASE)
    private val ignoredPrice = Regex(
        "(?:(?:was|save[d]?|saving[s]?|discount|off)\\s*\\$\\s*\\d+\\.\\d{2})|(?:\\$\\s*\\d+\\.\\d{2}\\s*(?:/|per)\\s*\\d+\\s*(?:g|ml|l|ea|each|sheets?)\\b)",
        RegexOption.IGNORE_CASE,
    )
    private val leftovers = setOf(
        "was", "save", "saved", "saving", "savings", "each", "ea", "net",
        "qty", "quantity", "kg", "kgs", "for", "off", "discount", "now", "only",
    )

    fun parse(lines: List<String>): List<ParsedItem> {
        val cleaned = lines.map { normalizeSpace(it) }.filter { it.isNotEmpty() && !isSkippable(it) }
        val items = mutableListOf<ParsedItem>()
        val pending = mutableListOf<String>()
        var index = 0
        while (index < cleaned.size) {
            val line = cleaned[index]
            if (isMetaLine(line)) {
                pending += line
                if (pending.size > 5) pending.removeAt(0)
                index++
                continue
            }
            val nameLine = line
            index++
            val following = mutableListOf<String>()
            while (index < cleaned.size && isMetaLine(cleaned[index]) && following.size < 6) {
                following += cleaned[index]
                index++
            }
            val metas = pending.toList() + following
            pending.clear()
            buildItem(nameLine, metas)?.let { items += it }
        }
        return items
    }

    fun detectStore(text: String): Store? {
        val lower = text.lowercase(Locale.US)
        val coles = Regex("\\bcoles\\b").containsMatchIn(lower)
        val woolworths = lower.contains("woolworth")
        return when {
            coles && !woolworths -> Store.COLES
            woolworths && !coles -> Store.WOOLWORTHS
            else -> null
        }
    }

    /** Australian receipts use day/month/year. */
    fun detectDate(text: String, today: LocalDate = LocalDate.now()): LocalDate? {
        val candidates = mutableListOf<LocalDate>()
        Regex("(\\d{1,2})[/.-](\\d{1,2})[/.-](\\d{2,4})").findAll(text).forEach { match ->
            parseNumericDate(match.groupValues[1], match.groupValues[2], match.groupValues[3])?.let {
                candidates += it
            }
        }
        Regex(
            "(\\d{1,2})\\s+(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\\s+(\\d{4})",
            RegexOption.IGNORE_CASE,
        ).findAll(text).forEach { match ->
            monthNumber(match.groupValues[2])?.let { month ->
                dateOrNull(match.groupValues[3].toInt(), month, match.groupValues[1].toInt())?.let {
                    candidates += it
                }
            }
        }
        return candidates.firstOrNull { !it.isAfter(today.plusDays(1)) && !it.isBefore(today.minusYears(10)) }
    }

    fun buildItem(nameLine: String, metas: List<String>): ParsedItem? {
        val name = cleanName(nameLine).ifBlank { return null }
        if (name.count { it.isLetter() } < 2) return null
        val blob = (listOf(nameLine) + metas).joinToString("\n")
        val metaBlob = metas.joinToString("\n")
        val perKgMatch = perKg.find(blob)
        val weighed = when {
            kgQty.find(metaBlob) != null &&
                (kgQty.find(metaBlob)!!.groupValues[1].contains('.') || perKgMatch != null) ->
                kgQty.find(metaBlob)
            perKgMatch != null -> kgQty.find(blob)
            else -> null
        }
        val unitType = if (perKgMatch != null || (weighed != null && weighed.groupValues[1].contains('.'))) {
            UnitType.KG
        } else {
            UnitType.EACH
        }
        val forMatch = forDeal.find(blob)
        val atMatch = atEach.find(blob)
        val timesMatch = timesPrice.find(blob)
        val qtyMatch = qtyLabel.find(blob)
        val eachMatch = eachWord.find(blob)
        val qtyText = when {
            unitType == UnitType.KG && weighed != null -> weighed.groupValues[1]
            forMatch != null -> forMatch.groupValues[1]
            atMatch != null -> atMatch.groupValues[1]
            timesMatch != null -> timesMatch.groupValues[1]
            qtyMatch != null -> qtyMatch.groupValues[1]
            else -> "1"
        }
        val quantity = qtyText.toDoubleOrNull() ?: return null
        if (quantity <= 0.0) return null
        val explicitUnit = when {
            perKgMatch != null -> cents(perKgMatch.groupValues[1])
            eachMatch != null -> cents(eachMatch.groupValues[1])
            atMatch != null -> cents(atMatch.groupValues[2])
            timesMatch != null -> cents(timesMatch.groupValues[2])
            else -> null
        }
        val explicitTotal = forMatch?.let { cents(it.groupValues[2]) }
        val derived = derive(significantPrices(blob), qtyText, explicitUnit, explicitTotal) ?: return null
        return ParsedItem(
            name = name,
            quantity = quantity,
            quantityText = qtyText,
            unitType = unitType,
            unitPriceCents = derived.first,
            lineTotalCents = derived.second,
        )
    }

    private fun derive(
        prices: List<Long>,
        qtyText: String,
        explicitUnit: Long?,
        explicitTotal: Long?,
    ): Pair<Long, Long>? {
        return try {
            if (explicitUnit != null) {
                val expected = Money.multiply(explicitUnit, qtyText)
                val others = prices.filter { price ->
                    price != explicitUnit || prices.count { it == explicitUnit } > 1
                }
                val total = explicitTotal ?: others
                    .minByOrNull { abs(it - expected) }
                    ?.takeIf { abs(it - expected) <= tolerance(expected) }
                    ?: expected
                return explicitUnit to total
            }
            if (explicitTotal != null) {
                return Money.divide(explicitTotal, qtyText) to explicitTotal
            }
            if (prices.isEmpty()) return null
            val qtyIsOne = BigDecimalOne(qtyText)
            if (qtyIsOne) {
                val last = prices.last()
                val max = prices.max()
                val paid = if (prices.size > 1 && last * 2 < max) max else last
                return paid to paid
            }
            var bestUnit = 0L
            var bestTotal = 0L
            var bestScore = Long.MAX_VALUE
            for (unit in prices.distinct()) {
                val expected = Money.multiply(unit, qtyText)
                for (total in prices) {
                    val score = abs(expected - total)
                    if (score < bestScore) {
                        bestScore = score
                        bestUnit = unit
                        bestTotal = total
                    }
                }
            }
            if (bestScore <= tolerance(bestTotal)) {
                bestUnit to bestTotal
            } else {
                val total = prices.last()
                Money.divide(total, qtyText) to total
            }
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun BigDecimalOne(qtyText: String): Boolean {
        return try {
            java.math.BigDecimal(qtyText.trim()).compareTo(java.math.BigDecimal.ONE) == 0
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun tolerance(cents: Long): Long = maxOf(3L, (kotlin.math.abs(cents) * 0.03).toLong())

    private fun significantPrices(blob: String): List<Long> {
        val ignored = ignoredPrice.findAll(blob).map { it.range }.toList()
        return money.findAll(blob)
            .filter { match -> ignored.none { match.range.first >= it.first && match.range.last <= it.last } }
            .map { cents(it.groupValues[1]) }
            .toList()
    }

    private fun cents(dollars: String): Long = Money.parse(dollars) ?: 0L

    fun isMetaLine(line: String): Boolean {
        if (!hasCommerceSignal(line)) return false
        val name = cleanName(line).lowercase(Locale.US)
        if (name.count { it.isLetter() } < 2) return true
        val words = name.split(" ")
            .map { word -> word.filter { it.isLetter() } }
            .filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        return words.all { it in leftovers }
    }

    private fun hasCommerceSignal(line: String): Boolean {
        if (line.contains('$')) return true
        if (line.contains("kg", ignoreCase = true)) return true
        if (qtyLabel.containsMatchIn(line)) return true
        if (Regex("\\d+(?:\\.\\d+)?\\s*@").containsMatchIn(line)) return true
        if (Regex("\\d+(?:\\.\\d+)?\\s*[x×]\\s*\\$", RegexOption.IGNORE_CASE).containsMatchIn(line)) return true
        if (forDeal.containsMatchIn(line)) return true
        return false
    }

    fun cleanName(nameLine: String): String {
        var text = nameLine
        text = ignoredPrice.replace(text, " ")
        text = forDeal.replace(text, " ")
        text = atEach.replace(text, " ")
        text = timesPrice.replace(text, " ")
        text = perKg.replace(text, " ")
        text = eachWord.replace(text, " ")
        text = qtyLabel.replace(text, " ")
        text = money.replace(text, " ")
        text = Regex("\\d+\\.\\d+\\s*kgs?\\s*(?:net\\b)?", RegexOption.IGNORE_CASE).replace(text, " ")
        text = Regex("\\bnet\\b", RegexOption.IGNORE_CASE).replace(text, " ")
        text = text.replace("@", " ")
        text = text.replace(Regex("[|•·]+"), " ")
        text = normalizeSpace(text).replace(Regex("(?:\\s+[%*✳✱※＊]+)+$"), "")
        text = text.replace(Regex("[%*✳✱※＊]+$"), "")
        text = text.replace(Regex("^(?:[%*✳✱※＊]+\\s*)+"), "")
        return text.trim { it in " -–|" }
    }

    private fun isSkippable(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.length < 2) return true
        val lower = trimmed.lowercase(Locale.US)
        if (lower in EXACT_HEADERS) return true
        val prefixes = listOf(
            "thank", "change", "eftpos", "visa", "mastercard", "flybuys",
            "everyday rewards", "www.", "http", "approved", "customer copy",
            "abn", "phone", "tel", "rounding", "you saved", "savings",
            "balance", "payment", "delivered", "collected", "order #", "order number",
            "tax invoice",
        )
        if (prefixes.any { lower == it || lower.startsWith("$it ") || lower.startsWith("$it:") }) return true
        if (Regex("(?i)^order\\s*#?\\s*\\d+").containsMatchIn(trimmed) && trimmed.length < 40) return true
        if (Regex("^\\d{1,2}[/.-]\\d{1,2}[/.-]\\d{2,4}$").matches(trimmed)) return true
        if (Regex("^\\d{6,}$").matches(trimmed)) return true
        if (Regex("(?i)^[a-z\\s]+(vic|nsw|qld|sa|wa|tas|act|nt)\\s+\\d{4}$").matches(trimmed)) return true
        if (Regex("(?i)^(sub\\s*)?total\\b").containsMatchIn(trimmed)) {
            val rest = Regex("(?i)^(sub\\s*)?total\\b").replace(trimmed, "")
            if (cleanName(rest).count { it.isLetter() } < 4) return true
        }
        if (Regex("(?i)\\bgst\\b").containsMatchIn(lower) && trimmed.contains('$') && lower.length < 24) {
            return true
        }
        return false
    }

    private fun parseNumericDate(first: String, second: String, yearText: String): LocalDate? {
        val year = yearText.toInt().let { if (it < 100) 2000 + it else it }
        val a = first.toInt()
        val b = second.toInt()
        return dateOrNull(year, b, a) ?: dateOrNull(year, a, b)
    }

    private fun dateOrNull(year: Int, month: Int, day: Int): LocalDate? {
        return try {
            LocalDate.of(year, month, day)
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun monthNumber(name: String): Int? = when (name.take(3).lowercase(Locale.US)) {
        "jan" -> 1
        "feb" -> 2
        "mar" -> 3
        "apr" -> 4
        "may" -> 5
        "jun" -> 6
        "jul" -> 7
        "aug" -> 8
        "sep" -> 9
        "oct" -> 10
        "nov" -> 11
        "dec" -> 12
        else -> null
    }

    private val EXACT_HEADERS = setOf(
        "coles",
        "woolworths",
        "woolworths group",
        "woolworths supermarket",
        "tax invoice",
        "receipt",
        "order details",
        "your order",
        "my orders",
        "items",
        "purchased items",
        "items in your order",
    )
}
