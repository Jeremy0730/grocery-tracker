package com.grocery.pricetracker.domain

import org.json.JSONArray
import org.json.JSONObject

/** Reads Coles catalogue rows out of a search page's `__NEXT_DATA__` JSON. */
object ColesCatalogue {
    private val nextData = Regex(
        """<script id="__NEXT_DATA__" type="application/json">([\s\S]*?)</script>""",
    )

    fun hitsFromHtml(html: String): List<CatalogueHit> {
        val json = nextData.find(html)?.groupValues?.get(1) ?: return emptyList()
        return hitsFromNextData(json)
    }

    fun hitsFromNextData(json: String): List<CatalogueHit> {
        if (json.isBlank()) return emptyList()
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
        val found = LinkedHashMap<Int, CatalogueHit>()
        walk(root, found)
        return found.values.take(24)
    }

    private fun walk(node: Any?, found: LinkedHashMap<Int, CatalogueHit>) {
        when (node) {
            is JSONObject -> {
                hitOf(node)?.let { hit -> if (hit.id !in found) found[hit.id] = hit }
                val keys = node.keys()
                while (keys.hasNext()) walk(node.opt(keys.next()), found)
            }
            is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i), found)
        }
    }

    private fun hitOf(node: JSONObject): CatalogueHit? {
        val id = node.opt("id") as? Number ?: return null
        val name = node.optString("name")
        if (name.isBlank()) return null
        val uris = node.optJSONArray("imageUris") ?: return null
        val uri = uris.optJSONObject(0)?.optString("uri")?.ifBlank { null } ?: return null
        val unit = node.optJSONObject("pricing")?.optJSONObject("unit")
        return CatalogueHit(
            id = id.toInt(),
            name = name,
            brand = node.optString("brand"),
            size = node.optString("size"),
            description = node.optString("description").take(160),
            uri = uri,
            weighted = unit?.optBoolean("isWeighted") == true,
        )
    }
}
