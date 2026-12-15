package com.grocery.pricetracker.ocr

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.grocery.pricetracker.domain.LayoutParser
import com.grocery.pricetracker.domain.OcrBox
import com.grocery.pricetracker.domain.OcrLine
import com.grocery.pricetracker.domain.OcrPage
import com.grocery.pricetracker.domain.ParsedItem
import com.grocery.pricetracker.domain.ReceiptParser
import com.grocery.pricetracker.domain.mergeOcrRows
import kotlinx.coroutines.tasks.await

data class PageResult(val items: List<ParsedItem>, val text: String)

object Recognizer {
    private val textClient by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    val barcodeOptions: BarcodeScannerOptions = BarcodeScannerOptions.Builder()
        .setBarcodeFormats(
            Barcode.FORMAT_EAN_13,
            Barcode.FORMAT_EAN_8,
            Barcode.FORMAT_UPC_A,
            Barcode.FORMAT_UPC_E,
            Barcode.FORMAT_CODE_128,
            Barcode.FORMAT_CODE_39,
            Barcode.FORMAT_ITF,
        )
        .build()

    suspend fun readReceipt(context: Context, uri: Uri): PageResult {
        val image = InputImage.fromFilePath(context, uri)
        val result = textClient.process(image).await()
        val boxes = mutableListOf<OcrBox>()
        for (block in result.textBlocks) {
            for (line in block.lines) {
                val box = line.boundingBox ?: continue
                val elements = line.elements
                val last = elements.lastOrNull()
                val lastBox = last?.boundingBox
                val prevBox = if (elements.size > 1) elements[elements.size - 2].boundingBox else null
                if (last != null && lastBox != null && prevBox != null &&
                    LayoutParser.isPriceText(last.text) &&
                    lastBox.left - prevBox.right > lastBox.height() * 1.5
                ) {
                    val rest = elements.dropLast(1).joinToString(" ") { it.text }
                    boxes += OcrBox(rest, box.left, box.top, prevBox.right, box.bottom)
                    boxes += OcrBox(last.text, lastBox.left, lastBox.top, lastBox.right, lastBox.bottom)
                } else {
                    boxes += OcrBox(line.text, box.left, box.top, box.right, box.bottom)
                }
            }
        }
        val page = OcrPage(image.width, image.height, boxes)
        val items = LayoutParser.parse(page)?.takeIf { it.isNotEmpty() }
            ?: ReceiptParser.parse(
                mergeOcrRows(boxes.map { OcrLine(it.text, it.top, it.left, it.height) }),
            )
        return PageResult(items, result.text)
    }

    /** One camera frame. [onLines] receives each recognized line, then [onDone] runs. */
    fun recognizeLines(image: InputImage, onLines: (List<String>) -> Unit, onDone: () -> Unit) {
        textClient.process(image)
            .addOnSuccessListener { result ->
                onLines(result.textBlocks.flatMap { block -> block.lines }.map { it.text })
            }
            .addOnFailureListener { onLines(emptyList()) }
            .addOnCompleteListener { onDone() }
    }

    suspend fun readBarcode(context: Context, uri: Uri): String? {
        val image = InputImage.fromFilePath(context, uri)
        val scanner = BarcodeScanning.getClient(barcodeOptions)
        return try {
            scanner.process(image).await().firstNotNullOfOrNull { it.rawValue?.takeIf(String::isNotBlank) }
        } finally {
            scanner.close()
        }
    }
}
