package com.grocery.pricetracker.sync

import android.util.Log
import com.grocery.pricetracker.R
import com.grocery.pricetracker.data.Repository
import com.grocery.pricetracker.data.WatchItem
import com.grocery.pricetracker.domain.CatalogueHit
import com.grocery.pricetracker.domain.ColesCatalogue
import com.grocery.pricetracker.domain.ColesMatch
import com.grocery.pricetracker.domain.UnitPrice
import com.grocery.pricetracker.model.Store
import com.grocery.pricetracker.str
import kotlinx.coroutines.delay
import org.json.JSONObject

/**
 * Captures weekly Coles catalogue prices for watched items, slowly and politely.
 * Stops cleanly when Coles shows its bot-check block page.
 */
class ColesPriceSync(private val webSession: WebSession?) {
    private val session: WebSession get() = webSession ?: error("no web session")

    data class Result(
        val captured: Int,
        val shelfFallback: Int,
        val skipped: Int,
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
        progress: (index: Int, total: Int, note: String) -> Unit,
        isDeal: suspend (WatchItem) -> String?,
    ): Result {
        val coles = watches.filter { it.store == Store.COLES && it.enabled }
        var captured = 0
        var shelfFallback = 0
        var skipped = 0
        val deals = ArrayList<DealHit>()
        var searched = 0

        for ((index, watch) in coles.withIndex()) {
            progress(index + 1, coles.size, "")
            val product = repo.getProduct(watch.productId)
            if (product == null) {
                skipped++
                continue
            }
            if (searched > 0) {
                politePause(12_000, 8_000)
                if (searched % 4 == 0) politePause(25_000, 15_000)
            }
            searched++
            val found = search(product.name, watch.catalogueId)
            val hit = pickHit(product.name, watch, found.hits)
            if (hit?.priceCents == null) {
                val usedShelf = repo.snapshotFromShelf(watch)
                if (usedShelf) {
                    shelfFallback++
                    isDeal(watch)?.let { reason ->
                        deals += DealHit(watch.id, watch.productId, product.name, reason)
                    }
                    progress(index + 1, coles.size, str(R.string.radar_shelf_fallback))
                } else {
                    skipped++
                    val why = when {
                        found.hits.isEmpty() && found.emptyHint.isNotBlank() -> found.emptyHint
                        found.hits.isEmpty() -> str(R.string.radar_skip_none)
                        else -> str(R.string.radar_skip_price)
                    }
                    Log.i(TAG, "no price name=${product.name} hits=${found.hits.size}")
                    progress(index + 1, coles.size, why)
                }
                continue
            }

            if (watch.catalogueId.isNullOrBlank()) {
                repo.setWatchCatalogue(watch.id, hit.id.toString(), null)
            }
            val normalised = UnitPrice.normalise(
                priceCents = hit.priceCents,
                sizeText = hit.size.ifBlank { product.name },
                unitType = product.unitType,
                catalogueUnitCents = hit.unitPriceCents,
                catalogueUnitMeasure = hit.unitMeasure,
            )
            repo.recordSnapshot(
                watchId = watch.id,
                productId = watch.productId,
                store = Store.COLES,
                priceCents = hit.priceCents,
                wasPriceCents = hit.wasPriceCents,
                unitPriceCents = normalised.cents,
                unitBasis = normalised.basis.name,
                promoLabel = hit.promoLabel,
                source = Repository.SOURCE_COLES,
            )
            captured++
            isDeal(watch)?.let { reason ->
                deals += DealHit(watch.id, watch.productId, product.name, reason)
            }
        }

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

        return Result(captured, shelfFallback, skipped, deals)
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
        val fetched = call(
            """
            if (!/(^|\.)coles\.com\.au${'$'}/.test(location.hostname)) throw new Error('WRONG_SITE');
            const r = await fetch('/search/products?q=' + encodeURIComponent($quoted), {credentials: 'include', headers: {'Accept': 'text/html'}});
            const html = await r.text();
            if (r.status === 429 || /Pardon Our Interruption/i.test(html)) throw new Error('BLOCKED');
            const m = html.match(/<script id="__NEXT_DATA__" type="application\/json">([\s\S]*?)<\/script>/);
            return m ? m[1] : '';
            """.trimIndent(),
        )
        val fromFetch = ColesCatalogue.hitsFromNextData(fetched)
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
            val json = call(
                """
                const html = document.documentElement ? document.documentElement.innerHTML : '';
                if (/Pardon Our Interruption/i.test(html)) throw new Error('BLOCKED');
                const next = document.getElementById('__NEXT_DATA__');
                return next && next.textContent ? next.textContent : '';
                """.trimIndent(),
            )
            val hits = ColesCatalogue.hitsFromNextData(json)
            if (hits.isNotEmpty()) return SearchResult(hits, "")
            delay(1_500)
        }
        return SearchResult(emptyList(), str(R.string.radar_skip_page_empty))
    }

    private suspend fun searchById(catalogueId: String): SearchResult {
        val quoted = JSONObject.quote(catalogueId)
        return try {
            val fetched = call(
                """
                if (!/(^|\.)coles\.com\.au${'$'}/.test(location.hostname)) throw new Error('WRONG_SITE');
                const id = $quoted;
                const r = await fetch('/search/products?q=' + encodeURIComponent(id), {credentials: 'include', headers: {'Accept': 'text/html'}});
                const html = await r.text();
                if (r.status === 429 || /Pardon Our Interruption/i.test(html)) throw new Error('BLOCKED');
                const m = html.match(/<script id="__NEXT_DATA__" type="application\/json">([\s\S]*?)<\/script>/);
                return m ? m[1] : '';
                """.trimIndent(),
            )
            SearchResult(ColesCatalogue.hitsFromNextData(fetched), "")
        } catch (e: BlockedException) {
            throw e
        } catch (_: Exception) {
            SearchResult(emptyList(), "")
        }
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
