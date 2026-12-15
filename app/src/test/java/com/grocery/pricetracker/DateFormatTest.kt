package com.grocery.pricetracker

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.format.DateTimeFormatter

class DateFormatTest {
    private val day = LocalDate.of(2026, 12, 15)

    @Test
    fun ordersAndSeparators() {
        assertEquals("2026-12-15", show(DateOrder.YMD, DateSeparator.DASH))
        assertEquals("2026/12/15", show(DateOrder.YMD, DateSeparator.SLASH))
        assertEquals("15-12-2026", show(DateOrder.DMY, DateSeparator.DASH))
        assertEquals("15/12/2026", show(DateOrder.DMY, DateSeparator.SLASH))
        assertEquals("12-15-2026", show(DateOrder.MDY, DateSeparator.DASH))
        assertEquals("12/15/2026", show(DateOrder.MDY, DateSeparator.SLASH))
    }

    @Test
    fun droppingTheYearKeepsTheRest() {
        assertEquals("12-15", short(DateOrder.YMD, DateSeparator.DASH))
        assertEquals("12/15", short(DateOrder.YMD, DateSeparator.SLASH))
        assertEquals("15-12", short(DateOrder.DMY, DateSeparator.DASH))
        assertEquals("15/12", short(DateOrder.DMY, DateSeparator.SLASH))
        assertEquals("12-15", short(DateOrder.MDY, DateSeparator.DASH))
        assertEquals("12/15", short(DateOrder.MDY, DateSeparator.SLASH))
        assertEquals("12", month(DateOrder.YMD, DateSeparator.DASH, dropYear = true))
        assertEquals("12", month(DateOrder.DMY, DateSeparator.SLASH, dropYear = true))
    }

    @Test
    fun monthsKeepTheSameOrder() {
        assertEquals("2026-12", month(DateOrder.YMD, DateSeparator.DASH))
        assertEquals("2026/12", month(DateOrder.YMD, DateSeparator.SLASH))
        assertEquals("12/2026", month(DateOrder.DMY, DateSeparator.SLASH))
        assertEquals("12-2026", month(DateOrder.MDY, DateSeparator.DASH))
    }

    private fun show(order: DateOrder, separator: DateSeparator) =
        day.format(DateTimeFormatter.ofPattern(datePattern(order, separator)))

    private fun short(order: DateOrder, separator: DateSeparator) =
        day.format(DateTimeFormatter.ofPattern(datePattern(order, separator, dropYear = true)))

    private fun month(order: DateOrder, separator: DateSeparator, dropYear: Boolean = false) =
        day.format(DateTimeFormatter.ofPattern(datePattern(order, separator, monthOnly = true, dropYear = dropYear)))
}
