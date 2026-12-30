package com.grocery.pricetracker.domain

import java.math.BigDecimal
import java.math.RoundingMode

object Money {
    fun parse(text: String): Long? {
        val cleaned = text.trim().filter { it.isDigit() || it == '.' }
        if (cleaned.isEmpty() || cleaned.count { it == '.' } > 1) return null
        return try {
            val cents = BigDecimal(cleaned).movePointRight(2).setScale(0, RoundingMode.HALF_UP)
            val value = cents.longValueExact()
            if (value < 0) null else value
        } catch (_: RuntimeException) {
            null
        }
    }

    fun format(cents: Long): String {
        val negative = cents < 0
        val abs = kotlin.math.abs(cents)
        val body = (abs / 100).toString() + "." + (abs % 100).toString().padStart(2, '0')
        return (if (negative) "-" else "") + '$' + body
    }

    fun formatPlain(cents: Long): String {
        val abs = kotlin.math.abs(cents)
        return (abs / 100).toString() + "." + (abs % 100).toString().padStart(2, '0')
    }

    fun multiply(unitCents: Long, quantityText: String): Long {
        val qty = BigDecimal(quantityText.trim())
        return BigDecimal.valueOf(unitCents)
            .multiply(qty)
            .setScale(0, RoundingMode.HALF_UP)
            .longValueExact()
    }

    fun divide(totalCents: Long, quantityText: String): Long {
        val qty = BigDecimal(quantityText.trim())
        if (qty.compareTo(BigDecimal.ZERO) == 0) return totalCents
        return BigDecimal.valueOf(totalCents)
            .divide(qty, 0, RoundingMode.HALF_UP)
            .longValueExact()
    }
}
