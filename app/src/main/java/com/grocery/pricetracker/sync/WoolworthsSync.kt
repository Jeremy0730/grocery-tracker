package com.grocery.pricetracker.sync

import com.grocery.pricetracker.R
import com.grocery.pricetracker.str
import com.grocery.pricetracker.domain.ParsedItem
import com.grocery.pricetracker.domain.ReceiptParser
import com.grocery.pricetracker.domain.ReceiptRow
import com.grocery.pricetracker.domain.ReceiptRowParser
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.OffsetDateTime


/**
 * Reads Everyday Rewards e-receipts through the endpoints the website itself uses
 * (unofficial, may change). Runs inside the logged-in page, so it uses the page's own session.
 */
class WoolworthsSync(private val session: WebSession) {

    private val helper = """
        const auth = (() => { try { return JSON.parse(sessionStorage.authStatusData || 'null'); } catch (e) { return null; } })();
        if (!/woolworthsrewards\.com\.au$/.test(location.hostname)) throw new Error('WRONG_SITE');
        if (!auth || !auth.access_token) throw new Error('NOT_LOGGED_IN');
        const clientId = window.__wrClientId || '8h41mMOiDULmlLT28xKSv5ITpp3XBRvH';
        const bases = [window.__wrWorkingBase, window.__wrBase, 'https://api.woolworthsrewards.com.au', 'https://apigee-prod.api-wr.com']
          .filter((b, i, a) => b && a.indexOf(b) === i);
        const wr = async (method, path, body) => {
          let lastError = null;
          for (const base of bases) {
            try {
              const r = await fetch(base + path, {
                method,
                headers: {
                  'Authorization': 'Bearer ' + auth.access_token,
                  'client_id': clientId,
                  'api-version': '2',
                  'Content-Type': 'application/json;charset=UTF-8',
                  'Accept': 'application/json',
                },
                body: body ? JSON.stringify(body) : undefined,
              });
              const text = await r.text();
              if (r.status === 401 || r.status === 403) throw new Error('NOT_LOGGED_IN');
              if (!r.ok) { lastError = new Error('HTTP ' + r.status + ' ' + text.slice(0, 160)); continue; }
              window.__wrWorkingBase = base;
              return text;
            } catch (e) {
              if (String(e.message) === 'NOT_LOGGED_IN') throw e;
              lastError = e;
            }
          }
          throw lastError || new Error('请求失败');
        };
    """.trimIndent()

    suspend fun isLoggedIn(): Boolean = runCatching {
        session.eval("$helper\nreturn 'ok';", 10_000) == "ok"
    }.getOrDefault(false)

    suspend fun sync(
        known: Set<String>,
        maxReceipts: Int = 500,
        progress: (String) -> Unit,
        onReceipt: suspend (SyncedReceipt) -> Unit,
    ): Int {
        val entries = mutableListOf<JSONObject>()
        val seen = mutableSetOf<String>()
        for (page in 1..30) {
            progress(str(R.string.sync_read_receipt_page, page))
            val text = call("return await wr('GET', '/wx/v1/rewards/member/ereceipts/transactions/list?page=$page');")
            val found = mutableListOf<JSONObject>()
            collectObjectsWithKey(JSONObject(text), "receiptKey", found)
            val fresh = found.filter { seen.add(it.optString("receiptKey")) }
            if (fresh.isEmpty()) break
            entries += fresh.filter { "WW:" + it.optString("receiptKey") !in known }
            if (fresh.all { "WW:" + it.optString("receiptKey") in known }) break
            if (entries.size >= maxReceipts) break
            politePause(2000, 2000)
        }
        val todo = entries.take(maxReceipts)
        for ((index, entry) in todo.withIndex()) {
            politePause(3000, 3000)
            val key = entry.optString("receiptKey")
            progress(str(R.string.sync_read_receipt, index + 1, todo.size))
            val text = call(
                "return await wr('POST', '/wx/v1/rewards/member/ereceipts/transactions/details', {receiptKey: ${JSONObject.quote(key)}});",
            )
            val details = JSONObject(text)
            onReceipt(SyncedReceipt(
                externalId = "WW:$key",
                date = findDate(entry) ?: findDate(details),
                storeName = findStore(entry) ?: findStore(details),
                items = ReceiptRowParser.parse(itemRows(details)),
                receiptTotalCents = findTotal(entry),
            ))
        }
        return todo.size
    }

    private suspend fun call(body: String): String {
        try {
            return session.eval("$helper\n$body")
        } catch (e: IllegalStateException) {
            if (e.message == "NOT_LOGGED_IN") throw NotLoggedInException()
            if (e.message == "WRONG_SITE") throw IllegalStateException(str(R.string.sync_stay_on_site, "Everyday Rewards"))
            throw e
        }
    }

    private fun itemRows(details: JSONObject): List<ReceiptRow> {
        // Prefer the receipt's item section; fall back to every description/amount pair.
        val sections = mutableListOf<JSONObject>()
        collectObjects(details) { it.optString("__typename").contains("Items", ignoreCase = true) && it.has("items") }
            .let(sections::addAll)
        val rows = mutableListOf<ReceiptRow>()
        val sources = if (sections.isNotEmpty()) sections else listOf(details)
        for (source in sources) {
            collectObjects(source) { it.has("description") && it.opt("description") is String }.forEach {
                rows += ReceiptRow(it.optString("description"), it.optString("amount", ""))
            }
        }
        return rows
    }

    private fun findDate(obj: JSONObject): LocalDate? {
        var found: LocalDate? = null
        walk(obj) { key, value ->
            if (found == null && value is String && key.contains("date", ignoreCase = true)) {
                found = parseDate(value)
            }
        }
        return found
    }

    private fun parseDate(value: String): LocalDate? {
        runCatching { return OffsetDateTime.parse(value).toLocalDate() }
        Regex("^(\\d{4})-(\\d{2})-(\\d{2})").find(value)?.let { m ->
            return runCatching { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull()
        }
        return ReceiptParser.detectDate(value)
    }

    private fun findStore(obj: JSONObject): String? {
        var found: String? = null
        walk(obj) { key, value ->
            if (found == null && value is String && value.isNotBlank() &&
                (key.equals("storeName", true) || key.equals("origin", true) || key.equals("banner", true) ||
                    key.equals("division", true) || key.equals("partner", true))
            ) {
                found = value
            }
        }
        return found
    }

    private fun findTotal(obj: JSONObject): Long? {
        var found: Long? = null
        walk(obj) { key, value ->
            if (found == null && (key.equals("total", true) || key.equals("amount", true) ||
                    key.equals("transactionAmount", true) || key.equals("totalAmount", true))
            ) {
                found = com.grocery.pricetracker.domain.Money.parse(value.toString())
            }
        }
        return found
    }

    private fun collectObjectsWithKey(node: Any?, key: String, out: MutableList<JSONObject>) {
        collectObjects(node) { it.has(key) }.let(out::addAll)
    }

    private fun collectObjects(node: Any?, predicate: (JSONObject) -> Boolean): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        fun visit(n: Any?) {
            when (n) {
                is JSONObject -> {
                    if (predicate(n)) out += n
                    n.keys().forEach { visit(n.opt(it)) }
                }
                is JSONArray -> for (i in 0 until n.length()) visit(n.opt(i))
            }
        }
        visit(node)
        return out
    }

    private fun walk(node: Any?, visit: (String, Any?) -> Unit) {
        when (node) {
            is JSONObject -> node.keys().forEach { k ->
                val v = node.opt(k)
                visit(k, v)
                walk(v, visit)
            }
            is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i), visit)
        }
    }
}
