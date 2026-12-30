package com.grocery.pricetracker.sync

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.view.View
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Runs scripts inside the store's own web page (where the user is logged in) and receives
 * results through an origin-restricted message channel. Also records JSON the page loads
 * whose URL looks like orders/receipts, so parsers can be written against real data.
 */
class WebSession(private val context: Context, val webView: WebView, private val folder: String) {
    private val pending = ConcurrentHashMap<String, CompletableDeferred<Result<String>>>()
    var capturedCount = 0
        private set
    var onCapture: ((Int) -> Unit)? = null

    val captureDir: File get() = File(context.filesDir, "sync/$folder").apply { mkdirs() }

    @SuppressLint("SetJavaScriptEnabled", "RequiresFeature")
    fun install() {
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.userAgentString = webView.settings.userAgentString.replace("; wv", "")
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(webView, "GroceryBridge", ALLOWED_ORIGINS) { _, message, _, _, _ ->
                handle(message.data ?: return@addWebMessageListener)
            }
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(webView, HOOK_SCRIPT, ALLOWED_ORIGINS)
        }
    }

    /** For WebViews without document-start support: call from onPageFinished. */
    fun injectLate() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            webView.evaluateJavascript(HOOK_SCRIPT, null)
        }
    }

    private fun handle(data: String) {
        val msg = runCatching { JSONObject(data) }.getOrNull() ?: return
        when (msg.optString("t")) {
            "res" -> {
                val deferred = pending.remove(msg.optString("id")) ?: return
                if (msg.optBoolean("ok")) {
                    deferred.complete(Result.success(msg.optString("value")))
                } else {
                    deferred.complete(Result.failure(IllegalStateException(msg.optString("error"))))
                }
            }
            "cap" -> {
                val url = msg.optString("url")
                val body = msg.optString("body")
                val name = System.currentTimeMillis().toString() + "_" +
                    url.substringBefore('?').substringAfter("://").replace(Regex("[^A-Za-z0-9]+"), "_").takeLast(80)
                runCatching {
                    File(captureDir, "$name.json").writeText("// $url\n$body")
                    val files = captureDir.listFiles()?.sortedBy { it.name } ?: emptyList()
                    files.dropLast(300).forEach { it.delete() }
                }
                capturedCount++
                onCapture?.invoke(capturedCount)
            }
        }
    }

    /** Runs [body] (an async JS function body that returns a string) in the page. Main thread only. */
    suspend fun eval(body: String, timeoutMs: Long = 60_000): String {
        val id = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<Result<String>>()
        pending[id] = deferred
        val script = """
            (async () => {
              const post = (o) => GroceryBridge.postMessage(JSON.stringify(o));
              try {
                const value = await (async () => { $body })();
                post({t: 'res', id: '$id', ok: true, value: value == null ? '' : String(value)});
              } catch (e) {
                post({t: 'res', id: '$id', ok: false, error: String((e && e.message) || e)});
              }
            })();
        """.trimIndent()
        webView.evaluateJavascript(script, null)
        return try {
            withTimeout(timeoutMs) { deferred.await() }.getOrThrow()
        } finally {
            pending.remove(id)
        }
    }

    companion object {
        val ALLOWED_ORIGINS = setOf(
            "https://www.woolworthsrewards.com.au",
            "https://*.woolworthsrewards.com.au",
            "https://www.woolworths.com.au",
            "https://*.woolworths.com.au",
            "https://www.coles.com.au",
            "https://*.coles.com.au",
        )

        /** Persists WebView session cookies to disk immediately. */
        fun flushCookies() {
            runCatching { CookieManager.getInstance().flush() }
        }

        /** Enables Android system Autofill (Google Password Manager, Samsung Pass, 1Password) on a login WebView. */
        fun enableAutofill(webView: WebView) {
            webView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
            webView.isFocusable = true
            webView.isFocusableInTouchMode = true
        }

        fun clearLogin() {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            WebStorage.getInstance().deleteAllData()
        }

        /** Records order-like JSON responses and the client_id header the site's own API calls use. */
        private val HOOK_SCRIPT = """
            (function () {
              if (window.__groceryHooked || typeof GroceryBridge === 'undefined') return;
              window.__groceryHooked = true;
              const KEYS = /order|receipt|purchase|transaction|activity|history|graphql/i;
              const report = (url, text) => {
                try {
                  if (KEYS.test(url) && !/fullstory|onetrust/i.test(url) && text && text.length < 4000000 && /^\s*[\[{]/.test(text)) {
                    GroceryBridge.postMessage(JSON.stringify({t: 'cap', url: String(url), body: text}));
                  }
                } catch (e) {}
              };
              const note = (url, clientId) => {
                try {
                  if (clientId && /\/wx\//.test(url)) {
                    window.__wrClientId = clientId;
                    window.__wrBase = new URL(url, location.href).origin;
                  }
                } catch (e) {}
              };
              const origFetch = window.fetch;
              window.fetch = async function (input, init) {
                const url = typeof input === 'string' ? input : (input && input.url) || '';
                try {
                  const src = (init && init.headers) || (input && input.headers);
                  let cid = null;
                  if (src) {
                    if (typeof Headers !== 'undefined' && src instanceof Headers) cid = src.get('client_id');
                    else Object.keys(src).forEach((k) => { if (k.toLowerCase() === 'client_id') cid = src[k]; });
                  }
                  note(url, cid);
                  if (/\/api\/bff\//.test(url) && src) {
                    const keep = {};
                    const add = (k, v) => { if (!/^(content-type|accept|content-length)$/i.test(k)) keep[k] = v; };
                    if (typeof Headers !== 'undefined' && src instanceof Headers) src.forEach((v, k) => add(k, v));
                    else Object.keys(src).forEach((k) => add(k, src[k]));
                    if (Object.keys(keep).length) window.__bffHeaders = keep;
                  }
                } catch (e) {}
                const res = await origFetch.apply(this, arguments);
                try { res.clone().text().then((t) => report(url, t)).catch(() => {}); } catch (e) {}
                return res;
              };
              const open = XMLHttpRequest.prototype.open;
              const setHeader = XMLHttpRequest.prototype.setRequestHeader;
              const send = XMLHttpRequest.prototype.send;
              XMLHttpRequest.prototype.open = function (m, u) { this.__u = u; return open.apply(this, arguments); };
              XMLHttpRequest.prototype.setRequestHeader = function (k, v) {
                if (String(k).toLowerCase() === 'client_id') note(this.__u || '', v);
                return setHeader.apply(this, arguments);
              };
              // Pages that render orders on the server: keep the embedded data and the visible text.
              const PAGE_KEYS = /order|receipt|purchase|transaction|activity|history|account/i;
              const snapshot = () => {
                try {
                  if (!PAGE_KEYS.test(location.href) || !document.body) return;
                  const next = document.getElementById('__NEXT_DATA__');
                  if (next && next.textContent) report(location.href + '#next_data_order', next.textContent);
                  report(location.href + '#page_text_order', JSON.stringify({url: location.href, title: document.title, text: document.body.innerText}));
                } catch (e) {}
              };
              const later = () => { setTimeout(snapshot, 2500); setTimeout(snapshot, 6000); };
              window.addEventListener('load', later);
              window.addEventListener('popstate', later);
              const push = history.pushState;
              history.pushState = function () { const r = push.apply(this, arguments); later(); return r; };
              const replace = history.replaceState;
              history.replaceState = function () { const r = replace.apply(this, arguments); later(); return r; };
              XMLHttpRequest.prototype.send = function () {
                this.addEventListener('load', () => {
                  try {
                    if (this.responseType === '' || this.responseType === 'text') report(this.__u || '', this.responseText);
                    else if (this.responseType === 'json') report(this.__u || '', JSON.stringify(this.response));
                  } catch (e) {}
                });
                return send.apply(this, arguments);
              };
            })();
        """.trimIndent()
    }
}

