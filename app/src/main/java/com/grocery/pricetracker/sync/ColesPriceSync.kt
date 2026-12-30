package com.grocery.pricetracker.sync

import android.util.Log
import com.grocery.pricetracker.R
import com.grocery.pricetracker.data.Repository
import com.grocery.pricetracker.data.WatchItem
import com.grocery.pricetracker.domain.CatalogueHit
import com.grocery.pricetracker.domain.ColesCatalogue
import com.grocery.pricetracker.domain.ColesMatch
import com.grocery.pricetracker.domain.RadarRetryPolicy
import com.grocery.pricetracker.domain.UnitBasis
import com.grocery.pricetracker.model.UnitType
import com.grocery.pricetracker.model.Store
import com.grocery.pricetracker.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject

/**
 * Captures weekly Coles catalogue prices for watched items without requiring a Coles login,
 * slowly and politely. Supports per-item resumable runs: items already captured this week are
 * skipped on retries, and on bot-check or transient network failures the run stops politely
 * instead of hammering Coles.
 */
class ColesPriceSync(private val webSession: WebSession?) {
    private val session: WebSession get() = webSession ?: error("no web session")

    data class Result(
        val captured: Int,
        val shelfFallback: Int,
        val alreadySynced: Int,
        val pendingCount: Int,
        val skipped: Int,
        val blocked: Boolean,
        val errorMessage: String?,
        val deals: List<DealHit>,
    )

    data class DealHit(
        val watchId: Long,
        val productId: Long,
        val productName: String,
        val reason: String,
    )

    suspend fun capture(
        repo: Repository,
        watches: List<WatchItem>,
        alreadyCapturedIds: Set<Long> = emptySet(),
        forceRefreshAll: Boolean = false,
        progress: (index: Int, total: Int, note: String) -> Unit,
        isDeal: suspend (WatchItem) -> String?,
    ): Result {
        val coles = watches.filter { it.store == Store.COLES && it.enabled }
        val toFetch = RadarRetryPolicy.pendingItems(coles, alreadyCapturedIds, { it.id }, forceRefreshAll)
        val alreadySynced = coles.size - toFetch.size
        var captured = 0
        var shelfFallback = 0
        var skipped = 0
        var blocked = false
        var errorMessage: String? = null
        val deals = ArrayList<DealHit>()
        var searched = 0
        var processed = 0

        for ((index, watch) in toFetch.withIndex()) {
            progress(alreadySynced + index + 1, coles.size, "")
            val product = repo.getProduct(watch.productId)
            if (product == null) {
                skipped++
                processed++
                continue
            }
            if (searched > 0) {
                politePause(12_000, 8_000)
                if (searched % 4 == 0) politePause(25_000, 15_000)
            }
            searched++

            var found = SearchResult(emptyList(), "")
            var hit: CatalogueHit? = null
            try {
                val queries = ColesMatch.searchQueries(product.name)
                for ((qi, q) in queries.withIndex()) {
                    if (qi > 0) politePause(3_000, 2_000)
                    found = search(q, if (qi == 0) watch.catalogueId else null)
                    hit = pickHit(product.name, watch, found.hits)
                    Log.i(TAG, "search q='$q' hits=${found.hits.size} matched=${hit?.id}:${hit?.name} (${hit?.size}) price=${hit?.priceCents}")
                    if (hit?.priceCents != null) break
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: BlockedException) {
                Log.w(TAG, "Coles bot-check hit at ${index + 1}/${toFetch.size}; stopping politely")
                blocked = true
                errorMessage = "blocked"
                break
            } catch (e: Exception) {
                Log.w(TAG, "Transient fetch failure at ${index + 1}/${toFetch.size}: ${e.message}")
                errorMessage = e.message ?: "network error"
                break
            }
            if (hit?.priceCents == null) {
                val usedShelf = repo.snapshotFromShelf(watch)
                if (usedShelf) {
                    shelfFallback++
                    isDeal(watch)?.let { reason ->
                        deals += DealHit(watch.id, watch.productId, product.name, reason)
                    }
                    progress(alreadySynced + index + 1, coles.size, str(R.string.radar_shelf_fallback))
                } else {
                    skipped++
                    val why = when {
                        found.hits.isEmpty() && found.emptyHint.isNotBlank() -> found.emptyHint
                        found.hits.isEmpty() -> str(R.string.radar_skip_none)
                        else -> str(R.string.radar_skip_price)
                    }
                    Log.i(TAG, "no price name=${product.name} hits=${found.hits.size}")
                    progress(alreadySynced + index + 1, coles.size, why)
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
                store = Store.COLES,
                priceCents = hit.priceCents,
                wasPriceCents = hit.wasPriceCents,
                unitPriceCents = trackedCents,
                unitBasis = trackedBasis.name,
                promoLabel = hit.promoLabel,
                source = Repository.SOURCE_COLES,
            )
            captured++
            processed++
            isDeal(watch)?.let { reason ->
                deals += DealHit(watch.id, watch.productId, product.name, reason)
            }
        }

        val pendingCount = (toFetch.size - processed).coerceAtLeast(0)

        // Non-Coles watches (e.g. Woolworths): shelf / manual only.
        for (watch in watches.filter { it.store != Store.COLES && it.enabled }) {
            val product = repo.getProduct(watch.productId) ?: continue
            if (repo.snapshotFromShelf(watch)) {
                shelfFallback++
                isDeal(watch)?.let { reason ->
                    deals += DealHit(watch.id, watch.productId, product.name, reason)
                }
            } else {
                skipped++
            }
        }

        return Result(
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

    private suspend fun search(query: String, catalogueId: String?): SearchResult {
        if (!catalogueId.isNullOrBlank()) {
            val byId = searchById(catalogueId)
            if (byId.hits.isNotEmpty()) return byId
        }
        val quoted = JSONObject.quote(query)
        val fetched = probe(call(fetchScript("'/search/products?q=' + encodeURIComponent($quoted)")))
        if (fetched.serverError) {
            Log.w(TAG, "search q='$query' HTTP ${fetched.status} error page; not treating as an empty catalogue")
            throw java.io.IOException("Coles search HTTP ${fetched.status}")
        }
        val fromFetch = ColesCatalogue.hitsFromNextData(fetched.next)
        if (fromFetch.isNotEmpty()) return SearchResult(fromFetch, "")

        val where = call(
            """
            if (!/(^|\.)coles\.com\.au${'$'}/.test(location.hostname)) throw new Error('WRONG_SITE');
            const q = $quoted;
            const encoded = encodeURIComponent(q);
            const params = new URLSearchParams(location.search);
            if (location.pathname.indexOf('/search') < 0 || params.get('q') !== q) {
              setTimeout(() => { location.href = '/search/products?q=' + encoded; }, 30);
              return 'NAV';
            }
            return 'HERE';
            """.trimIndent(),
        )
        if (where == "NAV") delay(2_500)
        repeat(8) {
            val page = probe(call(domScript()))
            if (page.serverError) {
                Log.w(TAG, "search page q='$query' is a Coles error page; stopping this item")
                throw java.io.IOException("Coles search error page")
            }
            val hits = ColesCatalogue.hitsFromNextData(page.next)
            if (hits.isNotEmpty()) return SearchResult(hits, "")
            delay(1_500)
        }
        return SearchResult(emptyList(), str(R.string.radar_skip_page_empty))
    }

    private suspend fun searchById(catalogueId: String): SearchResult {
        val quoted = JSONObject.quote(catalogueId)
        return try {
            val fetched = probe(call(fetchScript("'/search/products?q=' + encodeURIComponent($quoted)")))
            if (fetched.serverError) {
                Log.w(TAG, "id search $catalogueId HTTP ${fetched.status} error page")
                val product = probe(call(fetchScript("'/product/' + encodeURIComponent($quoted)")))
                if (product.serverError) {
                    throw java.io.IOException("Coles search HTTP ${fetched.status}")
                }
                return SearchResult(ColesCatalogue.hitsFromNextData(product.next), "")
            }
            SearchResult(ColesCatalogue.hitsFromNextData(fetched.next), "")
        } catch (e: BlockedException) {
            throw e
        } catch (e: java.io.IOException) {
            throw e
        } catch (_: Exception) {
            SearchResult(emptyList(), "")
        }
    }

    private fun fetchScript(pathExpr: String): String = """
        if (!/(^|\.)coles\.com\.au${'$'}/.test(location.hostname)) throw new Error('WRONG_SITE');
        const r = await fetch($pathExpr, {credentials: 'same-origin', headers: {'Accept': 'text/html'}});
        const html = await r.text();
        if (r.status === 429 || /Pardon Our Interruption/i.test(html)) throw new Error('BLOCKED');
        const m = html.match(/<script id="__NEXT_DATA__" type="application\/json">([\s\S]*?)<\/script>/);
        return JSON.stringify({probe: true, status: r.status, next: m ? m[1] : ''});
    """.trimIndent()

    private fun domScript(): String = """
        const html = document.documentElement ? document.documentElement.innerHTML : '';
        if (/Pardon Our Interruption/i.test(html)) throw new Error('BLOCKED');
        const next = document.getElementById('__NEXT_DATA__');
        return JSON.stringify({probe: true, status: 0, next: next && next.textContent ? next.textContent : ''});
    """.trimIndent()

    private data class PageProbe(val status: Int, val next: String, val serverError: Boolean)

    private fun probe(raw: String): PageProbe {
        val obj = runCatching { JSONObject(raw) }.getOrNull()
        if (obj == null || !obj.optBoolean("probe")) {
            return PageProbe(0, raw, isErrorNextData(raw))
        }
        val status = obj.optInt("status")
        val next = obj.optString("next")
        val serverError = status >= 500 || isErrorNextData(next)
        return PageProbe(status, next, serverError)
    }

    private fun isErrorNextData(next: String): Boolean {
        if (next.isBlank()) return false
        val root = runCatching { JSONObject(next) }.getOrNull() ?: return false
        if (root.optString("page") == "/_error") return true
        val err = root.optJSONObject("err") ?: return false
        return err.optInt("statusCode") >= 500
    }

    private suspend fun call(body: String): String {
        try {
            return session.eval(body, 45_000)
        } catch (e: IllegalStateException) {
            when (e.message) {
                "NOT_LOGGED_IN" -> throw NotLoggedInException()
                "WRONG_SITE" -> throw IllegalStateException(str(R.string.sync_stay_on_site, "Coles"))
                "BLOCKED" -> throw BlockedException()
            }
            throw e
        }
    }

    private data class SearchResult(val hits: List<CatalogueHit>, val emptyHint: String)

    private companion object {
        const val TAG = "ColesPrice"
    }
}

