package com.grocery.pricetracker.domain

import com.grocery.pricetracker.model.Store
import com.grocery.pricetracker.model.UnitType
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.Month
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale
import java.util.zip.Inflater

/**
 * Parses Coles / Flybuys e-receipts from plain text, HTML email bodies, raw RFC 822 .eml files,
 * and standard text-based PDFs. Pure Kotlin so it is fully unit-testable on the JVM.
 */
object ColesReceiptParser {

    data class ParsedLine(
        val name: String,
        val quantity: Double,
        val unitType: UnitType,
        val unitPriceCents: Long,
        val lineTotalCents: Long,
    )

    data class ParsedReceipt(
        val store: Store,
        val externalId: String?,
        val storeName: String?,
        val date: LocalDate?,
        val timeMinutes: Int?,
        val totalCents: Long,
        val items: List<ParsedLine>,
        val extractedText: String,
    )

    fun parseText(text: String, fallbackDate: LocalDate? = null): ParsedReceipt {
        val cleaned = if (looksLikeHtml(text)) htmlToText(text) else normalizeText(text)
        return parseNormalizedText(cleaned, fallbackDate)
    }

    fun parseEml(rawEml: String): ParsedReceipt {
        val parts = extractEmlParts(rawEml)
        val headerDate = parseRfc2822Date(parts.dateHeader)
        // Prefer plain text if it yields items, else HTML, else embedded PDF.
        val candidates = ArrayList<ParsedReceipt>()
        for (plain in parts.plainTexts) {
            candidates += parseNormalizedText(normalizeText(plain), headerDate)
        }
        for (html in parts.htmlTexts) {
            candidates += parseNormalizedText(htmlToText(html), headerDate)
        }
        for (pdf in parts.pdfAttachments) {
            val pdfText = extractPdfText(pdf)
            if (pdfText.isNotBlank()) {
                candidates += parseNormalizedText(normalizeText(pdfText), headerDate)
            }
        }
        val best = candidates.maxByOrNull { it.items.size }
        if (best != null && best.items.isNotEmpty()) {
            return if (best.date != null) best else best.copy(date = headerDate)
        }
        return parseText(rawEml, headerDate)
    }

    fun parsePdfBytes(pdfBytes: ByteArray, fallbackDate: LocalDate? = null): ParsedReceipt {
        val text = extractPdfText(pdfBytes)
        return parseNormalizedText(normalizeText(text), fallbackDate)
    }

    /**
     * Lightweight pure-Kotlin PDF text extractor supporting uncompressed and FlateDecode streams
     * with standard Tj / TJ text-showing operators. When a PDF is image-only (scanned), this
     * returns an empty string so Android can fall back to PdfRenderer + ML Kit OCR.
     */
    fun extractPdfText(pdfBytes: ByteArray): String {
        val latin1 = String(pdfBytes, StandardCharsets.ISO_8859_1)
        val out = StringBuilder()
        var pos = 0
        while (pos < latin1.length) {
            val streamIdx = latin1.indexOf("stream", pos)
            if (streamIdx < 0) break
            val endStreamIdx = latin1.indexOf("endstream", streamIdx + 6)
            if (endStreamIdx < 0) break

            val dictStart = (streamIdx - 512).coerceAtLeast(0)
            val dict = latin1.substring(dictStart, streamIdx)
            val isFlate = dict.contains("/FlateDecode")
            var dataStart = streamIdx + 6
            if (dataStart < latin1.length && latin1[dataStart] == '\r') dataStart++
            if (dataStart < latin1.length && latin1[dataStart] == '\n') dataStart++
            var dataEnd = endStreamIdx
            while (dataEnd > dataStart && (latin1[dataEnd - 1] == '\n' || latin1[dataEnd - 1] == '\r')) {
                dataEnd--
            }

            if (dataEnd > dataStart) {
                val slice = pdfBytes.copyOfRange(dataStart, dataEnd)
                val content = if (isFlate) inflateQuietly(slice) else slice
                if (content != null) {
                    val decoded = String(content, StandardCharsets.ISO_8859_1)
                    if (decoded.contains("BT") || decoded.contains("Tj") || decoded.contains("TJ")) {
                        extractPdfOperators(decoded, out)
                    }
                }
            }
            pos = endStreamIdx + 9
        }
        return out.toString().trim()
    }

    private fun inflateQuietly(compressed: ByteArray): ByteArray? = runCatching {
        val inflater = Inflater()
        try {
            inflater.setInput(compressed)
            val bos = ByteArrayOutputStream(compressed.size * 2)
            val buf = ByteArray(4096)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n <= 0) break
                bos.write(buf, 0, n)
                if (bos.size() > 4 * 1024 * 1024) break
            }
            bos.toByteArray()
        } finally {
            inflater.end()
        }
    }.getOrNull()

    private fun extractPdfOperators(content: String, out: StringBuilder) {
        val tjRegex = Regex("""\(([^()\\]*(?:\\.[^()\\]*)*)\)\s*Tj""")
        val tjArrayRegex = Regex("""\[([^\]]+)\]\s*TJ""")
        val lineSplit = content.split(Regex("""(?:\s|^)(?:T\*|TD|Td|ET)(?:\s|$)"""))
        for (segment in lineSplit) {
            val line = StringBuilder()
            for (m in tjRegex.findAll(segment)) {
                line.append(unescapePdfString(m.groupValues[1]))
            }
            for (m in tjArrayRegex.findAll(segment)) {
                val inner = m.groupValues[1]
                for (sm in Regex("""\(([^()\\]*(?:\\.[^()\\]*)*)\)""").findAll(inner)) {
                    line.append(unescapePdfString(sm.groupValues[1]))
                }
            }
            val text = line.toString().trim()
            if (text.isNotEmpty()) {
                out.append(text).append('\n')
            }
        }
    }

    private fun unescapePdfString(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                i++
                when (val n = s[i]) {
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    '(', ')', '\\' -> sb.append(n)
                    else -> sb.append(n)
                }
            } else {
                sb.append(c)
            }
            i++
        }
        return sb.toString()
    }

    private fun parseNormalizedText(text: String, fallbackDate: LocalDate?): ParsedReceipt {
        val lines = text.lines().map { it.trim().replace(Regex("""\s+"""), " ") }.filter { it.isNotEmpty() }
        val store = detectStore(text)
        val rawId = extractReceiptId(lines)
        val externalId = OrderDedup.normalizeExternalId(store, rawId)
        val storeName = extractStoreName(lines, store)
        val date = extractDate(lines) ?: fallbackDate
        val timeMinutes = extractTimeMinutes(lines)
        val parsedTotal = extractTotalCents(lines)
        val items = extractItems(lines)
        val totalCents = parsedTotal ?: items.sumOf { it.lineTotalCents }
        return ParsedReceipt(
            store = store,
            externalId = externalId,
            storeName = storeName,
            date = date,
            timeMinutes = timeMinutes,
            totalCents = totalCents,
            items = items,
            extractedText = text,
        )
    }

    private fun detectStore(text: String): Store {
        val lower = text.lowercase(Locale.ROOT)
        if ("woolworths" in lower || "everyday rewards" in lower) {
            if ("coles" !in lower && "flybuys" !in lower) return Store.WOOLWORTHS
        }
        return Store.COLES
    }

    private fun extractReceiptId(lines: List<String>): String? {
        val patterns = listOf(
            Regex("""(?i)(?:receipt|docket|transaction|order|invoice)\s*(?:no\.?|number|id|#)\s*[:#-]?\s*([A-Z0-9][A-Z0-9-]{3,32})"""),
            Regex("""(?i)(?:trans|txn|ref)\s*[:#]\s*([A-Z0-9][A-Z0-9-]{3,32})"""),
        )
        for (line in lines) {
            for (p in patterns) {
                val m = p.find(line) ?: continue
                val id = m.groupValues[1].trim()
                if (id.any { it.isDigit() }) return id
            }
        }
        return null
    }

    private fun extractStoreName(lines: List<String>, store: Store): String? {
        val prefix = if (store == Store.COLES) "coles" else "woolworths"
        val explicit = Regex("""(?i)^(?:store|branch|location)\s*[:\-]\s*(.+)$""")
        val branded = Regex("(?i)^" + prefix + "\\s+([A-Za-z][A-Za-z0-9 '&.-]{1,40})$")
        for (line in lines.take(25)) {
            explicit.find(line)?.let { m ->
                val v = m.groupValues[1].trim()
                if (v.length in 2..40 && !v.contains('@') && !v.contains("http")) return v
            }
            branded.find(line)?.let { m ->
                val v = m.groupValues[1].trim()
                val lower = v.lowercase(Locale.ROOT)
                if (lower !in STORE_NOISE && !lower.startsWith("supermarket") && !lower.startsWith("receipt") && !lower.startsWith("online")) {
                    return v
                }
            }
        }
        return null
    }

    private fun extractDate(lines: List<String>): LocalDate? {
        val dmy = Regex("""\b(\d{1,2})[/-](\d{1,2})[/-](\d{2,4})\b""")
        val iso = Regex("""\b(20\d{2})-(\d{2})-(\d{2})\b""")
        val named = Regex("""(?i)\b(\d{1,2})\s+(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\s+(20\d{2})\b""")
        for (line in lines) {
            iso.find(line)?.let { m ->
                runCatching {
                    LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
                }.getOrNull()?.let { return it }
            }
            named.find(line)?.let { m ->
                val month = parseMonth(m.groupValues[2])
                if (month != null) {
                    runCatching {
                        LocalDate.of(m.groupValues[3].toInt(), month, m.groupValues[1].toInt())
                    }.getOrNull()?.let { return it }
                }
            }
            dmy.find(line)?.let { m ->
                val d = m.groupValues[1].toInt()
                val mo = m.groupValues[2].toInt()
                val yrRaw = m.groupValues[3].toInt()
                val yr = if (yrRaw < 100) 2000 + yrRaw else yrRaw
                runCatching { LocalDate.of(yr, mo, d) }.getOrNull()?.let { return it }
            }
        }
        return null
    }

    private fun extractTimeMinutes(lines: List<String>): Int? {
        val ampm = Regex("""(?i)\b(\d{1,2}):(\d{2})(?::\d{2})?\s*(am|pm)\b""")
        val h24 = Regex("""\b([01]?\d|2[0-3]):([0-5]\d)(?::[0-5]\d)?\b""")
        for (line in lines) {
            ampm.find(line)?.let { m ->
                var h = m.groupValues[1].toInt()
                val min = m.groupValues[2].toInt()
                val isPm = m.groupValues[3].equals("pm", ignoreCase = true)
                if (h == 12) h = if (isPm) 12 else 0
                else if (isPm) h += 12
                if (h in 0..23 && min in 0..59) return h * 60 + min
            }
            h24.find(line)?.let { m ->
                val h = m.groupValues[1].toInt()
                val min = m.groupValues[2].toInt()
                return h * 60 + min
            }
        }
        return null
    }

    private fun extractTotalCents(lines: List<String>): Long? {
        val totalLine = Regex("""(?i)^(?:total|amount\s+paid|eftpos|visa|mastercard|grand\s+total|total\s+for\s+\d+\s+items?)(?:\s+inc\.?\s*gst)?\s*[:\-]?\s*\$?\s*(\d+\.\d{2})\b""")
        for (line in lines.asReversed()) {
            val m = totalLine.find(line) ?: continue
            Money.parse(m.groupValues[1])?.let { return it }
        }
        return null
    }

    private fun extractItems(lines: List<String>): List<ParsedLine> {
        val result = ArrayList<ParsedLine>()
        val priceAtEnd = Regex("""^(.+?)\s+\$?(\d+\.\d{2})(?:\s*[*%#A-Z])?$""")
        val weightDetail = Regex("""(?i)^(\d+(?:\.\d+)?)\s*kg\s*(?:@|at|x|net)\s*\$?(\d+\.\d{2})(?:/kg)?(?:\s+\$?(\d+\.\d{2}))?$""")
        val qtyDetail = Regex("""(?i)^(\d+)\s*(?:x|@)\s*\$?(\d+\.\d{2})(?:\s*(?:ea|each))?(?:\s+\$?(\d+\.\d{2}))?$""")
        val inlineQty = Regex("""(?i)^(\d+)\s*x\s+(.+?)\s+\$?(\d+\.\d{2})$""")

        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (isStopLine(line)) break
            if (isMetadataOrSkipLine(line)) {
                i++
                continue
            }

            // Pattern A: "2 x Coles Milk 2L $6.20"
            val im = inlineQty.find(line)
            if (im != null) {
                val qty = im.groupValues[1].toDoubleOrNull() ?: 1.0
                val name = cleanItemName(im.groupValues[2])
                val total = Money.parse(im.groupValues[3])
                if (name.length >= 2 && total != null && total > 0 && !isMetadataOrSkipLine(name)) {
                    val unit = Money.divide(total, qty.toString())
                    result += ParsedLine(name, qty, UnitType.EACH, unit, total)
                    i++
                    continue
                }
            }

            // Pattern B: "Item Name" followed by "0.650 kg @ $4.90/kg $3.19" or "2 x $3.50 $7.00"
            if (i + 1 < lines.size && !priceAtEnd.matches(line)) {
                val next = lines[i + 1]
                val wm = weightDetail.find(next)
                if (wm != null) {
                    val name = cleanItemName(line)
                    val kg = wm.groupValues[1].toDoubleOrNull()
                    val perKg = Money.parse(wm.groupValues[2])
                    val total = wm.groupValues[3].takeIf { it.isNotBlank() }?.let { Money.parse(it) }
                        ?: if (kg != null && perKg != null) Math.round(kg * perKg) else null
                    if (name.length >= 2 && kg != null && kg > 0 && perKg != null && total != null && total > 0) {
                        result += ParsedLine(name, kg, UnitType.KG, perKg, total)
                        i += 2
                        continue
                    }
                }
                val qm = qtyDetail.find(next)
                if (qm != null) {
                    val name = cleanItemName(line)
                    val qty = qm.groupValues[1].toDoubleOrNull()
                    val unit = Money.parse(qm.groupValues[2])
                    val total = qm.groupValues[3].takeIf { it.isNotBlank() }?.let { Money.parse(it) }
                        ?: if (qty != null && unit != null) Math.round(qty * unit) else null
                    if (name.length >= 2 && qty != null && qty > 0 && unit != null && total != null && total > 0) {
                        result += ParsedLine(name, qty, UnitType.EACH, unit, total)
                        i += 2
                        continue
                    }
                }
            }

            // Pattern C: "Item Name $5.50" (optionally followed by qty/weight detail line)
            val pm = priceAtEnd.find(line)
            if (pm != null) {
                val name = cleanItemName(pm.groupValues[1])
                val total = Money.parse(pm.groupValues[2])
                if (name.length >= 2 && total != null && total > 0 && !isMetadataOrSkipLine(name)) {
                    var qty = 1.0
                    var unitType = UnitType.EACH
                    var unitPrice = total
                    if (i + 1 < lines.size) {
                        val next = lines[i + 1]
                        val wm = weightDetail.find(next)
                        val qm = qtyDetail.find(next)
                        if (wm != null) {
                            qty = wm.groupValues[1].toDoubleOrNull() ?: 1.0
                            unitType = UnitType.KG
                            unitPrice = Money.parse(wm.groupValues[2]) ?: Money.divide(total, qty.toString())
                            i++
                        } else if (qm != null) {
                            qty = qm.groupValues[1].toDoubleOrNull() ?: 1.0
                            unitType = UnitType.EACH
                            unitPrice = Money.parse(qm.groupValues[2]) ?: Money.divide(total, qty.toString())
                            i++
                        }
                    }
                    result += ParsedLine(name, qty, unitType, unitPrice, total)
                }
            }
            i++
        }
        return result
    }

    private fun cleanItemName(raw: String): String =
        raw.trim()
            .removePrefix("*")
            .removePrefix("#")
            .removeSuffix("*")
            .trim()

    private fun isStopLine(line: String): Boolean {
        val lower = line.lowercase(Locale.ROOT)
        return lower.startsWith("total for ") ||
            lower.startsWith("subtotal") ||
            lower.startsWith("sub total") ||
            lower.startsWith("total ") ||
            lower == "total" ||
            lower.startsWith("eftpos") ||
            lower.startsWith("amount paid") ||
            lower.startsWith("tax invoice summary")
    }

    private fun isMetadataOrSkipLine(line: String): Boolean {
        val lower = line.lowercase(Locale.ROOT)
        if (lower.startsWith("you saved") || lower.startsWith("total savings") || lower.startsWith("savings")) return true
        if (lower.startsWith("flybuys") || lower.startsWith("points earned") || lower.startsWith("everyday rewards")) return true
        if (lower.startsWith("gst") || lower.startsWith("abn") || lower.startsWith("tax invoice")) return true
        if (lower.startsWith("receipt") || lower.startsWith("docket") || lower.startsWith("transaction")) return true
        if (lower.startsWith("order") || lower.startsWith("date") || lower.startsWith("store:") || lower.startsWith("branch:")) return true
        if (lower.startsWith("visa") || lower.startsWith("mastercard") || lower.startsWith("change") || lower.startsWith("rounding")) return true
        if (lower.startsWith("from:") || lower.startsWith("to:") || lower.startsWith("subject:")) return true
        if (lower.contains("coles.com.au") || lower.contains("flybuys.com.au")) return true
        return false
    }

    private fun looksLikeHtml(s: String): Boolean =
        s.contains("<html", ignoreCase = true) ||
            s.contains("<body", ignoreCase = true) ||
            s.contains("<table", ignoreCase = true) ||
            s.contains("<tr", ignoreCase = true) ||
            s.contains("<br", ignoreCase = true)

    fun htmlToText(html: String): String {
        var s = html
            .replace(Regex("(?is)<script[^>]*>.*?</script>"), " ")
            .replace(Regex("(?is)<style[^>]*>.*?</style>"), " ")
            .replace(Regex("(?i)</(?:tr|p|div|li|h[1-6])>"), "\n")
            .replace(Regex("""(?i)<br\s*/?>"""), "\n")
            .replace(Regex("(?i)</t[dh]>"), "  ")
            .replace(Regex("<[^>]+>"), " ")
        s = decodeHtmlEntities(s)
        return normalizeText(s)
    }

    private fun decodeHtmlEntities(s: String): String =
        s.replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#36;", "$")
            .replace(Regex("""&#(\d+);""")) { m ->
                m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: ""
            }

    private fun normalizeText(s: String): String =
        s.replace("\r\n", "\n").replace("\r", "\n")

    private data class EmlParts(
        val dateHeader: String?,
        val plainTexts: List<String>,
        val htmlTexts: List<String>,
        val pdfAttachments: List<ByteArray>,
    )

    private fun extractEmlParts(raw: String): EmlParts {
        val normalized = normalizeText(raw)
        val splitIdx = normalized.indexOf("\n\n")
        val headerBlock = if (splitIdx >= 0) normalized.substring(0, splitIdx) else ""
        val bodyBlock = if (splitIdx >= 0) normalized.substring(splitIdx + 2) else normalized
        val headers = parseHeaders(headerBlock)
        val plainTexts = ArrayList<String>()
        val htmlTexts = ArrayList<String>()
        val pdfs = ArrayList<ByteArray>()
        collectMimeParts(headers, bodyBlock, plainTexts, htmlTexts, pdfs)
        return EmlParts(headers["date"], plainTexts, htmlTexts, pdfs)
    }

    private fun collectMimeParts(
        headers: Map<String, String>,
        body: String,
        plainTexts: MutableList<String>,
        htmlTexts: MutableList<String>,
        pdfs: MutableList<ByteArray>,
    ) {
        val contentType = headers["content-type"] ?: "text/plain"
        val encoding = headers["content-transfer-encoding"]?.lowercase(Locale.ROOT)?.trim().orEmpty()
        val boundaryMatch = Regex("""(?i)boundary="?([^";\s]+)"?""").find(contentType)
        if (boundaryMatch != null && contentType.lowercase(Locale.ROOT).contains("multipart/")) {
            val boundary = "--" + boundaryMatch.groupValues[1]
            val sections = body.split(boundary)
            for (section in sections.drop(1)) {
                val trimmed = section.trimStart('\r', '\n')
                if (trimmed.startsWith("--") || trimmed.isBlank()) continue
                val sep = trimmed.indexOf("\n\n")
                if (sep < 0) continue
                val subHeaders = parseHeaders(trimmed.substring(0, sep))
                val subBody = trimmed.substring(sep + 2).trimEnd()
                collectMimeParts(subHeaders, subBody, plainTexts, htmlTexts, pdfs)
            }
            return
        }

        val lowerCt = contentType.lowercase(Locale.ROOT)
        when {
            lowerCt.contains("application/pdf") -> {
                val bytes = decodePartBytes(body, encoding)
                if (bytes.isNotEmpty()) pdfs += bytes
            }
            lowerCt.contains("text/html") -> {
                htmlTexts += decodePartString(body, encoding)
            }
            lowerCt.contains("text/plain") -> {
                plainTexts += decodePartString(body, encoding)
            }
        }
    }

    private fun parseHeaders(block: String): Map<String, String> {
        val unfolded = block.replace(Regex("""\n[ \t]+"""), " ")
        val map = LinkedHashMap<String, String>()
        for (line in unfolded.lines()) {
            val idx = line.indexOf(':')
            if (idx <= 0) continue
            val key = line.substring(0, idx).trim().lowercase(Locale.ROOT)
            val value = line.substring(idx + 1).trim()
            map[key] = value
        }
        return map
    }

    private fun decodePartBytes(body: String, encoding: String): ByteArray = when (encoding) {
        "base64" -> runCatching {
            Base64.getMimeDecoder().decode(body.replace(Regex("""\s+"""), ""))
        }.getOrDefault(ByteArray(0))
        "quoted-printable" -> decodeQuotedPrintable(body).toByteArray(StandardCharsets.UTF_8)
        else -> body.toByteArray(StandardCharsets.UTF_8)
    }

    private fun decodePartString(body: String, encoding: String): String = when (encoding) {
        "base64" -> String(decodePartBytes(body, encoding), StandardCharsets.UTF_8)
        "quoted-printable" -> decodeQuotedPrintable(body)
        else -> body
    }

    private fun decodeQuotedPrintable(input: String): String {
        val joined = input.replace("=\n", "")
        val out = ByteArrayOutputStream(joined.length)
        var i = 0
        while (i < joined.length) {
            val c = joined[i]
            if (c == '=' && i + 2 < joined.length) {
                val hex = joined.substring(i + 1, i + 3)
                val v = hex.toIntOrNull(16)
                if (v != null) {
                    out.write(v)
                    i += 3
                    continue
                }
            }
            out.write(c.code and 0xFF)
            i++
        }
        return String(out.toByteArray(), StandardCharsets.UTF_8)
    }

    private fun parseRfc2822Date(header: String?): LocalDate? {
        if (header.isNullOrBlank()) return null
        return runCatching {
            ZonedDateTime.parse(header.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toLocalDate()
        }.getOrNull()
    }

    private fun parseMonth(abbr: String): Month? = when (abbr.lowercase(Locale.ROOT).take(3)) {
        "jan" -> Month.JANUARY
        "feb" -> Month.FEBRUARY
        "mar" -> Month.MARCH
        "apr" -> Month.APRIL
        "may" -> Month.MAY
        "jun" -> Month.JUNE
        "jul" -> Month.JULY
        "aug" -> Month.AUGUST
        "sep" -> Month.SEPTEMBER
        "oct" -> Month.OCTOBER
        "nov" -> Month.NOVEMBER
        "dec" -> Month.DECEMBER
        else -> null
    }

    private val STORE_NOISE = setOf("australia", "group", "pty", "ltd", "flybuys", "express")
}
