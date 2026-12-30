package com.grocery.pricetracker.sync

import android.content.Context
import com.grocery.pricetracker.data.Repository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Downloads a Coles product picture and stores it on the product when that product has none. */
object ColesImages {
    data class Fetched(val code: Int, val type: String, val bytes: ByteArray, val error: String)

    suspend fun attachIfMissing(context: Context, repo: Repository, productId: Long, url: String): Boolean {
        val product = repo.getProduct(productId) ?: return false
        if (!product.imagePath.isNullOrBlank()) return false
        val file = File(ImageStore.dir(context), "p${productId}_coles.jpg")
        if (file.length() < 800) {
            val fetched = withContext(Dispatchers.IO) { download(url) }
            val saved = fetched.bytes.size >= 800 && withContext(Dispatchers.IO) { ImageStore.save(fetched.bytes, file) }
            if (!saved) return false
        }
        repo.attachPhotoIfMissing(productId, file.absolutePath, url)
        return true
    }

    fun download(url: String): Fetched {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 20_000
            readTimeout = 20_000
            setRequestProperty("Accept", "image/jpeg,image/png,image/webp,image/*,*/*")
            setRequestProperty("Referer", "https://www.coles.com.au/")
            setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
            )
        }
        return try {
            val code = conn.responseCode
            val type = conn.contentType.orEmpty()
            if (code !in 200..299) Fetched(code, type, ByteArray(0), "")
            else Fetched(code, type, conn.inputStream.use { it.readBytes() }, "")
        } catch (e: Exception) {
            Fetched(0, "", ByteArray(0), e.javaClass.simpleName)
        } finally {
            conn.disconnect()
        }
    }
}
