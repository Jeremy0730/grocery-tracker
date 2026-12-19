package com.grocery.pricetracker.sync

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import java.io.File
import java.nio.ByteBuffer

/** Product photos kept inside the app (files/product_images). */
object ImageStore {
    private const val MAX_SIDE = 600

    fun dir(context: Context): File = File(context.filesDir, "product_images").apply { mkdirs() }

    /** Decodes, shrinks to at most 600 px and saves as JPEG. Keeps a JPEG, PNG, WebP or GIF if it cannot be re-encoded. */
    fun save(bytes: ByteArray, target: File): Boolean {
        if (bytes.size < 800 || ImageBytes.looksLikeText(bytes)) return false
        decode(bytes)?.let { bitmap ->
            target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            bitmap.recycle()
            return target.length() >= 800
        }
        if (!ImageBytes.isDirectImage(bytes)) return false
        target.writeBytes(bytes)
        return target.length() >= 800
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?.let { return it }
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { return it }
        return decodeModern(bytes)
    }

    /** AVIF and other formats BitmapFactory skips. Available from Android 9. */
    private fun decodeModern(bytes: ByteArray): Bitmap? {
        if (Build.VERSION.SDK_INT < 28) return null
        return try {
            val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val widest = maxOf(info.size.width, info.size.height)
                if (widest > MAX_SIDE) {
                    val scale = MAX_SIDE.toDouble() / widest
                    decoder.setTargetSize(
                        (info.size.width * scale).toInt().coerceAtLeast(1),
                        (info.size.height * scale).toInt().coerceAtLeast(1),
                    )
                }
            }
        } catch (_: Exception) {
            null
        }
    }
}
