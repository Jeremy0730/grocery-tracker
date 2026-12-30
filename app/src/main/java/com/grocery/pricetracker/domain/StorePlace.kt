package com.grocery.pricetracker.domain

import com.grocery.pricetracker.model.Store

/** A receipt's branch, shown as its own store: "Darwin" at Coles is "Coles Darwin". */
object StorePlace {
    fun label(chain: Store, raw: String?): String {
        val cleaned = raw?.trim()?.replace(Regex("\\s+"), " ")?.takeIf { it.isNotEmpty() } ?: return chain.label
        val chainName = chain.label
        if (!cleaned.startsWith(chainName, ignoreCase = true)) return "$chainName $cleaned"
        val rest = cleaned.substring(chainName.length).trim()
        return if (rest.isEmpty()) chainName else "$chainName $rest"
    }
}
