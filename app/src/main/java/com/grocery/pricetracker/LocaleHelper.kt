package com.grocery.pricetracker

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList

/**
 * In-app language (Android 13+ per-app language, also shown in system settings).
 * Older Android versions follow the system language.
 */
object LocaleHelper {
    const val SYSTEM = "system"
    val supported get() = Build.VERSION.SDK_INT >= 33

    fun set(ctx: Context, tag: String) {
        if (Build.VERSION.SDK_INT < 33) return
        ctx.getSystemService(LocaleManager::class.java).applicationLocales =
            if (tag == SYSTEM) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
    }

    fun current(ctx: Context): String {
        if (Build.VERSION.SDK_INT < 33) return SYSTEM
        val l = ctx.getSystemService(LocaleManager::class.java).applicationLocales
        if (l.isEmpty) return SYSTEM
        return if (l[0].language == "zh") "zh-CN" else "en"
    }
}
