package com.grocery.pricetracker.domain

import java.util.Locale

private val skipWords = setOf(
    "the", "and", "for", "our", "are", "with", "from", "your", "per", "this", "that",
)

private val packSize = Regex("^\\d+(?:\\.\\d+)?(?:kg|g|ml|l)$", RegexOption.IGNORE_CASE)

/**
 * Short words worth offering from a pack photo.
 * A line with more than three words is treated as a sentence and dropped.
 * Mixed letter-and-digit tokens are dropped unless they are a real size such as 1kg.
 */
fun productKeywords(lines: List<String>): List<String> {
    val seen = LinkedHashSet<String>()
    for (line in lines) {
        val words = line.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        if (words.size > 3) continue
        for (word in words) {
            val token = word.lowercase(Locale.US)
            if (token in skipWords) continue
            if (packSize.matches(token)) {
                seen += token
                continue
            }
            if (token.endsWith("kg") || token.endsWith("ml")) continue
            if (token.any { it.isDigit() } || token.length !in 3..18) continue
            seen += token
        }
    }
    return seen.toList()
}
