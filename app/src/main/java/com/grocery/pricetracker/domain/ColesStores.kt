package com.grocery.pricetracker.domain

/**
 * Known Coles store directory and helpers for mapping receipt store names
 * (e.g. "Coles Casuarina", "Darwin City") to 4-digit Coles store IDs.
 */
object ColesStores {

    data class ColesStore(
        val id: String,
        val name: String,
        val aliases: List<String> = emptyList(),
    )

    val KNOWN: List<ColesStore> = listOf(
        ColesStore("0404", "Coles Casuarina", listOf("casuarina", "casuarina square")),
        ColesStore("0460", "Coles Darwin", listOf("darwin", "darwin city", "mitchell")),
        ColesStore("0450", "Coles Palmerston", listOf("palmerston", "oasis", "gateway")),
        ColesStore("0486", "Coles Coolalinga", listOf("coolalinga")),
        ColesStore("0472", "Coles Marrara", listOf("marrara", "northlakes")),
        ColesStore("0418", "Coles Alice Springs", listOf("alice springs")),
    )

    private val byId: Map<String, ColesStore> = KNOWN.associateBy { it.id }

    fun normalizeId(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val m = Regex("""^0*(\d{1,5})""").find(raw.trim()) ?: return null
        val num = m.groupValues[1].toIntOrNull() ?: return null
        if (num <= 0) return null
        return num.toString().padStart(4, '0')
    }

    /** Resolves a receipt branch name (e.g. "Coles Darwin", "Casuarina") or ID to a known store. */
    fun resolve(raw: String?): ColesStore? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        normalizeId(text)?.let { id ->
            return byId[id] ?: ColesStore(id, "Coles #$id")
        }
        val lower = text.lowercase().replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("""\s+"""), " ").trim()
        for (store in KNOWN) {
            if (store.name.lowercase() == lower) return store
            if (store.aliases.any { alias -> lower == alias || lower.contains(alias) }) return store
        }
        return null
    }

    /**
     * Picks the user's most frequently visited Coles stores from receipt storeName values,
     * sorted by visit count descending.
     */
    fun detectFrequentStores(receiptStoreNames: List<String>, maxStores: Int = 4): List<ColesStore> {
        val counts = LinkedHashMap<String, Int>()
        val stores = LinkedHashMap<String, ColesStore>()
        for (raw in receiptStoreNames) {
            val s = resolve(raw) ?: continue
            counts[s.id] = (counts[s.id] ?: 0) + 1
            stores[s.id] = s
        }
        return counts.entries
            .sortedByDescending { it.value }
            .take(maxStores)
            .mapNotNull { stores[it.key] }
    }

    /** Parses comma/space/newline-separated store IDs or names into unique normalized 4-digit IDs. */
    fun parseStoreList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        val seen = LinkedHashSet<String>()
        for (token in raw.split(',', ';', '\n', '，', '、')) {
            val trimmed = token.trim()
            if (trimmed.isEmpty()) continue
            resolve(trimmed)?.let { seen.add(it.id) }
        }
        return seen.toList()
    }

    fun displayName(storeCode: String?): String {
        if (storeCode.isNullOrBlank()) return "Coles"
        if (storeCode == "default") return "Coles 默认价"
        if (storeCode == "local") return "Coles 本地门店"
        if (storeCode == "receipt") return "小票价格"
        val norm = normalizeId(storeCode)
        if (norm != null) return byId[norm]?.name ?: "Coles #$norm"
        return storeCode
    }
}
