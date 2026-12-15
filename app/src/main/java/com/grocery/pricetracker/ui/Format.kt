package com.grocery.pricetracker.ui

import com.grocery.pricetracker.DatePrefs
import com.grocery.pricetracker.R
import com.grocery.pricetracker.str
import com.grocery.pricetracker.domain.Money
import com.grocery.pricetracker.model.UnitType
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

fun unitSuffix(unit: UnitType): String = if (unit == UnitType.KG) "/kg" else str(R.string.suffix_each)

fun unitPriceText(cents: Long, unit: UnitType): String = Money.format(cents) + unitSuffix(unit)

fun plainNumber(value: Double): String =
    BigDecimal.valueOf(value).setScale(3, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

fun qtyText(qty: Double, unit: UnitType): String =
    if (unit == UnitType.KG) "${plainNumber(qty)} kg" else "×${plainNumber(qty)}"

fun dayText(epochDay: Long): String = DatePrefs.format(LocalDate.ofEpochDay(epochDay))

fun dayText(date: LocalDate): String = DatePrefs.format(date)
