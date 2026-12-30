package com.grocery.pricetracker.sync

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.grocery.pricetracker.domain.ColesReceiptParser
import com.grocery.pricetracker.ocr.Recognizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * Reads an e-receipt from a content Uri (PDF, .eml, .txt, .html) or shared plain/HTML text.
 * For PDFs, tries pure-Kotlin text stream extraction first and falls back to Android PdfRenderer
 * + ML Kit OCR for image-only / scanned PDF receipts.
 */
object ReceiptFileReader {

    suspend fun parseUri(context: Context, uri: Uri, mimeType: String? = null): ColesReceiptParser.ParsedReceipt =
        withContext(Dispatchers.IO) {
            val resolvedMime = (mimeType ?: context.contentResolver.getType(uri)).orEmpty().lowercase()
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Could not read receipt file")
            val isPdf = resolvedMime.contains("pdf") ||
                uri.toString().lowercase().endsWith(".pdf") ||
                (bytes.size >= 4 && bytes[0] == '%'.code.toByte() && bytes[1] == 'P'.code.toByte() &&
                    bytes[2] == 'D'.code.toByte() && bytes[3] == 'F'.code.toByte())

            if (isPdf) {
                val direct = ColesReceiptParser.parsePdfBytes(bytes)
                if (direct.items.isNotEmpty()) return@withContext direct
                val ocrText = ocrPdf(context, bytes)
                if (ocrText.isNotBlank()) {
                    return@withContext ColesReceiptParser.parseText(ocrText)
                }
                return@withContext direct
            }

            val text = String(bytes, StandardCharsets.UTF_8)
            val isEml = resolvedMime.contains("rfc822") ||
                uri.toString().lowercase().endsWith(".eml") ||
                (text.contains("MIME-Version:", ignoreCase = true) && text.contains("Content-Type:", ignoreCase = true))

            if (isEml) ColesReceiptParser.parseEml(text) else ColesReceiptParser.parseText(text)
        }

    private suspend fun ocrPdf(context: Context, pdfBytes: ByteArray): String {
        val tmp = File.createTempFile("receipt_pdf_", ".pdf", context.cacheDir)
        val out = StringBuilder()
        try {
            tmp.writeBytes(pdfBytes)
            ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val maxPages = renderer.pageCount.coerceAtMost(6)
                    for (i in 0 until maxPages) {
                        renderer.openPage(i).use { page ->
                            val scale = 2
                            val bmp = Bitmap.createBitmap(
                                (page.width * scale).coerceAtLeast(1),
                                (page.height * scale).coerceAtLeast(1),
                                Bitmap.Config.ARGB_8888,
                            )
                            val pageFile = File.createTempFile("receipt_page_$i", ".png", context.cacheDir)
                            try {
                                Canvas(bmp).drawColor(Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                pageFile.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
                                val ocr = Recognizer.readReceipt(context, Uri.fromFile(pageFile))
                                if (ocr.text.isNotBlank()) {
                                    out.append(ocr.text).append('\n')
                                }
                            } finally {
                                bmp.recycle()
                                pageFile.delete()
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {
            // Best-effort fallback
        } finally {
            tmp.delete()
        }
        return out.toString()
    }
}
