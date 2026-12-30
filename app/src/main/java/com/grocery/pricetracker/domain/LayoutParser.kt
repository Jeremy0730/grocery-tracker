package com.grocery.pricetracker.domain

import kotlin.math.abs

data class OcrBox(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val centerY: Int get() = (top + bottom) / 2
    val height: Int get() = (bottom - top).coerceAtLeast(1)
}

data class OcrPage(
    val width: Int,
    val height: Int,
    val boxes: List<OcrBox>,
)

/**
 * Parses app screenshots (Coles / Woolworths order lists) where every item has its
 * paid price in a right-hand column and the name / weight lines on the left.
 * Each left-hand line is attached to the price whose vertical centre is nearest.
 */
object LayoutParser {
    private val priceOnly = Regex("^-?\\$\\s?\\d{1,4}[.,]\\d{2}$")

    fun isPriceText(text: String): Boolean = priceOnly.matches(text.trim().replace(" ", ""))

    fun parse(page: OcrPage): List<ParsedItem>? {
        val width = maxOf(page.width, page.boxes.maxOfOrNull { it.right } ?: 0)
        if (width <= 0) return null
        val anchors = page.boxes.filter { isPriceText(it.text) && it.left > width * 0.55 }
        if (anchors.size < 2) return null
        val heights = page.boxes.map { it.height }.sorted()
        val medianHeight = heights[heights.size / 2]
        val maxDistance = medianHeight * 1.9
        val anchorLeft = anchors.minOf { it.left }
        val groups = anchors.associateWith { mutableListOf<OcrBox>() }
        for (box in page.boxes) {
            if (box in anchors) continue
            if (box.text.none { it.isLetterOrDigit() }) continue
            if (box.left >= anchorLeft - medianHeight) continue
            val nearest = anchors.minBy { abs(it.centerY - box.centerY) }
            if (abs(nearest.centerY - box.centerY) <= maxDistance) {
                groups.getValue(nearest) += box
            }
        }
        // Text printed on product thumbnails sits left of the name column: drop it.
        val grouped = groups.values.flatten()
        if (grouped.size >= 4) {
            val lefts = grouped.map { it.left }.sorted()
            val nameLeft = lefts[lefts.size / 2]
            groups.values.forEach { list -> list.removeAll { it.left < nameLeft - medianHeight } }
        }
        val items = mutableListOf<ParsedItem>()
        for (anchor in anchors.sortedBy { it.centerY }) {
            val lines = groups.getValue(anchor).sortedWith(compareBy({ it.top }, { it.left }))
            val texts = lines.map { normalizeSpace(it.text) }.filter { it.isNotEmpty() }
            val nameLines = texts.filter { !ReceiptParser.isMetaLine(it) }
            val metaLines = texts.filter { ReceiptParser.isMetaLine(it) }
            if (nameLines.isEmpty()) continue
            val name = nameLines.joinToString(" ")
            val price = anchor.text.replace(" ", "").replace(',', '.')
            ReceiptParser.buildItem(name, metaLines + price)?.let { items += it }
        }
        return items
    }
}
