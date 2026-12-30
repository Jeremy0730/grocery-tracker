package com.grocery.pricetracker.domain

import org.json.JSONArray
import org.json.JSONObject

/** Reads Woolworths catalogue rows from `/apis/ui/Search/products` and `/apis/ui/product/detail/<id>` JSON. */
object WoolworthsCatalogue {

    fun hitsFromSearchJson(json: String): List<CatalogueHit> {
        if (json.isBlank()) return emptyList()
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
        val found = LinkedHashMap<Int, CatalogueHit>()
        val groups = root.optJSONArray("Products")
        if (groups != null) {
            for (i in 0 until groups.length()) {
                val group = groups.optJSONObject(i) ?: continue
                val nested = group.optJSONArray("Products")
                if (nested != null) {
                    for (j in 0 until nested.length()) {
                        hitOf(nested.optJSONObject(j))?.let { hit ->
                            if (hit.id !in found) found[hit.id] = hit
                        }
                    }
                } else {
                    hitOf(group)?.let { hit ->
                        if (hit.id !in found) found[hit.id] = hit
                    }
                }
            }
        }
        root.optJSONObject("Product")?.let { detail ->
            hitOf(detail)?.let { hit -> if (hit.id !in found) found[hit.id] = hit }
        }
        if (found.isEmpty()) {
            hitOf(root)?.let { hit -> found[hit.id] = hit }
        }
        return found.values.take(24)
    }

    private fun hitOf(node: JSONObject?): CatalogueHit? {
        if (node == null) return null
        val stockcode = (node.opt("Stockcode") as? Number)?.toInt() ?: return null
        if (stockcode <= 0) return null
        val name = sequenceOf(
            node.optString("DisplayName"),
            node.optString("Name"),
            node.optString("FullDescription"),
        ).map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.equals("null", true) } ?: return null

        val brand = node.optString("Brand").trim().takeIf { !it.equals("null", true) }.orEmpty()
        val size = node.optString("PackageSize").trim().takeIf { !it.equals("null", true) }.orEmpty()
        val description = node.optString("Description").trim()
            .takeIf { !it.equals("null", true) }
            .orEmpty()
            .take(160)
        val uri = sequenceOf(
            node.optString("SmallImageFile"),
            node.optString("MediumImageFile"),
            node.optString("LargeImageFile"),
        ).map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.equals("null", true) }.orEmpty()

        val nowCents = ColesCatalogue.moneyToCents(node.opt("Price"))
            ?: ColesCatalogue.moneyToCents(node.opt("InstorePrice"))
        val rawWas = ColesCatalogue.moneyToCents(node.opt("WasPrice"))
            ?: ColesCatalogue.moneyToCents(node.opt("InstoreWasPrice"))
        val wasCents = rawWas?.takeIf { nowCents == null || it > nowCents }
        val cupPrice = ColesCatalogue.moneyToCents(node.opt("CupPrice"))
        val cupMeasure = node.optString("CupMeasure").trim().lowercase()
            .takeIf { it.isNotEmpty() && !it.equals("null", true) }
        val weighted = node.optString("Unit").equals("KG", ignoreCase = true) ||
            node.optBoolean("IsWeighted", false)

        val promoLabel = when {
            node.optBoolean("IsHalfPrice", false) -> "1/2 Price"
            node.optBoolean("IsOnSpecial", false) -> {
                val tag = node.optJSONObject("CentreTag")?.optString("TagContent")?.trim()
                tag?.takeIf { it.isNotEmpty() && !it.equals("null", true) } ?: "SPECIAL"
            }
            else -> null
        }

        return CatalogueHit(
            id = stockcode,
            name = name,
            brand = brand,
            size = size,
            description = description,
            uri = uri,
            weighted = weighted,
            priceCents = nowCents,
            wasPriceCents = wasCents,
            unitPriceCents = cupPrice,
            unitMeasure = cupMeasure,
            promoLabel = promoLabel,
        )
    }
}
