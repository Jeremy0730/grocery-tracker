package com.grocery.pricetracker.ui

import android.content.Context
import com.grocery.pricetracker.sync.ImageStore
import java.io.File

/** Deletes a picture only if it lives in the app's own image folder. */
fun deleteOwnImage(context: Context, path: String?) {
    if (path.isNullOrBlank()) return
    val file = File(path)
    if (file.parentFile?.canonicalPath == ImageStore.dir(context).canonicalPath) file.delete()
}
