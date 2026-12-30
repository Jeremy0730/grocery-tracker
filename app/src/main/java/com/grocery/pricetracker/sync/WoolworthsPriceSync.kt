package com.grocery.pricetracker.sync

import android.util.Log
import com.grocery.pricetracker.R
import com.grocery.pricetracker.data.Repository
import com.grocery.pricetracker.data.WatchItem
import com.grocery.pricetracker.domain.CatalogueHit
import com.grocery.pricetracker.domain.ColesMatch
import com.grocery.pricetracker.domain.RadarRetryPolicy
import com.grocery.pricetracker.domain.UnitBasis
import com.grocery.pricetracker.domain.WoolworthsCatalogue
import com.grocery.pricetracker.model.Store
import com.grocery.pricetracker.model.UnitType
import com.grocery.pricetracker.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.io.IOException

/**
 * Captures weekly Woolworths catalogue prices for watched items using the public
 * `www.woolworths.com.au` WebView session (no login required), slowly and politely.
 */
class WoolworthsPriceSync(private val webSession: WebSession?) {
    private var warmedUp = false
    private val session: WebSession get() = webSession ?: error("no web session")

    suspend fun capture(
        repo: Repository,
        watches: List<WatchItem>,
        alreadyCapturedIds: Set<Long> = emptySet(),
        forceRefreshAll: Boolean = false,
        progressOffset: Int = 0,
        totalWatches: Int = watches.size,
        progress: (index: Int, total: Int, note: String) -> Unit,
        isDeal: suspend (WatchItem) -> String?,
    ): ColesPriceSync.Result {
        val woolies = watches.filter { it.store == Store.WOOLWORTHS && it.enabled }
        val toFetch = RadarRetryPolicy.pendingItems(woolies, alreadyCapturedIds, { it.id }, forceRefreshAll)
        val alreadySynced = woolies.size - toFetch.size
        var captured = 0
        var shelfFallback = 0
        var skipped = 0
        var retryableFailures = 0
        var blocked = false
        var errorMessage: String? = null
        val deals = ArrayList<ColesPriceSync.DealHit>()
        var searched = 0
        var processed = 0

        for ((index, watch) in toFetch.withIndex()) {
            val shownIndex = (progressOffset + alreadySynced + index + 1).coerceAtMost(totalWatches.coerceAtLeast(1))
            progress(shownIndex, totalWatches.coerceAtLeast(1), "")
            val product = repo.getProduct(watch.productId)
            if (product == null) {
                skipped++
                processed++
                continue
            }
            if (searched > 0) {
                politePause(4_500, 3_000)
                if (searched % 5 == 0) politePause(14_000, 8_000)
            }
            searched++

            var hits: List<CatalogueHit> = emptyList()
            var hit: CatalogueHit? = null
            var itemError: String? = null
            try {
                val queries = ColesMatch.searchQueries(product.name)
                for ((qi, q) in queries.withIndex()) {
                    if (qi > 0) politePause(2_000, 1_500)
                    hits = searchWithRetry(q, if (qi == 0) watch.catalogueId else null)
                    hit = pickHit(product.name, watch, hits)
                    Log.i(TAG, "search q='$q' hits=${hits.size} matched=${hit?.id}:${hit?.name} price=${hit?.priceCents}")
                    if (hit?.priceCents != null) break
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: BlockedException) {
                Log.w(TAG, "Woolworths bot-check hit at ${index + 1}/${toFetch.size}; stopping politely")
                blocked = true
                errorMessage = "blocked"
                break
            } catch (e: IOException) {
                Log.w(TAG, "Woolworths transient error for ${product.name}: ${e.message}")
                itemError = e.message ?: "network error"
            } catch (e: Exception) {
                Log.w(TAG, "Woolworths unexpected failure: ${e.message}")
                errorMessage = e.message ?: "network error"
                break
            }

            if (itemError != null) {
                errorMessage = itemError
                if (itemError.contains("503")) {
                    // Site-wide 503 (down/maintenance): stop early instead of hitting every item.
                    retryableFailures += (toFetch.size - index)
                    for (rest in toFetch.subList(index, toFetch.size)) {
                        if (repo.snapshotFromShelf(rest)) {
                            shelfFallback++
                            isDeal(rest)?.let { deals += ColesPriceSync.DealHit(rest.id, rest.productId, repo.getProduct(rest.productId)?.name.orEmpty(), it) }
                        } else {
                            skipped++
                        }
                    }
                    break
                }
                retryableFailures++
                if (repo.snapshotFromShelf(watch)) {
                    shelfFallback++
                    isDeal(watch)?.let { reason ->
                        deals += ColesPriceSync.DealHit(watch.id, watch.productId, product.name, reason)
                    }
                    progress(shownIndex, totalWatches.coerceAtLeast(1), str(R.string.radar_shelf_fallback))
                } else {
                    progress(shownIndex, totalWatches.coerceAtLeast(1), itemError)
                }
                processed++
                continue
            }

            if (hit?.priceCents == null) {
                if (repo.snapshotFromShelf(watch)) {
                    shelfFallback++
                    isDeal(watch)?.let { reason ->
                        deals += ColesPriceSync.DealHit(watch.id, watch.productId, product.name, reason)
                    }
                    progress(shownIndex, totalWatches.coerceAtLeast(1), str(R.string.radar_shelf_fallback))
                } else {
                    skipped++
                    val why = if (hits.isEmpty()) str(R.string.radar_skip_none) else str(R.string.radar_skip_price)
                    progress(shownIndex, totalWatches.coerceAtLeast(1), why)
                }
                processed++
                continue
            }

            if (watch.catalogueId.isNullOrBlank()) {
                repo.setWatchCatalogue(watch.id, hit.id.toString(), null)
            }
            val (trackedCents, trackedBasis) = if (product.unitType == UnitType.KG) {
                val perKg = hit.unitPriceCents?.takeIf {
                    hit.unitMeasure?.lowercase()?.replace(" ", "") in setOf("1kg", "kg")
                } ?: hit.priceCents
                perKg to UnitBasis.PER_KG
            } else {
                hit.priceCents to UnitBasis.EACH
            }
            repo.recordSnapshot(
                watchId = watch.id,
                productId = watch.productId,
                store = Store.WOOLWORTHS,
                priceCents = hit.priceCents,
                wasPriceCents = hit.wasPriceCents,
                unitPriceCents = trackedCents,
                unitBasis = trackedBasis.name,
                promoLabel = hit.promoLabel,
                source = Repository.SOURCE_WOOLWORTHS,
            )
            captured++
            processed++
            isDeal(watch)?.let { reason ->
                deals += ColesPriceSync.DealHit(watch.id, watch.productId, product.name, reason)
            }
        }

        val pendingCount = ((toFetch.size - processed) + retryableFailures).coerceAtLeast(0)
        return ColesPriceSync.Result(
            captured = captured,
            shelfFallback = shelfFallback,
            alreadySynced = alreadySynced,
            pendingCount = pendingCount,
            skipped = skipped,
            blocked = blocked,
            errorMessage = errorMessage,
            deals = deals,
        )
    }

    private fun pickHit(productName: String, watch: WatchItem, hits: List<CatalogueHit>): CatalogueHit? {
        val pinned = watch.catalogueId?.toIntOrNull()
        if (pinned != null) {
            hits.firstOrNull { it.id == pinned }?.let { return it }
        }
        return ColesMatch.best(productName, hits)
    }

    private suspend fun searchWithRetry(query: String, catalogueId: String?): List<CatalogueHit> {
        return try {
            search(query, catalogueId)
        } catch (e: IOException) {
            politePause(3_000, 1_500)
            search(query, catalogueId)
        }
    }

    private suspend fun search(query: String, catalogueId: String?): List<CatalogueHit> {
        if (!catalogueId.isNullOrBlank()) {
            val byId = fetchJson("'/apis/ui/product/detail/' + encodeURIComponent(${JSONObject.quote(catalogueId)})")
            if (byId.isNotEmpty()) return byId
        }
        val quoted = JSONObject.quote(query)
        // Wait briefly on first call so Akamai sensor JS can finish upgrading _abck.
        if (!warmedUp) {
            delay(3_500)
            warmedUp = true
        }
        return try {
            fetchJson("'/apis/ui/Search/products?searchTerm=' + encodeURIComponent($quoted) + '&pageSize=12'")
        } catch (e: BlockedException) {
            fetchSearchPost(query)
        }
    }

    private suspend fun fetchJson(pathExpr: String): List<CatalogueHit> {
        val raw = call(
            """
            if (!/(^|\.)woolworths\.com\.au${'$'}/.test(location.hostname)) throw new Error('WRONG_SITE');
            const r = await fetch($pathExpr, {
              credentials: 'same-origin',
              headers: {'Accept': 'application/json, text/plain, */*'}
            });
            const text = await r.text();
            return JSON.stringify({
              status: r.status,
              isJson: text.trim().startsWith('{'),
              blocked: r.status === 403 || r.status === 429,
              body: text
            });
            """.trimIndent(),
        )
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: throw IOException("Woolworths invalid response")
        val status = obj.optInt("status")
        if (obj.optBoolean("blocked")) {
            Log.w(TAG, "Woolworths GET blocked HTTP $status snippet=${obj.optString("body").take(120).replace('\n', ' ')}")
            throw BlockedException()
        }
        if (status >= 500) throw IOException("Woolworths HTTP $status")
        if (!obj.optBoolean("isJson")) throw IOException("Woolworths non-JSON HTTP $status")
        return WoolworthsCatalogue.hitsFromSearchJson(obj.optString("body"))
    }

    private suspend fun fetchSearchPost(query: String): List<CatalogueHit> {
        val bodyJson = JSONObject()
            .put("SearchTerm", query)
            .put("PageSize", 12)
            .put("PageNumber", 1)
            .put("SortType", "TraderRelevance")
            .put("IsSpecial", false)
            .toString()
        val raw = call(
            """
            const r = await fetch('/apis/ui/Search/products', {
              method: 'POST',
              credentials: 'same-origin',
              headers: {
                'Accept': 'application/json, text/plain, */*',
                'Content-Type': 'application/json'
              },
              body: ${JSONObject.quote(bodyJson)}
            });
            const text = await r.text();
            return JSON.stringify({
              status: r.status,
              isJson: text.trim().startsWith('{'),
              blocked: r.status === 403 || r.status === 429,
              body: text
            });
            """.trimIndent(),
        )
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: throw IOException("Woolworths POST invalid response")
        val status = obj.optInt("status")
        if (obj.optBoolean("blocked")) {
            Log.w(TAG, "Woolworths POST blocked HTTP $status snippet=${obj.optString("body").take(120).replace('\n', ' ')}")
            throw BlockedException()
        }
        if (status >= 500) throw IOException("Woolworths HTTP $status")
        if (!obj.optBoolean("isJson")) throw IOException("Woolworths non-JSON HTTP $status")
        return WoolworthsCatalogue.hitsFromSearchJson(obj.optString("body"))
    }

    private suspend fun call(body: String): String {
        try {
            return session.eval(body, 45_000)
        } catch (e: IllegalStateException) {
            when (e.message) {
                "WRONG_SITE" -> throw IllegalStateException(str(R.string.sync_stay_on_site, "Woolworths"))
                "BLOCKED" -> throw BlockedException()
            }
            throw e
        }
    }

    private companion object {
        const val TAG = "WoolworthsPrice"
    }
}
