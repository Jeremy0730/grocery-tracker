package com.grocery.pricetracker.domain

import java.util.Locale

fun normalizeSpace(text: String): String = text.replace(Regex("\\s+"), " ").trim()

fun normalizeProductName(name: String): String {
    val lowered = name.lowercase(Locale.US)
    val withoutStore = lowered.replace(Regex("\\b(coles|woolworths|woolies|ww)\\b"), " ")
    val letters = withoutStore.replace(Regex("[^a-z0-9\\u4e00-\\u9fff]+"), " ")
    return normalizeSpace(letters)
}
