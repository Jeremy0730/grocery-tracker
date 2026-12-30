package com.grocery.pricetracker.radar

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.grocery.pricetracker.sync.SyncService

/** Fires the weekly radar snapshot, handles polite backoff retries, and reschedules after boot. */
class RadarAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            ACTION_RUN, Intent.ACTION_BOOT_COMPLETED -> {
                RadarScheduler.scheduleNext(context)
                if (intent.action == ACTION_RUN || RadarScheduler.needsCatchUp(context)) {
                    SyncService.startPrices(context, forceRefreshAll = false)
                }
            }
            ACTION_RETRY -> {
                SyncService.startPrices(context, forceRefreshAll = false)
            }
        }
    }

    companion object {
        const val ACTION_RUN = "com.grocery.pricetracker.radar.RUN"
        const val ACTION_RETRY = "com.grocery.pricetracker.radar.RETRY"
    }
}
