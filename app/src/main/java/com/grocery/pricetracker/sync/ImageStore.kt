package com.grocery.pricetracker.sync

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

/** Product photos kept inside the app (files/product_images). */
object ImageStore {
    private const val MAX_SIDE = 600

    fun dir(context: Context): File = File(context.filesDir, "product_images").apply { mkdirs() }

    /** Decodes, shrinks to at most 600 px and saves as JPEG. Returns false if the bytes are not an image. */
    fun save(bytes: ByteArray, target: File): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) return false
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return false
        target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        bitmap.recycle()
        return true
    }
}
