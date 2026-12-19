package com.grocery.pricetracker.sync

import android.content.Context
import android.util.Log
import com.grocery.pricetracker.R
import com.grocery.pricetracker.data.Repository
import com.grocery.pricetracker.domain.CatalogueHit
import com.grocery.pricetracker.domain.ColesCatalogue
import com.grocery.pricetracker.domain.ColesMatch
import com.grocery.pricetracker.model.Store
import com.grocery.pricetracker.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.json.JSONObject
import java.io.File

/**
 * Fills missing Coles product photos from the catalogue, one search at a time.
 * Gaps are long on purpose: a burst of searches is what gets the site to show its block page.
 * Photos are written into the app ten at a time, so the list updates before the run finishes.
 */
class ColesPhotoSync(private val webSession: WebSession?) {
    private val session: WebSession get() = webSession ?: error("no web session")

    suspend fun fill(
        context: Context,
        repo: Repository,
        progress: (attached: Int, index: Int, total: Int, note: String) -> Unit,
    ): Int {
        val todo = repo.productsMissingPhotos(Store.COLES)
        var attached = 0
        var searched = 0
        var looked = 0
        var note = ""
        val ready = ArrayList<Triple<Long, String, String?>>(BATCH)
        fun report(next: String? = null) {
            if (next != null) note = next
            if (todo.isNotEmpty()) progress(attached, looked.coerceAtLeast(1), todo.size, note)
        }
        suspend fun publish() {
            if (ready.isEmpty()) return
            val batch = ready.toList()
            withContext(NonCancellable) { repo.attachPhotosIfMissing(batch) }
            ready.clear()
            attached += batch.size
        }
        try {
            for ((index, product) in todo.withIndex()) {
                looked = index + 1
                report()
                if (ColesMatch.meaningfulTokens(product.name).size < 2) continue
                if (searched > 0) {
                    politePause(12_000, 8_000)
                    if (searched % 4 == 0) politePause(25_000, 15_000)
                }
                searched++
                val found = search(product.name)
                val hits = found.hits
                val match = ColesMatch.best(product.name, hits)
                if (match == null) {
                    val why = when {
                        hits.isEmpty() && found.emptyHint.isNotBlank() -> found.emptyHint
                        hits.isEmpty() -> str(R.string.photo_skip_none)
                        else -> str(R.string.photo_skip_match_count, hits.size)
                    }
                    Log.i(TAG, "no match name=${product.name} hits=${hits.size} hint=${found.emptyHint}")
                    report(why)
                } else {
                    val url = ColesMatch.imageUrl(match.uri)
                    val file = File(ImageStore.dir(context), "p${product.id}_coles.jpg")
                    if (file.length() < 800) {
                        val fetched = withContext(Dispatchers.IO) { ColesImages.download(url) }
                        val saved = fetched.bytes.size >= 800 && withContext(Dispatchers.IO) { ImageStore.save(fetched.bytes, file) }
                        if (!saved) {
                            val why = if (fetched.bytes.size < 800) {
                                val detail = when {
                                    fetched.error.isNotBlank() -> fetched.error
                                    fetched.code == 0 -> str(R.string.photo_skip_no_response)
                                    else -> "HTTP ${fetched.code}"
                                }
                                str(R.string.photo_skip_download_detail, detail)
                            } else {
                                val kind = fetched.type.substringBefore(';').ifBlank { str(R.string.photo_skip_unknown_type) }
                                str(R.string.photo_skip_decode_detail, kind, fetched.bytes.size / 1024)
                            }
                            Log.i(TAG, "save failed name=${product.name} url=$url code=${fetched.code} type=${fetched.type} bytes=${fetched.bytes.size} err=${fetched.error}")
                            report(why)
                            continue
                        }
                        Log.i(TAG, "saved name=${product.name} bytes=${fetched.bytes.size} type=${fetched.type}")
                        politePause(1_500, 1_000)
                    }
                    ready += Triple(product.id, file.absolutePath, url)
                    if (ready.size >= BATCH) {
                        publish()
                        report()
                        yield()
                    }
                }
            }
        } finally {
            publish()
            report()
        }
        return attached
    }

    /**
     * Saves pictures that the Coles order itself already named, so a later catalogue search
     * is only needed for products that still have none.
     */
    suspend fun attachFromOrder(context: Context, repo: Repository, receipt: SyncedReceipt) {
        receipt.items.forEachIndexed { index, item ->
            val url = receipt.imageUrls.getOrNull(index)?.takeIf { it.isNotBlank() } ?: return@forEachIndexed
            val product = repo.findProductNamed(item.name) ?: return@forEachIndexed
            if (!product.imagePath.isNullOrBlank()) return@forEachIndexed
            val saved = ColesImages.attachIfMissing(context, repo, product.id, url)
            if (saved) politePause(400, 300)
        }
    }

    /**
     * Reads catalogue rows from the search page data. The HTML often already contains
     * `__NEXT_DATA__`; if a fetch only returns a shell, the live page is opened and read.
     */
    private suspend fun search(query: String): SearchResult {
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
        return SearchResult(emptyList(), str(R.string.photo_skip_page_empty))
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
        const val BATCH = 10
        const val TAG = "ColesPhoto"
    }
}
