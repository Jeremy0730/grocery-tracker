package com.grocery.pricetracker.ui

import android.content.Context

/** Records that this version of the first-launch terms was accepted on this device. */
object TermsAcceptance {
    /** Bump when the terms change enough that the user should be asked again. */
    const val VERSION = 2

    private fun prefs(context: Context) = context.getSharedPreferences("terms", Context.MODE_PRIVATE)

    fun isAccepted(context: Context): Boolean = prefs(context).getInt("accepted_version", 0) >= VERSION

    fun accept(context: Context) {
        prefs(context).edit().putInt("accepted_version", VERSION).apply()
    }
}
