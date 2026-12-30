package com.grocery.pricetracker.sync

import com.grocery.pricetracker.data.ImportReceiptResult
import com.grocery.pricetracker.data.Repository
import com.grocery.pricetracker.data.SavedLine
import com.grocery.pricetracker.domain.ColesReceiptParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.net.ssl.SSLSocketFactory

/**
 * Lightweight, zero-dependency IMAP4rev1 client over SSLSocket for pulling Coles / Flybuys
 * e-receipt emails locally and importing them through Repository's two-layer deduplication.
 */
object ImapReceiptClient {

    data class SyncSummary(
        val scannedEmails: Int,
        val imported: Int,
        val duplicatesSkipped: Int,
        val ignoredNonReceipts: Int,
    )

    suspend fun syncReceipts(
        config: ImapConfig,
        repo: Repository,
        lookbackDays: Long = 90L,
        maxMessages: Int = 40,
    ): SyncSummary = withContext(Dispatchers.IO) {
        require(config.isConfigured) { "IMAP settings are incomplete" }
        val socket = openSocket(config)
        socket.use { s ->
            val input = BufferedInputStream(s.getInputStream())
            val output = BufferedOutputStream(s.getOutputStream())
            var tagSeq = 0

            fun nextTag() = "A${++tagSeq}"

            fun send(cmd: String): String {
                val tag = nextTag()
                val line = "$tag $cmd\r\n"
                output.write(line.toByteArray(StandardCharsets.UTF_8))
                output.flush()
                return tag
            }

            val greeting = readLine(input)
            if (!greeting.startsWith("* OK", ignoreCase = true)) {
                error("IMAP server rejected connection: $greeting")
            }

            val loginTag = send("LOGIN ${imapQuote(config.email)} ${imapQuote(config.password)}")
            val loginResp = readTaggedResponse(input, loginTag)
            if (!loginResp.ok) {
                error("IMAP login failed: ${loginResp.statusLine}")
            }

            val selTag = send("EXAMINE ${imapQuote(config.folder)}")
            val selResp = readTaggedResponse(input, selTag)
            if (!selResp.ok) {
                error("Could not open folder ${config.folder}: ${selResp.statusLine}")
            }

            val since = LocalDate.now().minusDays(lookbackDays)
                .format(DateTimeFormatter.ofPattern("dd-MMM-yyyy", Locale.US))
            val sender = config.senderFilter.trim().ifBlank { "coles" }
            val searchTag = send("SEARCH SINCE $since OR FROM ${imapQuote(sender)} SUBJECT ${imapQuote(sender)}")
            val searchResp = readTaggedResponse(input, searchTag)
            if (!searchResp.ok) {
                error("IMAP search failed: ${searchResp.statusLine}")
            }

            val msgIds = parseSearchIds(searchResp.lines).takeLast(maxMessages).reversed()
            var imported = 0
            var duplicates = 0
            var ignored = 0

            for (id in msgIds) {
                val fetchTag = send("FETCH $id BODY.PEEK[]")
                val fetchResp = readTaggedResponse(input, fetchTag)
                if (!fetchResp.ok || fetchResp.literals.isEmpty()) continue
                val rawEml = String(fetchResp.literals.first(), StandardCharsets.UTF_8)
                val parsed = ColesReceiptParser.parseEml(rawEml)
                if (parsed.items.isEmpty()) {
                    ignored++
                    continue
                }
                val savedLines = parsed.items.map {
                    SavedLine(it.name, null, it.quantity, it.unitType, it.unitPriceCents, it.lineTotalCents)
                }
                when (
                    repo.importReceipt(
                        store = parsed.store,
                        externalId = parsed.externalId,
                        date = parsed.date ?: LocalDate.now(),
                        timeMinutes = parsed.timeMinutes,
                        lines = savedLines,
                        storeName = parsed.storeName,
                    )
                ) {
                    is ImportReceiptResult.Imported -> imported++
                    is ImportReceiptResult.Duplicate -> duplicates++
                    ImportReceiptResult.Empty -> ignored++
                }
            }

            runCatching {
                val logoutTag = send("LOGOUT")
                readTaggedResponse(input, logoutTag)
            }

            SyncSummary(
                scannedEmails = msgIds.size,
                imported = imported,
                duplicatesSkipped = duplicates,
                ignoredNonReceipts = ignored,
            )
        }
    }

    private fun openSocket(config: ImapConfig): Socket {
        val raw = Socket()
        raw.connect(InetSocketAddress(config.host.trim(), config.port), 15_000)
        raw.soTimeout = 25_000
        return if (config.useSsl) {
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val ssl = factory.createSocket(raw, config.host.trim(), config.port, true)
            ssl.soTimeout = 25_000
            ssl
        } else {
            raw
        }
    }

    private data class TaggedResponse(
        val ok: Boolean,
        val statusLine: String,
        val lines: List<String>,
        val literals: List<ByteArray>,
    )

    private fun readTaggedResponse(input: BufferedInputStream, tag: String): TaggedResponse {
        val lines = ArrayList<String>()
        val literals = ArrayList<ByteArray>()
        val literalRegex = Regex("""\{(\d+)\}$""")
        while (true) {
            val line = readLine(input)
            lines += line
            val lm = literalRegex.find(line)
            if (lm != null) {
                val count = lm.groupValues[1].toInt()
                val data = readExact(input, count)
                literals += data
                continue
            }
            if (line.startsWith("$tag ")) {
                val ok = line.startsWith("$tag OK", ignoreCase = true)
                return TaggedResponse(ok, line, lines, literals)
            }
        }
    }

    private fun readLine(input: BufferedInputStream): String {
        val bos = ByteArrayOutputStream(128)
        var prev = -1
        while (true) {
            val b = input.read()
            if (b < 0) break
            if (b == '\n'.code && prev == '\r'.code) {
                val arr = bos.toByteArray()
                return String(arr, 0, (arr.size - 1).coerceAtLeast(0), StandardCharsets.ISO_8859_1)
            }
            bos.write(b)
            prev = b
        }
        return String(bos.toByteArray(), StandardCharsets.ISO_8859_1)
    }

    private fun readExact(input: BufferedInputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val n = input.read(buf, offset, count - offset)
            if (n <= 0) break
            offset += n
        }
        return if (offset == count) buf else buf.copyOf(offset)
    }

    private fun parseSearchIds(lines: List<String>): List<String> {
        val ids = ArrayList<String>()
        for (line in lines) {
            if (line.startsWith("* SEARCH", ignoreCase = true)) {
                line.removePrefix("* SEARCH").removePrefix("* search").trim()
                    .split(Regex("""\s+"""))
                    .filter { it.isNotBlank() && it.all { ch -> ch.isDigit() } }
                    .forEach { ids += it }
            }
        }
        return ids
    }

    private fun imapQuote(value: String): String {
        val escaped = value.replace("\\", "\\\\").replace("\"", "\\\"")
        return "\"$escaped\""
    }
}
