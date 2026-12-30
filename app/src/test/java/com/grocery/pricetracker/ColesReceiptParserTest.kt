package com.grocery.pricetracker

import com.grocery.pricetracker.domain.ColesReceiptParser
import com.grocery.pricetracker.model.Store
import com.grocery.pricetracker.model.UnitType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.util.zip.Deflater

class ColesReceiptParserTest {

    @Test
    fun parsesPlainTextColesEReceiptWithWeightAndMultiQty() {
        val sample = """
            Coles Casuarina
            TAX INVOICE ABN 45 004 189 708
            Receipt No: 4481-99201
            Date: 24/12/2026 14:32
            COLES FULL CREAM MILK 2L   $3.10
            COCOBELLA COCONUT WATER 1L
            2 x $3.50   $7.00
            BANANAS CAVENDISH
            0.650 kg @ $4.90/kg   $3.19
            YOU SAVED $2.50
            TOTAL for 4 items   $13.29
            EFTPOS   $13.29
            Flybuys Points Earned: 13
        """.trimIndent()

        val parsed = ColesReceiptParser.parseText(sample)
        assertEquals(Store.COLES, parsed.store)
        assertEquals("COLES:448199201", parsed.externalId)
        assertEquals("Casuarina", parsed.storeName)
        assertEquals(LocalDate.of(2026, 12, 24), parsed.date)
        assertEquals(14 * 60 + 32, parsed.timeMinutes)
        assertEquals(1329L, parsed.totalCents)
        assertEquals(3, parsed.items.size)

        assertEquals("COLES FULL CREAM MILK 2L", parsed.items[0].name)
        assertEquals(310L, parsed.items[0].lineTotalCents)

        assertEquals("COCOBELLA COCONUT WATER 1L", parsed.items[1].name)
        assertEquals(2.0, parsed.items[1].quantity, 0.001)
        assertEquals(350L, parsed.items[1].unitPriceCents)
        assertEquals(700L, parsed.items[1].lineTotalCents)

        assertEquals("BANANAS CAVENDISH", parsed.items[2].name)
        assertEquals(UnitType.KG, parsed.items[2].unitType)
        assertEquals(0.650, parsed.items[2].quantity, 0.001)
        assertEquals(490L, parsed.items[2].unitPriceCents)
        assertEquals(319L, parsed.items[2].lineTotalCents)
    }

    @Test
    fun parsesHtmlColesEReceipt() {
        val html = """
            <html><body>
              <h2>Coles Darwin</h2>
              <p>Transaction ID: TX99001122</p>
              <p>18 Dec 2026 09:15 AM</p>
              <table>
                <tr><td>Rice Bran Oil 2L</td><td>&#36;9.50</td></tr>
                <tr><td>Firm Tofu 300g &amp; Herbs</td><td>$4.20</td></tr>
                <tr><td>Total</td><td>$13.70</td></tr>
              </table>
            </body></html>
        """.trimIndent()

        val parsed = ColesReceiptParser.parseText(html)
        assertEquals(Store.COLES, parsed.store)
        assertEquals("COLES:TX99001122", parsed.externalId)
        assertEquals("Darwin", parsed.storeName)
        assertEquals(LocalDate.of(2026, 12, 18), parsed.date)
        assertEquals(9 * 60 + 15, parsed.timeMinutes)
        assertEquals(2, parsed.items.size)
        assertEquals("Rice Bran Oil 2L", parsed.items[0].name)
        assertEquals(950L, parsed.items[0].lineTotalCents)
        assertEquals("Firm Tofu 300g & Herbs", parsed.items[1].name)
        assertEquals(420L, parsed.items[1].lineTotalCents)
    }

    @Test
    fun parsesMultipartEmlWithQuotedPrintable() {
        val eml = """
            From: Coles eReceipt <receipts@coles.com.au>
            Subject: Your Coles eReceipt
            Date: Thu, 24 Dec 2026 14:35:00 +0930
            MIME-Version: 1.0
            Content-Type: multipart/alternative; boundary="b123"

            --b123
            Content-Type: text/plain; charset="utf-8"
            Content-Transfer-Encoding: quoted-printable

            Coles Palmerston
            Docket No: 77112233
            2 x Greek Yoghurt 1kg =2411.00
            Olive Oil 750ml =2412.50
            TOTAL =2423.50
            --b123--
        """.trimIndent()

        val parsed = ColesReceiptParser.parseEml(eml)
        assertEquals("COLES:77112233", parsed.externalId)
        assertEquals("Palmerston", parsed.storeName)
        assertEquals(LocalDate.of(2026, 12, 24), parsed.date)
        assertEquals(2, parsed.items.size)
        assertEquals(2.0, parsed.items[0].quantity, 0.001)
        assertEquals(1100L, parsed.items[0].lineTotalCents)
        assertEquals(1250L, parsed.items[1].lineTotalCents)
    }

    @Test
    fun extractsTextFromFlateCompressedPdfReceipt() {
        val contentStream = """
            BT
            (Coles Casuarina) Tj T*
            (Receipt No: PDF554433) Tj T*
            (25/12/2026 10:05) Tj T*
            (Cocobella Coconut Water 1L $3.00) Tj T*
            (TOTAL $3.00) Tj
            ET
        """.trimIndent().toByteArray(StandardCharsets.ISO_8859_1)

        val deflater = Deflater()
        deflater.setInput(contentStream)
        deflater.finish()
        val compressed = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            compressed.write(buf, 0, n)
        }
        deflater.end()

        val pdf = ByteArrayOutputStream()
        pdf.write("%PDF-1.4\n1 0 obj << /Filter /FlateDecode >>\nstream\n".toByteArray(StandardCharsets.ISO_8859_1))
        pdf.write(compressed.toByteArray())
        pdf.write("\nendstream\nendobj\n%%EOF".toByteArray(StandardCharsets.ISO_8859_1))

        val parsed = ColesReceiptParser.parsePdfBytes(pdf.toByteArray())
        assertEquals("COLES:PDF554433", parsed.externalId)
        assertNotNull(parsed.date)
        assertEquals(LocalDate.of(2026, 12, 25), parsed.date)
        assertTrue(parsed.items.size == 1)
        assertEquals(300L, parsed.items[0].lineTotalCents)
    }
}
