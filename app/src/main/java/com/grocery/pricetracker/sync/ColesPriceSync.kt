package com.grocery.pricetracker.sync

import android.content.Context
import android.util.Log
import com.grocery.pricetracker.radar.ColesStorePrefs
import com.grocery.pricetracker.R
import com.grocery.pricetracker.data.Repository
import com.grocery.pricetracker.data.WatchItem
import com.grocery.pricetracker.domain.CatalogueHit
import com.grocery.pricetracker.domain.CataloguePricing
import com.grocery.pricetracker.domain.ColesStores
import com.grocery.pricetracker.domain.ColesCatalogue
import com.grocery.pricetracker.domain.ColesMatch
import com.grocery.pricetracker.domain.RadarRetryPolicy
import com.grocery.pricetracker.domain.UnitBasis
import com.grocery.pricetracker.model.Store
import com.grocery.pricetracker.model.UnitType
import com.grocery.pricetracker.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.io.IOException

/**
 * Captures weekly Coles catalogue prices for watched items without requiring a Coles login,
 * slowly and politely.
 *
 * Uses cookieless (`credentials: 'omit'`) Next.js data and HTML fetches first so stale or
 * store-bound WebView session cookies cannot trigger Coles' HTTP 500 `/_error` page, falling
 * back to the WebView's live session only when Imperva requires a solved `reese84` token.
 */
class ColesPriceSync(private val webSession: WebSession?, private val appContext: Context? = null) {
    private val session: WebSession get() = webSession ?: error("no web session")
    private var cachedBuildId: String? = null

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
        var retryableFailures = 0
        var blocked = false
        var errorMessage: String? = null
        val deals = ArrayList<DealHit>()
        var searched = 0
        var processed = 0

        val configuredStores = appContext?.let { ColesStorePrefs.load(it).configuredStoreIds }.orEmpty()
        val originalCookieStore = ColesStorePrefs.detectFromWebViewCookies()
        val originalShoppingMethod = ColesStorePrefs.detectShoppingMethodFromCookies()
        val receiptStoreNames = repo.receiptStoreNames(Store.COLES)
        val frequentFromReceipts = ColesStores.detectFrequentStores(receiptStoreNames, maxStores = 4).map { it.id }
        val targetStores = if (configuredStores.isNotEmpty()) {
            configuredStores
        } else {
            (frequentFromReceipts + listOfNotNull(originalCookieStore)).distinct()
        }
        val primaryStore = targetStores.firstOrNull()
        val preferredStore = primaryStore ?: originalCookieStore
        val scannedStores = LinkedHashSet<String>()
        var anyDefaultFallback = false
        val startMs = System.currentTimeMillis()

        if (toFetch.isNotEmpty()) {
            cachedBuildId = runCatching { readBuildId() }.getOrNull()
            Log.i(
                TAG,
                "starting Coles capture count=${toFetch.size} buildId=$cachedBuildId " +
                    "configured=$configuredStores receipts=$frequentFromReceipts " +
                    "cookieStore=$originalCookieStore targetStores=$targetStores",
            )
        }

        try {
        for ((index, watch) in toFetch.withIndex()) {
            if (primaryStore != null) ColesStorePrefs.applyStoreCookie(primaryStore)
            progress(alreadySynced + index + 1, coles.size, "")
            val product = repo.getProduct(watch.productId)
            if (product == null) {
                skipped++
                processed++
                continue
            }
            if (searched > 0) {
                politePause(1_600, 900)
                if (searched % 5 == 0) politePause(4_000, 2_000)
            }
            searched++

            var found = SearchResult(emptyList(), "", false)
            var hit: CatalogueHit? = null
            var itemError: String? = null
            try {
                val queries = ColesMatch.searchQueries(product.name)
                var pinnedId = watch.catalogueId
                for ((qi, q) in queries.withIndex()) {
                    if (qi > 0) politePause(2_000, 1_500)
                    found = searchWithRetry(q, if (qi == 0) pinnedId else null)
                    hit = pickHit(product.name, watch, found.hits)
                    // If a previously pinned /product/<id> no longer passes matching, clear the stale pin and run a real search.
                    if (qi == 0 && !pinnedId.isNullOrBlank() && hit == null && found.hits.size == 1) {
                        Log.i(TAG, "clearing stale pinned catalogueId=$pinnedId for ${product.name}")
                        repo.setWatchCatalogue(watch.id, null, null)
                        pinnedId = null
                        found = searchWithRetry(q, null)
                        hit = pickHit(product.name, watch.copy(catalogueId = null), found.hits)
                    }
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
            } catch (e: IOException) {
                Log.w(TAG, "Coles transient error for ${product.name}: ${e.message}")
                itemError = e.message ?: "network error"
            } catch (e: Exception) {
                Log.w(TAG, "Unexpected fetch failure at ${index + 1}/${toFetch.size}: ${e.message}")
                errorMessage = e.message ?: "network error"
                break
            }

            if (itemError != null) {
                retryableFailures++
                errorMessage = itemError
                if (repo.snapshotFromShelf(watch)) {
                    shelfFallback++
                    isDeal(watch)?.let { reason ->
                        deals += DealHit(watch.id, watch.productId, product.name, reason)
                    }
                    progress(alreadySynced + index + 1, coles.size, str(R.string.radar_shelf_fallback))
                } else {
                    progress(alreadySynced + index + 1, coles.size, itemError)
                }
                processed++
                continue
            }

            if (hit?.priceCents == null) {
                if (found.retryableEmpty) {
                    retryableFailures++
                    if (errorMessage == null) errorMessage = found.emptyHint.ifBlank { "empty search page" }
                }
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
                    val usedReceipt = repo.snapshotFromReceipt(watch)
                    Log.i(TAG, "no price name=${product.name} hits=${found.hits.size} retryable=${found.retryableEmpty} receiptFallback=$usedReceipt")
                    if (usedReceipt) {
                        captured++
                        skipped--
                    }
                    progress(alreadySynced + index + 1, coles.size, why)
                }
                processed++
                continue
            }

            var finalHit = hit
            var usedLocal = found.usedSameOrigin
            var activeStore = found.storeId ?: preferredStore
            // If discovery came from cookieless search, fetch /product/<id> with same-origin to get local store price.
            if (!usedLocal) {
                val localRes = runCatching { searchById(hit.id.toString()) }.getOrNull()
                val localHit = localRes?.hits?.firstOrNull { it.id == hit.id }
                if (localHit?.priceCents != null && localRes.usedSameOrigin) {
                    finalHit = localHit
                    usedLocal = true
                    activeStore = localRes.storeId ?: preferredStore
                }
            }
            val tracked = CataloguePricing.resolve(finalHit, product.unitType)
            if (tracked == null) {
                skipped++
                processed++
                continue
            }
            if (watch.catalogueId != finalHit.id.toString()) {
                repo.setWatchCatalogue(watch.id, finalHit.id.toString(), null)
            }
            val storeCode = if (usedLocal) {
                val code = primaryStore ?: activeStore?.takeIf { it != ColesStorePrefs.DEFAULT_COLES_STORE } ?: preferredStore ?: "local"
                if (ColesStores.normalizeId(code) != null) scannedStores.add(code)
                code
            } else {
                anyDefaultFallback = true
                ColesStorePrefs.STORE_CODE_DEFAULT
            }
            repo.recordSnapshot(
                watchId = watch.id,
                productId = watch.productId,
                store = Store.COLES,
                priceCents = tracked.priceCents,
                wasPriceCents = tracked.wasPriceCents,
                unitPriceCents = tracked.priceCents,
                unitBasis = tracked.basis.name,
                promoLabel = finalHit.promoLabel,
                source = Repository.SOURCE_COLES,
                storeCode = storeCode,
            )

            // Scan remaining frequent stores for the same catalogueId
            if (targetStores.size > 1) {
                for (extraStore in targetStores.drop(1)) {
                    politePause(1_100, 700)
                    ColesStorePrefs.applyStoreCookie(extraStore)
                    val extraRes = runCatching { searchById(finalHit.id.toString()) }.getOrNull()
                    val extraHit = extraRes?.hits?.firstOrNull { it.id == finalHit.id }
                    if (extraHit != null && extraRes.usedSameOrigin) {
                        val extraTracked = CataloguePricing.resolve(extraHit, product.unitType)
                        if (extraTracked != null) {
                            scannedStores.add(extraStore)
                            repo.recordSnapshot(
                                watchId = watch.id,
                                productId = watch.productId,
                                store = Store.COLES,
                                priceCents = extraTracked.priceCents,
                                wasPriceCents = extraTracked.wasPriceCents,
                                unitPriceCents = extraTracked.priceCents,
                                unitBasis = extraTracked.basis.name,
                                promoLabel = extraHit.promoLabel,
                                source = Repository.SOURCE_COLES,
                                storeCode = extraStore,
                            )
                        }
                    }
                }
            }

            captured++
            processed++
            isDeal(watch)?.let { reason ->
                deals += DealHit(watch.id, watch.productId, product.name, reason)
            }
        }
        } finally {
            ColesStorePrefs.restoreCookies(originalCookieStore, originalShoppingMethod)
        }

        val elapsedSec = (System.currentTimeMillis() - startMs) / 1000L
        Log.i(TAG, "finished Coles capture captured=$captured skipped=$skipped stores=$scannedStores elapsed=${elapsedSec}s")

        if (captured > 0 && appContext != null) {
            ColesStorePrefs.recordLastCapture(
                context = appContext,
                storeIds = scannedStores.toList().ifEmpty { targetStores },
                usedDefaultFallback = scannedStores.isEmpty() && anyDefaultFallback,
            )
        }
        val pendingCount = ((toFetch.size - processed) + retryableFailures).coerceAtLeast(0)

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
            hits.firstOrNull { it.id == pinned && ColesMatch.isAcceptable(productName, it) }?.let { return it }
        }
        return ColesMatch.best(productName, hits)
    }

    private suspend fun searchWithRetry(query: String, catalogueId: String?): SearchResult {
        return try {
            search(query, catalogueId)
        } catch (e: IOException) {
            Log.w(TAG, "retrying q='$query' after transient error: ${e.message}")
            politePause(3_000, 1_500)
            search(query, catalogueId)
        }
    }

    private suspend fun readBuildId(): String? {
        val raw = call(
            """
            const nd = window.__NEXT_DATA__ || (() => {
              const el = document.getElementById('__NEXT_DATA__');
              try { return el ? JSON.parse(el.textContent || '{}') : null; } catch (e) { return null; }
            })();
            return (nd && nd.buildId) ? String(nd.buildId) : '';
            """.trimIndent(),
        )
        return raw.trim().ifBlank { null }
    }

    private suspend fun search(query: String, catalogueId: String?): SearchResult {
        if (!catalogueId.isNullOrBlank()) {
            val byId = searchById(catalogueId)
            if (byId.hits.isNotEmpty()) return byId
        }
        val quoted = JSONObject.quote(query)

        // Tier 1: cookieless Next.js JSON data (~17 KB), avoids poisoned WebView session cookies.
        val buildId = cachedBuildId
        if (!buildId.isNullOrBlank()) {
            val quotedBuild = JSONObject.quote(buildId)
            val nd = probe(
                call(
                    fetchJsonScript(
                        "'/_next/data/' + encodeURIComponent($quotedBuild) + '/en/search/products.json?q=' + encodeURIComponent($quoted)",
                        credentials = "omit",
                    ),
                ),
            )
            when {
                nd.status == 404 -> {
                    Log.i(TAG, "Coles buildId $buildId rotated (404); refreshing from HTML")
                    cachedBuildId = null
                }
                nd.hits.isNotEmpty() -> return SearchResult(nd.hits, "", false)
            }
        }

        // Tier 2: cookieless HTML search page (also refreshes buildId).
        val htmlOmit = probe(
            call(
                fetchHtmlScript(
                    "'/search/products?q=' + encodeURIComponent($quoted)",
                    credentials = "omit",
                ),
            ),
        )
        htmlOmit.buildId?.let { cachedBuildId = it }
        if (htmlOmit.hits.isNotEmpty()) return SearchResult(htmlOmit.hits, "", false)

        // Tier 3: same-origin HTML fallback when cookieless hit Imperva challenge or 429.
        val needSameOrigin = htmlOmit.blocked || htmlOmit.challengeShell || htmlOmit.status == 429
        if (needSameOrigin) {
            val htmlSame = probe(
                call(
                    fetchHtmlScript(
                        "'/search/products?q=' + encodeURIComponent($quoted)",
                        credentials = "same-origin",
                    ),
                ),
            )
            htmlSame.buildId?.let { cachedBuildId = it }
            if (htmlSame.blocked || htmlSame.status == 429) throw BlockedException()
            if (htmlSame.serverError) throw IOException("Coles search HTTP ${htmlSame.status}")
            if (htmlSame.hits.isNotEmpty()) return SearchResult(htmlSame.hits, "", false)
        } else if (htmlOmit.serverError) {
            throw IOException("Coles search HTTP ${htmlOmit.status}")
        }

        // Tier 4: live DOM navigation only when fetch returned an empty non-error shell.
        if (htmlOmit.challengeShell || htmlOmit.next.isBlank()) {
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
            repeat(6) {
                val page = probe(call(domScript()))
                page.buildId?.let { cachedBuildId = it }
                if (page.blocked) throw BlockedException()
                if (page.serverError) throw IOException("Coles search error page")
                if (page.hits.isNotEmpty()) return SearchResult(page.hits, "", false)
                delay(1_500)
            }
            return SearchResult(emptyList(), str(R.string.radar_skip_page_empty), retryableEmpty = true)
        }

        // Page loaded valid __NEXT_DATA__ with zero results.
        return SearchResult(emptyList(), str(R.string.radar_skip_none), retryableEmpty = false)
    }

    private suspend fun searchById(catalogueId: String): SearchResult {
        val quoted = JSONObject.quote(catalogueId)
        // Prefer same-origin on /product/<id> so Coles prices using the user's selected local store;
        // fall back to cookieless omit if the session returns HTTP 500 or an empty shell.
        for (cred in listOf("same-origin", "omit")) {
            val product = runCatching {
                probe(call(fetchHtmlScript("'/product/' + encodeURIComponent($quoted)", credentials = cred)))
            }.getOrNull() ?: continue
            product.buildId?.let { cachedBuildId = it }
            if (product.hits.isNotEmpty()) {
                val h = product.hits.first()
                val activeCookie = ColesStorePrefs.detectFromWebViewCookies(); Log.i(TAG, "product/$catalogueId cred=$cred cookie=$activeCookie now=${h.priceCents} unit=${h.unitPriceCents}/${h.unitMeasure}")
                return SearchResult(product.hits, "", false, storeId = product.storeId, usedSameOrigin = (cred == "same-origin"))
            }
        }
        return SearchResult(emptyList(), "", false)
    }

    private fun fetchJsonScript(pathExpr: String, credentials: String): String = """
        if (!/(^|\.)coles\.com\.au${'$'}/.test(location.hostname)) throw new Error('WRONG_SITE');
        const r = await fetch($pathExpr, {
          credentials: '$credentials',
          headers: {'Accept': 'application/json', 'x-nextjs-data': '1'}
        });
        const text = await r.text();
        return JSON.stringify({
          probe: true,
          kind: 'json',
          status: r.status,
          len: text.length,
          blocked: r.status === 429 || /Pardon Our Interruption/i.test(text),
          challenge: /_Incapsula_Resource|reeseSkipExpirationCheck/i.test(text) && text.length < 10000,
          next: text.trim().startsWith('{') ? text : ''
        });
    """.trimIndent()

    private fun fetchHtmlScript(pathExpr: String, credentials: String): String = """
        if (!/(^|\.)coles\.com\.au${'$'}/.test(location.hostname)) throw new Error('WRONG_SITE');
        const r = await fetch($pathExpr, {
          credentials: '$credentials',
          headers: {'Accept': 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8'}
        });
        const html = await r.text();
        const m = html.match(/<script id="__NEXT_DATA__" type="application\/json">([\s\S]*?)<\/script>/);
        return JSON.stringify({
          probe: true,
          kind: 'html',
          status: r.status,
          len: html.length,
          blocked: r.status === 429 || /Pardon Our Interruption/i.test(html),
          challenge: (!m && html.length < 10000) || (/_Incapsula_Resource|reeseSkipExpirationCheck/i.test(html) && !m),
          next: m ? m[1] : ''
        });
    """.trimIndent()

    private fun domScript(): String = """
        const html = document.documentElement ? document.documentElement.innerHTML : '';
        const next = document.getElementById('__NEXT_DATA__');
        return JSON.stringify({
          probe: true,
          kind: 'dom',
          status: 0,
          len: html.length,
          blocked: /Pardon Our Interruption/i.test(html),
          challenge: !next && html.length < 10000,
          next: next && next.textContent ? next.textContent : ''
        });
    """.trimIndent()

    private data class PageProbe(
        val status: Int,
        val next: String,
        val hits: List<CatalogueHit>,
        val buildId: String?,
        val storeId: String? = null,
        val serverError: Boolean,
        val blocked: Boolean,
        val challengeShell: Boolean,
    )

    private fun probe(raw: String): PageProbe {
        val obj = runCatching { JSONObject(raw) }.getOrNull()
        if (obj == null || !obj.optBoolean("probe")) {
            val err = ColesCatalogue.isErrorNextData(raw)
            return PageProbe(
                status = 0,
                next = raw,
                hits = if (err) emptyList() else ColesCatalogue.hitsFromNextData(raw),
                buildId = ColesCatalogue.extractBuildId(raw),
                storeId = ColesCatalogue.extractStoreId(raw),
                serverError = err,
                blocked = false,
                challengeShell = raw.isBlank(),
            )
        }
        val status = obj.optInt("status")
        val next = obj.optString("next")
        val blocked = obj.optBoolean("blocked")
        val challenge = obj.optBoolean("challenge")
        val serverError = status >= 500 || ColesCatalogue.isErrorNextData(next)
        val hits = if (blocked || serverError) emptyList() else ColesCatalogue.hitsFromNextData(next)
        val buildId = ColesCatalogue.extractBuildId(next)
        return PageProbe(
            status = status,
            next = next,
            hits = hits,
            buildId = buildId,
            storeId = ColesCatalogue.extractStoreId(next),
            serverError = serverError,
            blocked = blocked,
            challengeShell = challenge,
        )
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

    private data class SearchResult(
        val hits: List<CatalogueHit>,
        val emptyHint: String,
        val retryableEmpty: Boolean = false,
        val storeId: String? = null,
        val usedSameOrigin: Boolean = false,
    )

    private companion object {
        const val TAG = "ColesPrice"
    }
}
