package com.grocery.pricetracker.domain

import java.util.Locale

fun normalizeSpace(text: String): String = text.replace(Regex("\\s+"), " ").trim()

/** Each word must appear somewhere in the name or barcode. Word order does not matter. */
fun matchesProductQuery(name: String, barcodeText: String?, query: String): Boolean {
    val words = query.lowercase(Locale.US).split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty()) return true
    val haystack = (name + " " + (barcodeText ?: "")).lowercase(Locale.US)
    return words.all { word ->
        haystack.contains(word) ||
            (word.length >= 5 && word.endsWith("s") && haystack.contains(word.dropLast(1)))
    }
}

fun normalizeProductName(name: String): String {
    val lowered = name.lowercase(Locale.US)
    val withoutStore = lowered.replace(Regex("\\b(coles|woolworths|woolies|ww)\\b"), " ")
    val letters = withoutStore.replace(Regex("[^a-z0-9\\u4e00-\\u9fff]+"), " ")
    return normalizeSpace(letters)
}
