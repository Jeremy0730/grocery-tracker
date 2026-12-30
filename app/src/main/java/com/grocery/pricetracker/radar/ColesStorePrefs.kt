package com.grocery.pricetracker.radar

import android.content.Context
import android.webkit.CookieManager
import com.grocery.pricetracker.domain.ColesStores

/**
 * Persists the user's configured Coles store IDs (empty = auto-detect from receipts + WebView)
 * and the list of stores actually scanned in the last radar capture.
 */
object ColesStorePrefs {
    private const val PREFS = "coles_store_prefs"
    private const val KEY_USER_STORE_ID = "user_store_id"
    private const val KEY_USER_STORE_IDS = "user_store_ids"
    private const val KEY_LAST_ACTIVE_ID = "last_active_store_id"
    private const val KEY_LAST_SCANNED_IDS = "last_scanned_store_ids"
    private const val KEY_USED_DEFAULT = "used_default_fallback"

    const val DEFAULT_COLES_STORE = "7674"
    const val STORE_CODE_DEFAULT = "default"
    const val STORE_CODE_RECEIPT = "receipt"

    data class StoreState(
        val configuredStoreIds: List<String>,
        val lastScannedStoreIds: List<String>,
        val usedDefaultFallback: Boolean,
    ) {
        val configuredStoreId: String? get() = configuredStoreIds.firstOrNull()
        val lastActiveStoreId: String? get() = lastScannedStoreIds.firstOrNull()
    }

    fun load(context: Context): StoreState {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val rawList = p.getString(KEY_USER_STORE_IDS, null)
            ?: p.getString(KEY_USER_STORE_ID, null)
        val rawLast = p.getString(KEY_LAST_SCANNED_IDS, null)
            ?: p.getString(KEY_LAST_ACTIVE_ID, null)
        return StoreState(
            configuredStoreIds = ColesStores.parseStoreList(rawList),
            lastScannedStoreIds = ColesStores.parseStoreList(rawLast),
            usedDefaultFallback = p.getBoolean(KEY_USED_DEFAULT, false),
        )
    }

    fun setConfiguredStoreIds(context: Context, raw: String?) {
        val ids = ColesStores.parseStoreList(raw)
        val ed = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (ids.isEmpty()) {
            ed.remove(KEY_USER_STORE_IDS)
            ed.remove(KEY_USER_STORE_ID)
        } else {
            val csv = ids.joinToString(",")
            ed.putString(KEY_USER_STORE_IDS, csv)
            ed.putString(KEY_USER_STORE_ID, ids.first())
        }
        ed.apply()
    }

    fun recordLastCapture(context: Context, storeIds: List<String>, usedDefaultFallback: Boolean) {
        val clean = storeIds.mapNotNull { normalizeStoreId(it) }.distinct()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LAST_SCANNED_IDS, clean.joinToString(","))
            .putString(KEY_LAST_ACTIVE_ID, clean.firstOrNull())
            .putBoolean(KEY_USED_DEFAULT, usedDefaultFallback)
            .apply()
    }

    fun normalizeStoreId(raw: String?): String? = ColesStores.normalizeId(raw)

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

    fun parseCookieValue(cookieHeader: String?, targetName: String): String? {
        if (cookieHeader.isNullOrBlank()) return null
        for (part in cookieHeader.split(';')) {
            val idx = part.indexOf('=')
            if (idx <= 0) continue
            val name = part.substring(0, idx).trim()
            val value = part.substring(idx + 1).trim()
            if (name.equals(targetName, ignoreCase = true) && value.isNotEmpty()) {
                return value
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

    fun detectShoppingMethodFromCookies(): String? {
        val raw = runCatching {
            CookieManager.getInstance().getCookie("https://www.coles.com.au")
        }.getOrNull()
        return parseCookieValue(raw, "shopping-method")
    }

    /**
     * Switches the active Coles store and shopping method (default "inStore" so Coles returns
     * each store's actual in-store shelf price rather than regional Click & Collect pricing).
     * Clears duplicate .coles.com.au domain cookies so only one clean host-only cookie is sent.
     */
    fun applyStoreCookie(storeId: String, shoppingMethod: String = "inStore") {
        val norm = normalizeStoreId(storeId) ?: return
        runCatching {
            val cm = CookieManager.getInstance()
            cm.setCookie(
                "https://www.coles.com.au",
                "fulfillmentStoreId=; Path=/; Domain=.coles.com.au; Max-Age=0; Secure",
            )
            cm.setCookie(
                "https://www.coles.com.au",
                "shopping-method=; Path=/; Domain=.coles.com.au; Max-Age=0; Secure",
            )
            cm.setCookie(
                "https://www.coles.com.au",
                "fulfillmentStoreId=$norm; Path=/; Secure",
            )
            if (shoppingMethod.isNotBlank()) {
                cm.setCookie(
                    "https://www.coles.com.au",
                    "shopping-method=$shoppingMethod; Path=/; Secure",
                )
            }
            cm.flush()
        }
    }

    fun restoreCookies(storeId: String?, shoppingMethod: String?) {
        val norm = normalizeStoreId(storeId)
        runCatching {
            val cm = CookieManager.getInstance()
            cm.setCookie(
                "https://www.coles.com.au",
                "fulfillmentStoreId=; Path=/; Domain=.coles.com.au; Max-Age=0; Secure",
            )
            cm.setCookie(
                "https://www.coles.com.au",
                "shopping-method=; Path=/; Domain=.coles.com.au; Max-Age=0; Secure",
            )
            if (norm != null) {
                cm.setCookie("https://www.coles.com.au", "fulfillmentStoreId=$norm; Path=/; Secure")
            }
            if (!shoppingMethod.isNullOrBlank()) {
                cm.setCookie("https://www.coles.com.au", "shopping-method=$shoppingMethod; Path=/; Secure")
            }
            cm.flush()
        }
    }
}
