package com.grocery.pricetracker.domain

import kotlin.math.abs

data class OcrLine(
    val text: String,
    val top: Int,
    val left: Int,
    val height: Int,
)

fun mergeOcrRows(lines: List<OcrLine>): List<String> {
    val usable = lines.filter { it.text.isNotBlank() }
    if (usable.isEmpty()) return emptyList()
    val heights = usable.map { it.height.coerceAtLeast(1) }.sorted()
    val median = heights[heights.size / 2]
    val threshold = maxOf(12, (median * 0.6f).toInt())
    val sorted = usable.sortedWith(compareBy({ it.top }, { it.left }))
    val rows = mutableListOf<MutableList<OcrLine>>()
    for (line in sorted) {
        val current = rows.lastOrNull()
        val anchor = current?.minOf { it.top }
        if (current != null && anchor != null && abs(line.top - anchor) <= threshold) {
            current += line
        } else {
            rows += mutableListOf(line)
        }
    }
    return rows.map { row ->
        normalizeSpace(row.sortedBy { it.left }.joinToString(" ") { normalizeSpace(it.text) })
    }.filter { it.isNotEmpty() }
}
