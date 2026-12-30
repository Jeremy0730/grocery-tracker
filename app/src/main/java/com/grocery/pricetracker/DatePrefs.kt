package com.grocery.pricetracker

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Which number comes first: year, day, or month. */
enum class DateOrder(val key: String) {
    YMD("ymd"),
    DMY("dmy"),
    MDY("mdy"),
}

enum class DateSeparator(val key: String, val mark: Char) {
    DASH("dash", '-'),
    SLASH("slash", '/'),
}

/** How dates are shown. Stored in the same preferences file as the theme. */
object DatePrefs {
    private const val FILE = "ui"
    private const val ORDER = "date_order"
    private const val SEP = "date_separator"

    var order by mutableStateOf(DateOrder.YMD)
        private set
    var separator by mutableStateOf(DateSeparator.DASH)
        private set

    fun load(context: Context) {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        order = DateOrder.entries.firstOrNull { it.key == prefs.getString(ORDER, null) } ?: DateOrder.YMD
        separator = DateSeparator.entries.firstOrNull { it.key == prefs.getString(SEP, null) } ?: DateSeparator.DASH
    }

    fun set(context: Context, order: DateOrder, separator: DateSeparator) {
        this.order = order
        this.separator = separator
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString(ORDER, order.key)
            .putString(SEP, separator.key)
            .apply()
    }

    /** Restores a backup's preference. Missing or unknown values leave the current choice alone. */
    fun apply(context: Context, orderKey: String?, separatorKey: String?) {
        val nextOrder = DateOrder.entries.firstOrNull { it.key == orderKey } ?: return
        val nextSeparator = DateSeparator.entries.firstOrNull { it.key == separatorKey } ?: return
        set(context, nextOrder, nextSeparator)
    }

    fun format(date: LocalDate, dropYear: Boolean = false): String =
        date.format(DateTimeFormatter.ofPattern(datePattern(order, separator, dropYear = dropYear)))

    fun formatMonth(date: LocalDate, dropYear: Boolean = false): String =
        date.format(DateTimeFormatter.ofPattern(datePattern(order, separator, monthOnly = true, dropYear = dropYear)))

    /** A fixed day so 12 and 15 stay obvious in the settings list. */
    fun sample(order: DateOrder = this.order, separator: DateSeparator = this.separator): String =
        LocalDate.of(2026, 12, 15).format(DateTimeFormatter.ofPattern(datePattern(order, separator)))
}

fun datePattern(
    order: DateOrder,
    separator: DateSeparator,
    monthOnly: Boolean = false,
    dropYear: Boolean = false,
): String {
    val mark = separator.mark
    return when (order) {
        DateOrder.YMD -> when {
            dropYear && monthOnly -> "MM"
            dropYear -> "MM${mark}dd"
            monthOnly -> "yyyy${mark}MM"
            else -> "yyyy${mark}MM${mark}dd"
        }
        DateOrder.DMY -> when {
            dropYear && monthOnly -> "MM"
            dropYear -> "dd${mark}MM"
            monthOnly -> "MM${mark}yyyy"
            else -> "dd${mark}MM${mark}yyyy"
        }
        DateOrder.MDY -> when {
            dropYear && monthOnly -> "MM"
            dropYear -> "MM${mark}dd"
            monthOnly -> "MM${mark}yyyy"
            else -> "MM${mark}dd${mark}yyyy"
        }
    }
}
