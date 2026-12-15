package com.grocery.pricetracker.sync

import android.content.Context
import com.grocery.pricetracker.R
import com.grocery.pricetracker.data.Repository
import com.grocery.pricetracker.domain.CatalogueHit
import com.grocery.pricetracker.domain.ColesMatch
import com.grocery.pricetracker.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fills missing product photos from the Coles catalogue, one search at a time.
 * Gaps are long on purpose: a burst of searches is what gets the site to show its block page.
 * Photos are written into the app ten at a time, so the list updates before the run finishes.
 */
class ColesPhotoSync(private val webSession: WebSession?) {
    private val session: WebSession get() = webSession ?: error("no web session")

    suspend fun fill(
        context: Context,
        repo: Repository,
        progress: (attached: Int, index: Int, total: Int) -> Unit,
    ): Int {
        val todo = repo.productsMissingPhotos()
        var attached = 0
        var searched = 0
        val ready = ArrayList<Triple<Long, String, String?>>(BATCH)
        suspend fun publish() {
            if (ready.isEmpty()) return
            val batch = ready.toList()
            withContext(NonCancellable) { repo.attachPhotosIfMissing(batch) }
            ready.clear()
            attached += batch.size
        }
        try {
            for ((index, product) in todo.withIndex()) {
                progress(attached, index + 1, todo.size)
                if (ColesMatch.meaningfulTokens(product.name).size < 2) continue
                if (searched > 0) {
                    politePause(12_000, 8_000)
                    if (searched % 4 == 0) politePause(25_000, 15_000)
                }
                searched++
                val hits = search(product.name)
                val match = ColesMatch.best(product.name, hits) ?: continue
                val url = ColesMatch.imageUrl(match.uri)
                val file = File(ImageStore.dir(context), "p${product.id}_coles.jpg")
                if (file.length() < 800) {
                    val bytes = withContext(Dispatchers.IO) { download(url) }
                    if (bytes.size < 800) continue
                    val saved = withContext(Dispatchers.IO) { ImageStore.save(bytes, file) }
                    if (!saved) continue
                    politePause(1_500, 1_000)
                }
                ready += Triple(product.id, file.absolutePath, url)
                if (ready.size >= BATCH) {
                    publish()
                    progress(attached, index + 1, todo.size)
                    yield()
                }
            }
        } finally {
            publish()
            if (todo.isNotEmpty()) progress(attached, todo.size, todo.size)
        }
        return attached
    }

    private companion object {
        const val BATCH = 10
    }

    private suspend fun search(query: String): List<CatalogueHit> {
        val quoted = JSONObject.quote(query)
        val json = call(
            """
            if (!/(^|\.)coles\.com\.au${'$'}/.test(location.hostname)) throw new Error('WRONG_SITE');
            const r = await fetch('/search/products?q=' + encodeURIComponent($quoted), {credentials: 'include', headers: {'Accept': 'text/html'}});
            const html = await r.text();
            if (r.status === 429 || /Pardon Our Interruption/i.test(html) || html.indexOf('__NEXT_DATA__') < 0) throw new Error('BLOCKED');
            const m = html.match(/<script id="__NEXT_DATA__" type="application\/json">([\s\S]*?)<\/script>/);
            if (!m) throw new Error('BLOCKED');
            const data = JSON.parse(m[1]);
            const found = Object.create(null);
            const order = [];
            const walk = (node) => {
              if (!node || typeof node !== 'object') return;
              if (Array.isArray(node)) { node.forEach(walk); return; }
              const uris = node.imageUris;
              if (typeof node.id === 'number' && typeof node.name === 'string' && Array.isArray(uris) && uris[0] && uris[0].uri && found[node.id] == null) {
                order.push(node.id);
                const unit = (node.pricing && node.pricing.unit) || {};
                found[node.id] = {
                  id: node.id,
                  name: node.name || '',
                  brand: node.brand || '',
                  size: node.size || '',
                  description: String(node.description || '').slice(0, 160),
                  uri: uris[0].uri,
                  weighted: !!unit.isWeighted
                };
              }
              Object.keys(node).forEach((k) => walk(node[k]));
            };
            walk(data);
            return JSON.stringify(order.slice(0, 12).map((id) => found[id]));
            """.trimIndent(),
        )
        val array = JSONArray(json.ifBlank { "[]" })
        return List(array.length()) { i ->
            val row = array.getJSONObject(i)
            CatalogueHit(
                id = row.getInt("id"),
                name = row.optString("name"),
                brand = row.optString("brand"),
                size = row.optString("size"),
                description = row.optString("description"),
                uri = row.optString("uri"),
                weighted = row.optBoolean("weighted"),
            )
        }.filter { it.uri.isNotBlank() }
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

    private fun download(url: String): ByteArray {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 20_000
            readTimeout = 20_000
            setRequestProperty("Accept", "image/avif,image/webp,image/*,*/*")
            setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
            )
        }
        return try {
            conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }
}
