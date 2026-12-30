package com.grocery.pricetracker

import com.grocery.pricetracker.sync.ImageBytes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageBytesTest {
    @Test
    fun rejectsHtmlAndJsonBodies() {
        assertTrue(ImageBytes.looksLikeText("<html>blocked".toByteArray()))
        assertTrue(ImageBytes.looksLikeText("""{"error":true}""".toByteArray()))
        assertFalse(ImageBytes.looksLikeText(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x00)))
    }

    @Test
    fun recognisesJpegPngGifAndWebpHeaders() {
        assertTrue(ImageBytes.isDirectImage(jpeg()))
        assertTrue(ImageBytes.isDirectImage(png()))
        assertTrue(ImageBytes.isDirectImage("GIF89a......".toByteArray()))
        assertTrue(ImageBytes.isDirectImage(webp()))
        assertFalse(ImageBytes.isDirectImage("not-an-image".toByteArray()))
    }

    private fun jpeg() = ByteArray(12).also {
        it[0] = 0xFF.toByte()
        it[1] = 0xD8.toByte()
    }

    private fun png() = ByteArray(12).also {
        it[0] = 0x89.toByte()
        it[1] = 0x50
        it[2] = 0x4E
        it[3] = 0x47
    }

    private fun webp() = ByteArray(12).also {
        "RIFF".toByteArray().copyInto(it)
        "WEBP".toByteArray().copyInto(it, 8)
    }
}
