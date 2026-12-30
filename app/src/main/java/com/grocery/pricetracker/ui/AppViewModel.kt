package com.grocery.pricetracker.ui

import com.grocery.pricetracker.R
import com.grocery.pricetracker.str
import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.grocery.pricetracker.GroceryApp
import com.grocery.pricetracker.data.OrderSummary
import com.grocery.pricetracker.data.ProductSummary
import com.grocery.pricetracker.data.SavedLine
import com.grocery.pricetracker.domain.Money
import com.grocery.pricetracker.domain.ReceiptParser
import com.grocery.pricetracker.domain.normalizeProductName
import com.grocery.pricetracker.model.Store
import com.grocery.pricetracker.model.UnitType
import com.grocery.pricetracker.ocr.Recognizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicLong

data class DraftItem(
    val id: Long,
    val name: String,
    val unitType: UnitType,
    val qty: String,
    val unitPrice: String,
    val total: String,
    val page: Int,
)

class ImportSession(val images: List<String>) {
    var loading by mutableStateOf(true)
    var progress by mutableIntStateOf(0)
    var error by mutableStateOf<String?>(null)
    var store by mutableStateOf(Store.COLES)
    var date by mutableStateOf(LocalDate.now())
    var saving by mutableStateOf(false)
    val items = mutableStateListOf<DraftItem>()
}

private val draftIds = AtomicLong(1)

fun newDraft(page: Int = -1) = DraftItem(draftIds.getAndIncrement(), "", UnitType.EACH, "1", "", "", page)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val repo = (app as GroceryApp).repository

    val summaries: StateFlow<List<ProductSummary>> =
        repo.observeSummaries().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val orders: StateFlow<List<OrderSummary>> =
        repo.observeOrders().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())


    // Orders tab filters: kept here so they survive tab switches and navigation.
    var orderRange by mutableStateOf(DateRange.MONTH)
    var customRange by mutableStateOf<Pair<LocalDate, LocalDate>?>(null)
    var orderStores by mutableStateOf(Store.entries.toSet())

    var importSession by mutableStateOf<ImportSession?>(null)
        private set

    /** Bumped when an import was started from outside (share intent) so the UI navigates. */
    var externalImportRequests by mutableIntStateOf(0)
        private set

    fun startImport(uris: List<Uri>, external: Boolean = false) {
        if (uris.isEmpty()) return
        val context = getApplication<Application>()
        val dir = File(context.filesDir, "receipts").apply { mkdirs() }
        val stamp = System.currentTimeMillis()
        val files = uris.indices.map { File(dir, "${stamp}_$it.jpg") }
        val session = ImportSession(files.map { it.absolutePath })
        importSession = session
        if (external) externalImportRequests++
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    uris.forEachIndexed { i, uri ->
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            files[i].outputStream().use { input.copyTo(it) }
                        } ?: error(str(R.string.err_read_image))
                    }
                }
                val allText = StringBuilder()
                val seen = mutableListOf<Triple<String, Long, Int>>()
                files.forEachIndexed { page, file ->
                    session.progress = page
                    val result = Recognizer.readReceipt(context, Uri.fromFile(file))
                    allText.append(result.text).append('\n')
                    for (item in result.items) {
                        val key = normalizeProductName(item.name)
                        // Overlapping scroll screenshots: skip an identical row seen on an earlier page.
                        if (seen.any { it.first == key && it.second == item.lineTotalCents && it.third != page }) continue
                        seen += Triple(key, item.lineTotalCents, page)
                        session.items += DraftItem(
                            id = draftIds.getAndIncrement(),
                            name = item.name,
                            unitType = item.unitType,
                            qty = item.quantityText,
                            unitPrice = Money.formatPlain(item.unitPriceCents),
                            total = Money.formatPlain(item.lineTotalCents),
                            page = page,
                        )
                    }
                }
                ReceiptParser.detectStore(allText.toString())?.let { session.store = it }
                ReceiptParser.detectDate(allText.toString())?.let { session.date = it }
            } catch (e: Exception) {
                session.error = e.message ?: e.javaClass.simpleName
            } finally {
                session.loading = false
            }
        }
    }

    fun cancelImport() {
        importSession?.images?.forEach { File(it).delete() }
        importSession = null
    }

    /** Imports an e-receipt file (PDF, .eml, .txt, .html) with two-layer deduplication. */
    fun importEReceiptUri(uri: Uri, mimeType: String? = null, onDone: (String) -> Unit) {
        val context = getApplication<Application>()
        viewModelScope.launch {
            val msg = try {
                val parsed = com.grocery.pricetracker.sync.ReceiptFileReader.parseUri(context, uri, mimeType)
                saveParsedEReceipt(parsed)
            } catch (e: Exception) {
                str(R.string.ereceipt_import_failed, e.message ?: "")
            }
            onDone(msg)
        }
    }

    /** Imports an e-receipt from shared plain text or HTML email body with two-layer deduplication. */
    fun importEReceiptText(text: String, onDone: (String) -> Unit) {
        viewModelScope.launch {
            val msg = try {
                val parsed = com.grocery.pricetracker.domain.ColesReceiptParser.parseText(text)
                saveParsedEReceipt(parsed)
            } catch (e: Exception) {
                str(R.string.ereceipt_import_failed, e.message ?: "")
            }
            onDone(msg)
        }
    }

    private suspend fun saveParsedEReceipt(parsed: com.grocery.pricetracker.domain.ColesReceiptParser.ParsedReceipt): String {
        if (parsed.items.isEmpty()) return str(R.string.ereceipt_no_items)
        val lines = parsed.items.map {
            SavedLine(it.name, null, it.quantity, it.unitType, it.unitPriceCents, it.lineTotalCents)
        }
        return when (
            val res = repo.importReceipt(
                store = parsed.store,
                externalId = parsed.externalId,
                date = parsed.date ?: LocalDate.now(),
                timeMinutes = parsed.timeMinutes,
                lines = lines,
                storeName = parsed.storeName,
            )
        ) {
            is com.grocery.pricetracker.data.ImportReceiptResult.Imported ->
                str(R.string.ereceipt_imported, res.itemCount)
            is com.grocery.pricetracker.data.ImportReceiptResult.Duplicate ->
                str(R.string.ereceipt_duplicate_skipped)
            com.grocery.pricetracker.data.ImportReceiptResult.Empty ->
                str(R.string.ereceipt_no_items)
        }
    }

    /** Returns an error message, or null after saving. */
    suspend fun saveImport(): String? {
        val session = importSession ?: return str(R.string.err_nothing_to_save)
        val lines = mutableListOf<SavedLine>()
        for ((index, item) in session.items.withIndex()) {
            val row = index + 1
            val name = item.name.trim()
            if (name.length < 2) return str(R.string.err_row_name, row)
            val qty = item.qty.trim().toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO }
                ?: return str(R.string.err_row_qty, row)
            val total = Money.parse(item.total) ?: return str(R.string.err_row_total, row)
            val unit = Money.parse(item.unitPrice) ?: Money.divide(total, qty.toPlainString())
            lines += SavedLine(name, null, qty.toDouble(), item.unitType, unit, total)
        }
        if (lines.isEmpty()) return str(R.string.err_no_items)
        session.saving = true
        repo.savePurchase(session.store, session.date, session.images, lines)
        importSession = null
        return null
    }
}

enum class DateRange(@androidx.annotation.StringRes private val labelRes: Int, val days: Long?) {
    WEEK(R.string.range_week, 7),
    MONTH(R.string.range_month, 30),
    QUARTER(R.string.range_quarter, 90),
    YEAR(R.string.range_year, 365),
    ALL(R.string.range_all, null),
    CUSTOM(R.string.range_custom, null),
    ;

    val label: String get() = str(labelRes)
}

/** Inclusive bounds; null means open. "Last month" is today and the 30 days before it. */
fun DateRange.bounds(custom: Pair<LocalDate, LocalDate>?, today: LocalDate = LocalDate.now()): Pair<LocalDate?, LocalDate?> =
    when (this) {
        DateRange.ALL -> null to null
        DateRange.CUSTOM -> custom?.let { it.first to it.second } ?: (null to null)
        else -> today.minusDays(days!!) to today
    }

