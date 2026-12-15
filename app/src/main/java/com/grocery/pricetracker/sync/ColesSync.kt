package com.grocery.pricetracker.sync

import com.grocery.pricetracker.R
import com.grocery.pricetracker.str
import com.grocery.pricetracker.domain.ParsedItem
import android.util.Base64
import com.grocery.pricetracker.domain.normalizeProductName
import com.grocery.pricetracker.domain.normalizeSpace
import com.grocery.pricetracker.model.UnitType
import com.grocery.pricetracker.ui.plainNumber
import kotlinx.coroutines.delay
import kotlin.random.Random
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.OffsetDateTime
import kotlin.math.roundToLong

/**
 * Reads Coles in-store purchases (Flybuys-linked e-receipts) through the same requests the
 * coles.com.au "Orders" pages make, inside the page where the user is logged in.
 */
class ColesSync(private val webSession: WebSession?) {
    private val session: WebSession get() = webSession ?: error("no web session")

    private val helper = """
        if (!/(^|\.)coles\.com\.au$/.test(location.hostname)) throw new Error('WRONG_SITE');
        const nd = window.__NEXT_DATA__ || (() => {
          try { return JSON.parse(document.getElementById('__NEXT_DATA__').textContent); } catch (e) { return null; }
        })();
        const buildId = nd && nd.buildId;
        const get = async (url, headers) => {
          const r = await fetch(url, {credentials: 'include', headers: Object.assign({'Accept': 'application/json'}, headers || {})});
          const text = await r.text();
          if (/^\s*</.test(text) && /Pardon Our Interruption|Incapsula|_Incapsula_Resource/i.test(text)) throw new Error('BLOCKED');
          if (r.status === 401 || r.status === 403) throw new Error('NOT_LOGGED_IN');
          if (r.status === 404 && url.indexOf('/_next/data/') === 0) throw new Error('STALE_PAGE');
          if (!r.ok) throw new Error('HTTP ' + r.status + ' ' + text.slice(0, 160));
          return text;
        };
    """.trimIndent()

    /**
     * Reads orders not in [known], one request at a time. The list is paged at 50. Receipts are then read in
     * random order: a short pause after each one, and about one in four waits a few seconds longer.
     * Stops if Coles starts refusing requests (BlockedException).
     */
    suspend fun sync(
        known: Set<String>,
        maxReceipts: Int = 500,
        progress: (String) -> Unit,
        onReceipt: suspend (SyncedReceipt) -> Unit,
    ): Int {
        val entries = mutableListOf<JSONObject>()
        val seen = mutableSetOf<String>()
        val pageSize = 50
        for (page in 1..50) {
            progress(str(R.string.sync_read_list_page, page))
            val text = call(
                "return await get('/api/bff/orders?status=in-store&pageNumber=$page&pageSize=$pageSize', window.__bffHeaders);",
            )
            val root = JSONObject(text)
            val orders = root.optJSONArray("orders") ?: throw NotLoggedInException()
            val fresh = (0 until orders.length()).map { orders.getJSONObject(it) }
                .filter { seen.add(it.optString("transactionId")) }
            if (fresh.isEmpty()) break
            val newOnes = fresh.filter { externalId(it) !in known && !it.optJSONObject("orderAttributes").isReturn() }
            entries += newOnes
            if (newOnes.isEmpty() && fresh.all { externalId(it) in known }) break
            if (entries.size >= maxReceipts) break
            if (page * pageSize >= root.optInt("totalNoOfOrders", Int.MAX_VALUE)) break
            if (orders.length() < pageSize) break
            delay(LIST_PAUSE_MS)
        }
        val todo = entries.take(maxReceipts).shuffled()
        for ((index, entry) in todo.withIndex()) {
            progress(str(R.string.sync_read_order, index + 1, todo.size))
            val root = fetchOrderPage(entry)
            val order = findOrder(root)
            val parsed = order?.let { items(it, assetsUrl(root)) } ?: emptyList()
            onReceipt(SyncedReceipt(
                externalId = externalId(entry),
                date = parseDate(entry.optString("orderPlacementTime")),
                storeName = entry.optString("storeName").ifBlank { null },
                items = parsed.map { it.first },
                receiptTotalCents = entry.optJSONObject("orderAttributes")?.let { cents(it.optDouble("orderTotalPrice", Double.NaN)) },
                imageUrls = parsed.map { it.second },
            ))
            delay(DETAIL_PAUSE_MS)
            if (Random.nextDouble() < STUMBLE_CHANCE) {
                delay(STUMBLE_BASE_MS + Random.nextLong(STUMBLE_RANDOM_MS))
            }
        }
        return todo.size
    }

    private suspend fun fetchOrderPage(entry: JSONObject): JSONObject {
        val orderId = entry.optString("orderId")
        val transactionId = entry.optString("transactionId")
        val text = call(
            "if (!buildId) throw new Error('STALE_PAGE');\n" +
                "return await get('/_next/data/' + buildId + '/en/account/orders/in-store/' + " +
                "encodeURIComponent(${JSONObject.quote(orderId)}) + '.json?transactionId=' + " +
                "encodeURIComponent(${JSONObject.quote(transactionId)}) + '&orderId=' + " +
                "encodeURIComponent(${JSONObject.quote(orderId)}), {'x-nextjs-data': '1'});",
        )
        return JSONObject(text)
    }

    private fun assetsUrl(root: JSONObject): String =
        root.optJSONObject("pageProps")?.optString("assetsUrl")?.ifBlank { null }
            ?: "https://cdn.productimages.coles.com.au/productimages"

    private fun externalId(entry: JSONObject) = "COLES:" + entry.optString("transactionId").ifBlank { entry.optString("orderId") }

    private fun JSONObject?.isReturn() = this?.optBoolean("return") == true

    private suspend fun call(body: String): String {
        try {
            return session.eval("$helper\n$body")
        } catch (e: IllegalStateException) {
            when (e.message) {
                "NOT_LOGGED_IN" -> throw NotLoggedInException()
                "WRONG_SITE" -> throw IllegalStateException(str(R.string.sync_stay_on_site, "Coles"))
                "STALE_PAGE" -> throw IllegalStateException(str(R.string.sync_stale_page))
                "BLOCKED" -> throw BlockedException()
            }
            throw e
        }
    }

    /** The order detail sits in the page state under a query key like `getOrderV2({...})`. */
    private fun findOrder(node: Any?): JSONObject? {
        when (node) {
            is JSONObject -> {
                for (key in node.keys()) {
                    val value = node.opt(key)
                    if (key.startsWith("getOrder") && value is JSONObject) {
                        val data = value.optJSONObject("data")
                        if (data != null && data.has("items")) return data
                    }
                    findOrder(value)?.let { return it }
                }
            }
            is JSONArray -> for (i in 0 until node.length()) findOrder(node.opt(i))?.let { return it }
        }
        return null
    }

    private fun items(order: JSONObject, assets: String): List<Pair<ParsedItem, String?>> {
        val list = order.optJSONArray("items") ?: return emptyList()
        val out = mutableListOf<Pair<ParsedItem, String?>>()
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            val oi = item.optJSONObject("orderItem") ?: continue
            if (oi.optBoolean("return")) continue
            val name = normalizeSpace(item.optString("name"))
            if (name.isEmpty()) continue
            val total = cents(oi.optDouble("itemTotalPrice", Double.NaN)) ?: continue
            val unitPrice = cents(oi.optDouble("unitPrice", Double.NaN))
            val weight = oi.optDouble("weight", Double.NaN)
            val uri = item.optJSONArray("imageUris")?.optJSONObject(0)?.optString("uri")?.ifBlank { null }
            val imageUrl = uri?.let { if (it.startsWith("http")) it else assets.trimEnd('/') + "/" + it.trimStart('/') }
            val parsed = if (!weight.isNaN() && weight > 0) {
                ParsedItem(name, weight, plainNumber(weight), UnitType.KG, unitPrice ?: (total / weight).roundToLong(), total)
            } else {
                val qty = oi.optDouble("quantity", 1.0).takeIf { it > 0 } ?: 1.0
                ParsedItem(name, qty, plainNumber(qty), UnitType.EACH, unitPrice ?: (total / qty).roundToLong(), total)
            }
            out += parsed to imageUrl
        }
        return out
    }

    private fun cents(dollars: Double): Long? = if (dollars.isNaN()) null else (dollars * 100).roundToLong()

    private fun parseDate(text: String): LocalDate? =
        runCatching { OffsetDateTime.parse(text).toLocalDate() }.getOrNull()
            ?: runCatching { LocalDate.parse(text.take(10)) }.getOrNull()

    private companion object {
        const val LIST_PAUSE_MS = 600L
        const val DETAIL_PAUSE_MS = 500L
        const val STUMBLE_CHANCE = 0.25
        const val STUMBLE_BASE_MS = 1_000L
        const val STUMBLE_RANDOM_MS = 5_000L
    }
}
