package com.grocery.pricetracker.radar

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.grocery.pricetracker.sync.SyncService

/** Fires the weekly radar snapshot and reschedules the next Wednesday run. */
class RadarAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            ACTION_RUN, Intent.ACTION_BOOT_COMPLETED -> {
                RadarScheduler.scheduleNext(context)
                if (intent.action == ACTION_RUN || RadarScheduler.needsCatchUp(context)) {
                    SyncService.startPrices(context)
                }
            }
        }
    }

    companion object {
        const val ACTION_RUN = "com.grocery.pricetracker.radar.RUN"
    }
}
