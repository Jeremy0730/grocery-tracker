package com.grocery.pricetracker

import android.content.Context
import androidx.annotation.StringRes

/** Application context for looking up translated text outside Compose (services, view models, errors). */
object AppText {
    lateinit var context: Context
}

/** A translated string in the app's current language. */
fun str(@StringRes id: Int, vararg args: Any): String = AppText.context.getString(id, *args)
