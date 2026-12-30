package com.grocery.pricetracker.radar

import android.content.Context
import android.webkit.CookieManager

/**
 * Persists the user's preferred Coles local store ID (e.g. "0404" for Coles Casuarina)
 * and the last store ID actually used during radar price capture.
 */
object ColesStorePrefs {
    private const val PREFS = "coles_store_prefs"
    private const val KEY_USER_STORE_ID = "user_store_id"
    private const val KEY_LAST_ACTIVE_ID = "last_active_store_id"
    private const val KEY_USED_DEFAULT = "used_default_fallback"

    const val DEFAULT_COLES_STORE = "7674"
    const val STORE_CODE_DEFAULT = "default"

    data class StoreState(
        val configuredStoreId: String?,
        val lastActiveStoreId: String?,
        val usedDefaultFallback: Boolean,
    )

    fun load(context: Context): StoreState {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return StoreState(
            configuredStoreId = p.getString(KEY_USER_STORE_ID, null)?.ifBlank { null },
            lastActiveStoreId = p.getString(KEY_LAST_ACTIVE_ID, null)?.ifBlank { null },
            usedDefaultFallback = p.getBoolean(KEY_USED_DEFAULT, false),
        )
    }

    fun setConfiguredStoreId(context: Context, raw: String?) {
        val norm = normalizeStoreId(raw)
        val ed = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (norm == null) ed.remove(KEY_USER_STORE_ID) else ed.putString(KEY_USER_STORE_ID, norm)
        ed.apply()
        if (norm != null) {
            applyStoreCookie(norm)
        }
    }

    fun recordLastCapture(context: Context, storeId: String?, usedDefaultFallback: Boolean) {
        val norm = normalizeStoreId(storeId)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LAST_ACTIVE_ID, norm)
            .putBoolean(KEY_USED_DEFAULT, usedDefaultFallback)
            .apply()
    }

    /** Normalizes "404", "0404", "0404CC0404" -> "0404"; returns null if invalid. */
    fun normalizeStoreId(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val m = Regex("""^0*(\d{1,5})""").find(raw.trim()) ?: return null
        val num = m.groupValues[1].toIntOrNull() ?: return null
        if (num <= 0) return null
        return num.toString().padStart(4, '0')
    }

    /** Extracts a normalized 4-digit store ID from a Cookie header containing fulfillmentStoreId. */
    fun parseStoreIdFromCookie(cookieHeader: String?): String? {
        if (cookieHeader.isNullOrBlank()) return null
        for (part in cookieHeader.split(';')) {
            val idx = part.indexOf('=')
            if (idx <= 0) continue
            val name = part.substring(0, idx).trim()
            val value = part.substring(idx + 1).trim()
            if (name.equals("fulfillmentStoreId", ignoreCase = true) && value.isNotEmpty()) {
                normalizeStoreId(value)?.let { return it }
            }
        }
        return null
    }

    fun detectFromWebViewCookies(): String? {
        val raw = runCatching {
            CookieManager.getInstance().getCookie("https://www.coles.com.au")
        }.getOrNull()
        return parseStoreIdFromCookie(raw)
    }

    fun applyStoreCookie(storeId: String) {
        val norm = normalizeStoreId(storeId) ?: return
        runCatching {
            val cm = CookieManager.getInstance()
            cm.setCookie(
                "https://www.coles.com.au",
                "fulfillmentStoreId=$norm; Path=/; Domain=.coles.com.au; Secure",
            )
            cm.flush()
        }
    }
}
