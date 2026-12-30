package com.grocery.pricetracker.domain

/** A Coles catalogue row: enough for photo matching and weekly price snapshots. */
data class CatalogueHit(
    val id: Int,
    val name: String,
    val brand: String,
    val size: String,
    val description: String,
    val uri: String,
    val weighted: Boolean,
    /** Current shelf price in cents, when Coles published one. */
    val priceCents: Long? = null,
    /** Struck-through "was" price in cents. */
    val wasPriceCents: Long? = null,
    /** Coles' own unit price in cents (per [unitMeasure]). */
    val unitPriceCents: Long? = null,
    /** Measure for [unitPriceCents], e.g. "100g", "1L", "1kg". */
    val unitMeasure: String? = null,
    /** Promo text such as "1/2 Price" or promotionType. */
    val promoLabel: String? = null,
)

/**
 * Picks the Coles catalogue row that actually matches a product name.
 * Size and flavour conflicts are rejected so a close-but-wrong product is left without a photo.
 */
object ColesMatch {
    private val stop = setOf(
        "the", "a", "an", "of", "with", "and", "or", "for", "per", "kg", "each",
        "pack", "packs", "loose", "prepacked", "pk", "ea", "no", "added", "approx",
        "coles", "woolworths", "woolies", "australian", "fresh", "medium", "large", "small",
    )
    private val flavours = setOf(
        "passionfruit", "strawberry", "mango", "vanilla", "chocolate", "choc",
        "blueberry", "raspberry", "lemon", "honey", "caramel", "fig", "mint",
        "coconut", "garlic", "chilli", "chili", "kimchi", "salted", "caramelised",
        "caramelized", "pistachio", "pistachios", "cookies", "cream", "brownie",
        "affogato", "sriracha", "tropical", "eucalyptus", "bacon", "pumpkin",
        "spinach", "pineapple", "passion",
    )
    private val measureRe = Regex("""(\d+(?:\.\d+)?)\s*(ml|l|kg|g|m)\b""")
    private val packRe = Regex("""(\d+)\s*(?:pack|pk)\b""")
    private val nonWord = Regex("""[^a-z0-9.+]+""")
    private val spaces = Regex("""\s+""")
    private val litreJoin = Regex("""(\d)\s*l\b""")
    private val nextImage = Regex("""[?&]url=([^&]+)""")

    private const val CDN = "https://cdn.productimages.coles.com.au/productimages/"

    fun meaningfulTokens(text: String): Set<String> = tokens(text)

    /**
     * Produces cleaned Coles search queries from a receipt product name: strips trailing
     * receipt noise like "1 Each", "Loose", "Per kg" while keeping pack sizes (e.g. 150g, 600g),
     * and adds a fallback without a leading "Coles " prefix for fresh produce.
     */
    fun searchQueries(productName: String): List<String> {
        val cleaned = productName
            .replace(Regex("""(?i)\b\d+\s*(?:each|ea)\b"""), " ")
            .replace(Regex("""(?i)\b(?:loose|prepacked|per\s*kg|approx\.?)\b"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .ifBlank { productName.trim() }
        val out = LinkedHashSet<String>()
        out += cleaned
        val noColes = cleaned.replace(Regex("""(?i)^(?:coles|woolworths|woolies)\s+"""), "").trim()
        if (noColes.length >= 3 && noColes != cleaned) {
            out += noColes
        }
        return out.toList()
    }

    /** Highest-scoring hit at or above the acceptance line, or null when nothing is close enough. */
    fun best(query: String, items: List<CatalogueHit>): CatalogueHit? {
        return items.take(24).mapIndexedNotNull { index, item ->
            val value = score(query, item, index)
            if (value >= 0.55) value to item else null
        }.maxByOrNull { it.first }?.second
    }

    /** True when [item] is a credible match for [query] (used to re-verify pinned catalogue IDs). */
    fun isAcceptable(query: String, item: CatalogueHit): Boolean = score(query, item, 0) >= 0.55

    fun imageUrl(uri: String): String {
        val raw = uri.trim()
        val nested = nextImage.find(raw)?.groupValues?.get(1)
        val resolved = if (nested != null) java.net.URLDecoder.decode(nested, Charsets.UTF_8.name()) else raw
        return when {
            resolved.startsWith("http") -> resolved
            resolved.startsWith("//") -> "https:$resolved"
            else -> CDN + resolved.trimStart('/')
        }
    }

    private fun squash(text: String): String {
        var t = text.lowercase().replace("'", "").replace("’", "").replace("&", " and ")
        t = t.replace("litres", "l").replace("litre", "l").replace("liter", "l")
        t = litreJoin.replace(t) { it.groupValues[1] + "l" }
        t = nonWord.replace(t, " ")
        return spaces.replace(t, " ").trim()
    }

    private fun tokens(text: String): Set<String> {
        val out = mutableSetOf<String>()
        for (raw in squash(text).split(' ')) {
            val word = raw.trim('.')
            if (word in stop || word.length <= 1 || word.all { it.isDigit() }) continue
            val stem = if (word.endsWith('s') && word.length > 4 && !word.endsWith("ss")) word.dropLast(1) else word
            out += stem
        }
        return out
    }

    private fun measures(text: String): List<Pair<String, Double>> {
        return measureRe.findAll(squash(text)).map { match ->
            var value = match.groupValues[1].toDouble()
            var unit = match.groupValues[2]
            if (unit == "l") {
                value *= 1000
                unit = "ml"
            } else if (unit == "kg") {
                value *= 1000
                unit = "g"
            }
            unit to value
        }.toList()
    }

    private fun packCount(text: String): Int? =
        packRe.find(squash(text))?.groupValues?.get(1)?.toInt()

    private fun flavoursOf(text: String): Set<String> {
        val words = squash(text).split(' ').toSet()
        val found = flavours.mapNotNull { flavour ->
            if (flavour !in words) null else if (flavour == "chilli") "chili" else flavour
        }.toMutableSet()
        if ("choc" in found) found += "chocolate"
        found.remove("choc")
        return found
    }

    private fun close(a: Double, b: Double): Boolean = kotlin.math.abs(a - b) <= maxOf(1.0, 0.08 * maxOf(a, b))

    private fun sizeConflict(query: String, productText: String): Boolean {
        if ("per kg" in squash(query)) return false
        val qPacks = packCount(query)
        val pPacks = packCount(productText)
        if (qPacks != null && pPacks != null && qPacks != pPacks) return true
        val qMeasures = measures(query)
        val pMeasures = measures(productText)
        if (qMeasures.isEmpty() || pMeasures.isEmpty()) return false
        for ((unit, value) in qMeasures) {
            val same = pMeasures.filter { it.first == unit }.map { it.second }
            if (same.isNotEmpty() && same.none { close(value, it) }) return true
        }
        return false
    }

    private fun score(query: String, product: CatalogueHit, rank: Int): Double {
        val blob = listOf(product.brand, product.name, product.size, product.description).joinToString(" ")
        val qSquashed = squash(query)
        val queryWantsKg = "per kg" in qSquashed
        val qMeasures = if (queryWantsKg) emptyList() else measures(query)
        // A fixed-pack product with an explicit size (e.g. 350g) must not match a loose weighted item.
        if (!queryWantsKg && qMeasures.isNotEmpty() && product.weighted) return 0.0
        if (sizeConflict(query, blob)) return 0.0
        val qFlav = flavoursOf(query)
        val pFlav = flavoursOf(blob)
        if (qFlav.isNotEmpty() && pFlav.isNotEmpty() && qFlav.none { it in pFlav }) return 0.0
        val qTokens = tokens(query)
        val pTokens = tokens(blob)
        if (qTokens.isEmpty()) return 0.0
        val shared = qTokens.intersect(pTokens)
        if (shared.size < minOf(2, qTokens.size)) return 0.0
        var overlap = shared.size.toDouble() / qTokens.size
        if (qFlav.isNotEmpty() && qFlav.none { it in pFlav }) overlap -= 0.35

        // Precision penalty: reject unrelated compound products (e.g. "Asian Style Stir Fry with Bean Shoots")
        // when the query is a simple product ("Bean Shoots").
        val titleTokens = tokens(product.name)
        val extraTitle = (titleTokens - qTokens).size
        if (extraTitle >= 2) {
            overlap -= minOf(0.75, (extraTitle - 1) * 0.13)
        }

        val pMeasures = measures(blob)
        if (qMeasures.any { (unit, value) -> pMeasures.any { it.first == unit && close(value, it.second) } }) {
            overlap += 0.12
        } else if (qMeasures.isNotEmpty() && pMeasures.isEmpty()) {
            overlap -= 0.10
        }

        val squashed = squash(blob)
        if (queryWantsKg) {
            if (product.weighted || "per kg" in squashed || "approx" in squashed) {
                overlap += 0.15
            } else {
                val isMultiKgBag = pMeasures.any { it.first == "g" && it.second >= 1000.0 } ||
                    "bag" in squashed || "prepacked" in squashed || "net" in squashed
                if (isMultiKgBag) overlap -= 0.35
            }
        }
        overlap += maxOf(0.0, 0.04 - rank * 0.004)
        return overlap
    }
}

