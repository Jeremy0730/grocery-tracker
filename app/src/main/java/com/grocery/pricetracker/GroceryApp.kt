package com.grocery.pricetracker

import android.app.Application
import android.content.pm.ApplicationInfo
import android.webkit.WebView
import com.grocery.pricetracker.data.AppDatabase
import com.grocery.pricetracker.data.Repository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.io.File

class GroceryApp : Application() {
    val repository: Repository by lazy { Repository(AppDatabase.get(this)) }

    override fun onCreate() {
        super.onCreate()
        AppText.context = this
        com.grocery.pricetracker.ui.ThemePrefs.load(this)
        DatePrefs.load(this)
        // Lets Chrome DevTools inspect the in-app pages, in debug builds only.
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            WebView.setWebContentsDebuggingEnabled(true)
        }
        com.grocery.pricetracker.radar.RadarNotify.ensureChannel(this)
        com.grocery.pricetracker.radar.RadarScheduler.scheduleNext(this)
        CoroutineScope(Dispatchers.IO).launch { applyBundledPhotos() }
        // Catch up a missed Wednesday run when the app opens.
        if (com.grocery.pricetracker.radar.RadarScheduler.needsCatchUp(this)) {
            com.grocery.pricetracker.sync.SyncService.startPrices(this)
        }
    }

    /** One-shot: coles_photos.json lists photos already copied into files/product_images. */
    private suspend fun applyBundledPhotos() {
        val manifest = File(filesDir, "coles_photos.json")
        if (!manifest.exists()) return
        val images = File(filesDir, "product_images")
        val rows = JSONArray(manifest.readText())
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            val file = File(images, row.getString("file"))
            if (!file.exists()) continue
            repository.attachPhotoIfMissing(row.getLong("id"), file.absolutePath, row.optString("url").ifBlank { null })
        }
        manifest.delete()
    }
}
