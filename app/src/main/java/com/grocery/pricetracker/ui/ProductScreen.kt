package com.grocery.pricetracker.ui

import androidx.compose.ui.res.stringResource
import com.grocery.pricetracker.R
import com.grocery.pricetracker.str
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.grocery.pricetracker.data.BarcodeLink
import com.grocery.pricetracker.data.PricePoint
import com.grocery.pricetracker.data.Product
import com.grocery.pricetracker.data.RenameResult
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.selection.selectable
import com.grocery.pricetracker.domain.Money
import com.grocery.pricetracker.domain.priceStats
import com.grocery.pricetracker.model.Store
import com.grocery.pricetracker.model.UnitType
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProductScreen(vm: AppViewModel, productId: Long, onBack: () -> Unit, onScanBind: () -> Unit) {
    val repo = vm.repo
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val product by remember(productId) { repo.observeProduct(productId) }.collectAsStateWithLifecycle(null)
    val history by remember(productId) { repo.observeHistory(productId) }.collectAsStateWithLifecycle(emptyList())
    val barcodes by remember(productId) { repo.observeBarcodes(productId) }.collectAsStateWithLifecycle(emptyList())
    val aliases by remember(productId) { repo.observeAliases(productId) }.collectAsStateWithLifecycle(emptyList())
    val watches by remember(productId) { repo.observeWatchForProduct(productId) }.collectAsStateWithLifecycle(emptyList())
    var merging by remember { mutableStateOf<RenameResult.Conflict?>(null) }
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var manualCode by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<PricePoint?>(null) }
    var viewImage by remember { mutableStateOf<String?>(null) }
    var watchTargetStore by remember { mutableStateOf<Store?>(null) }
    var watchTargetText by remember { mutableStateOf("") }

    val p = product
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(p?.name ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
                actions = {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.more)) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.rename)) }, onClick = { menu = false; renaming = true })
                        DropdownMenuItem(text = { Text(stringResource(R.string.delete_product)) }, onClick = { menu = false; deleting = true })
                    }
                },
            )
        },
    ) { pad ->
        if (p == null) return@Scaffold
        val stats = priceStats(history)
        LazyColumn(
            Modifier.padding(pad).fillMaxSize(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                    Column(Modifier.padding(16.dp).fillMaxWidth()) {
                        Text(
                            p.name,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.fillMaxWidth().clickable {
                                val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                                cm?.setPrimaryClip(android.content.ClipData.newPlainText(context.getString(R.string.product_name), p.name))
                                Toast.makeText(context, context.getString(R.string.copied_name), Toast.LENGTH_SHORT).show()
                            },
                        )
                        if (aliases.isNotEmpty()) {
                            Text(
                                stringResource(R.string.aliases_hint),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 10.dp),
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                aliases.forEach { alias ->
                                    InputChip(
                                        selected = false,
                                        onClick = {},
                                        label = { Text(alias.name) },
                                        trailingIcon = {
                                            Icon(
                                                Icons.Default.Close,
                                                stringResource(R.string.remove_alias),
                                                Modifier.size(18.dp).clickable {
                                                    scope.launch { repo.removeAlias(alias.normalizedName) }
                                                },
                                            )
                                        },
                                    )
                                }
                            }
                        }
                        val latest = stats.latest
                        if (latest == null) {
                            Text(stringResource(R.string.no_purchases), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            Column(Modifier.padding(top = 12.dp)) {
                                Text(
                                    stringResource(R.string.latest),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    unitPriceText(latest.unitPriceCents, latest.unitType),
                                    style = MaterialTheme.typography.displaySmall,
                                    fontWeight = FontWeight.Bold,
                                )
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                                    StoreBadge(latest.store)
                                    Spacer(Modifier.width(6.dp))
                                    Text(dayText(latest.purchasedAt), style = MaterialTheme.typography.labelLarge)
                                }
                            }
                            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                                Stat(stringResource(R.string.low), stats.minCents)
                                Stat(stringResource(R.string.high), stats.maxCents)
                                Stat(stringResource(R.string.avg), stats.avgCents)
                                Column {
                                    Text(stringResource(R.string.times), style = MaterialTheme.typography.labelSmall)
                                    Text("${history.size}", fontWeight = FontWeight.SemiBold)
                                }
                            }
                            PriceChart(
                                history.filter { it.unitType == latest.unitType },
                                Modifier.padding(top = 12.dp),
                            )
                        }
                    }
                }
            }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                    Column(Modifier.padding(16.dp).fillMaxWidth()) {
                        Text(stringResource(R.string.radar_watch_card_title), style = MaterialTheme.typography.titleSmall)
                        Text(
                            stringResource(R.string.radar_watch_card_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
                        )
                        Store.entries.forEach { store ->
                            val watch = watches.firstOrNull { it.store == store }
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                StoreBadge(store)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    if (watch != null) {
                                        val target = watch.targetUnitPriceCents
                                        if (target != null) {
                                            stringResource(R.string.radar_watching_target, Money.format(target))
                                        } else {
                                            stringResource(R.string.radar_watching_no_target)
                                        }
                                    } else {
                                        stringResource(R.string.radar_not_watching)
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                )
                                if (watch != null) {
                                    TextButton(onClick = {
                                        watchTargetStore = store
                                        watchTargetText = watch.targetUnitPriceCents?.let { Money.formatPlain(it) }.orEmpty()
                                    }) { Text(stringResource(R.string.radar_set_target)) }
                                    TextButton(onClick = { scope.launch { repo.removeWatch(watch.id) } }) {
                                        Text(stringResource(R.string.remove))
                                    }
                                } else {
                                    TextButton(onClick = {
                                        scope.launch { repo.upsertWatch(productId, store) }
                                    }) { Text(stringResource(R.string.radar_add_watch)) }
                                }
                            }
                        }
                    }
                }
            }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                    Column(Modifier.padding(16.dp).fillMaxWidth()) {
                        Text(stringResource(R.string.barcodes), style = MaterialTheme.typography.titleSmall)
                        if (barcodes.isEmpty()) {
                            Text(
                                stringResource(R.string.no_barcode_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            barcodes.forEach { code ->
                                InputChip(
                                    selected = false,
                                    onClick = {},
                                    label = { Text(code.code) },
                                    trailingIcon = {
                                        Icon(
                                            Icons.Default.Close,
                                            stringResource(R.string.remove),
                                            Modifier.size(18.dp).clickable { scope.launch { repo.removeBarcode(code.code) } },
                                        )
                                    },
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                            OutlinedButton(onClick = onScanBind) {
                                Icon(Icons.Default.QrCodeScanner, null)
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.scan_bind))
                            }
                            OutlinedButton(onClick = { manualCode = true }) {
                                Icon(Icons.Default.Keyboard, null)
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.enter_manually))
                            }
                        }
                    }
                }
            }
            item {
                Text(stringResource(R.string.history_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
            }
            items(history, key = { it.lineId }) { point ->
                HistoryRow(point, onClick = { editing = point })
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }

    if (renaming && p != null) {
        var name by remember { mutableStateOf(p.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text(stringResource(R.string.rename)) },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }) },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        when (val result = repo.renameProduct(p.id, name)) {
                            RenameResult.Done -> renaming = false
                            is RenameResult.Error -> Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
                            is RenameResult.Conflict -> {
                                renaming = false
                                merging = result
                            }
                        }
                    }
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    val conflict = merging
    if (conflict != null && p != null) {
        MergeDialog(
            current = p,
            conflict = conflict,
            onDismiss = { merging = null },
            onMerge = { main, alias ->
                scope.launch {
                    val unused = repo.mergeProducts(p.id, conflict.other.id, main, alias)
                    deleteOwnImage(context, unused)
                    merging = null
                    Toast.makeText(context, context.getString(R.string.merged, alias), Toast.LENGTH_SHORT).show()
                }
            },
        )
    }
    if (deleting && p != null) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text(stringResource(R.string.delete_product_title, p.name)) },
            text = { Text(stringResource(R.string.delete_product_text)) },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        repo.deleteProduct(p.id)
                        deleteOwnImage(context, p.imagePath)
                        deleting = false
                        onBack()
                    }
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    val targetStore = watchTargetStore
    if (targetStore != null && p != null) {
        AlertDialog(
            onDismissRequest = { watchTargetStore = null },
            title = { Text(stringResource(R.string.radar_target_title)) },
            text = {
                OutlinedTextField(
                    value = watchTargetText,
                    onValueChange = { watchTargetText = it },
                    label = { Text(stringResource(R.string.radar_target_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val cents = watchTargetText.trim().takeIf { it.isNotEmpty() }?.let { Money.parse(it) }
                        val watchId = repo.upsertWatch(p.id, targetStore)
                        repo.setWatchTarget(watchId, cents)
                        watchTargetStore = null
                    }
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { watchTargetStore = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (manualCode && p != null) {
        var code by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { manualCode = false },
            title = { Text(stringResource(R.string.enter_barcode)) },
            text = {
                OutlinedTextField(
                    value = code,
                    onValueChange = { v -> code = v.filter { it.isLetterOrDigit() } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val msg = barcodeLinkMessage(repo.addBarcode(p.id, code))
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        manualCode = false
                    }
                }) { Text(stringResource(R.string.bind)) }
            },
            dismissButton = { TextButton(onClick = { manualCode = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    editing?.let { point ->
        LineEditDialog(
            point = point,
            onDismiss = { editing = null },
            onViewImage = { viewImage = it },
            onSave = { qty, unit, unitCents, totalCents, date ->
                scope.launch {
                    repo.updateLine(point.lineId, qty, unit, unitCents, totalCents, date)
                    editing = null
                }
            },
            onDelete = {
                scope.launch {
                    repo.deleteLine(point.lineId)
                    editing = null
                }
            },
        )
    }
    viewImage?.let { ImageViewer(it) { viewImage = null } }
}

@Composable
private fun MergeDialog(
    current: Product,
    conflict: RenameResult.Conflict,
    onDismiss: () -> Unit,
    onMerge: (main: String, alias: String) -> Unit,
) {
    val options = listOf(conflict.newName, current.name)
    var main by remember { mutableStateOf(0) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.merge_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.merge_text, conflict.other.name))
                Text(stringResource(R.string.merge_keep), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
                options.forEachIndexed { i, name ->
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = main == i, onClick = { main = i }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = main == i, onClick = { main = i })
                        Text(name)
                    }
                }
                Text(
                    stringResource(R.string.alias_is, options[1 - main]),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onMerge(options[main], options[1 - main]) }) { Text(stringResource(R.string.merge)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

fun barcodeLinkMessage(link: BarcodeLink): String = when (link) {
    BarcodeLink.Saved -> str(R.string.barcode_saved)
    BarcodeLink.AlreadyOnProduct -> str(R.string.barcode_already)
    is BarcodeLink.UsedByOther -> str(R.string.barcode_used, link.productName)
}

@Composable
private fun Stat(label: String, cents: Long?) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall)
        Text(cents?.let { Money.format(it) } ?: "-", fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun HistoryRow(point: PricePoint, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth()
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(dayText(point.purchasedAt), style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.width(8.dp))
        StoreBadge(point.store)
        Spacer(Modifier.width(8.dp))
        Text(
            qtyText(point.quantity, point.unitType),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Column(horizontalAlignment = Alignment.End) {
            Text(unitPriceText(point.unitPriceCents, point.unitType), fontWeight = FontWeight.SemiBold)
            if (point.unitType == UnitType.KG || point.quantity != 1.0) {
                Text(
                    stringResource(R.string.paid_amount, Money.format(point.lineTotalCents)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun LineEditDialog(
    point: PricePoint,
    onDismiss: () -> Unit,
    onViewImage: (String) -> Unit,
    onSave: (Double, UnitType, Long, Long, LocalDate) -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    var unit by remember { mutableStateOf(point.unitType) }
    var qty by remember { mutableStateOf(plainNumber(point.quantity)) }
    var unitPrice by remember { mutableStateOf(Money.formatPlain(point.unitPriceCents)) }
    var total by remember { mutableStateOf(Money.formatPlain(point.lineTotalCents)) }
    var date by remember { mutableStateOf(LocalDate.ofEpochDay(point.purchasedAt)) }
    var pickDate by remember { mutableStateOf(false) }
    val images = point.imagePaths.split('\n').filter { it.isNotBlank() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.edit_record)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(point.rawName, style = MaterialTheme.typography.bodySmall)
                Row {
                    UnitType.entries.forEach { u ->
                        FilterChip(
                            selected = unit == u,
                            onClick = { unit = u },
                            label = { Text(u.label) },
                            modifier = Modifier.padding(end = 6.dp),
                        )
                    }
                }
                NumberField(qty, if (unit == UnitType.KG) stringResource(R.string.field_weight) else stringResource(R.string.field_qty), Modifier.fillMaxWidth()) { qty = it }
                NumberField(unitPrice, stringResource(R.string.field_unit_price), Modifier.fillMaxWidth()) { unitPrice = it }
                NumberField(total, stringResource(R.string.field_paid), Modifier.fillMaxWidth()) { total = it }
                AssistChip(onClick = { pickDate = true }, label = { Text(stringResource(R.string.date_whole_order, dayText(date))) })
                if (images.isNotEmpty()) {
                    AssistChip(onClick = { onViewImage(images.first()) }, label = { Text(stringResource(R.string.view_screenshot)) })
                }
                TextButton(onClick = onDelete) {
                    Text(stringResource(R.string.delete_record), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val q = qty.toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO }
                val t = Money.parse(total)
                if (q == null || t == null) {
                    Toast.makeText(context, context.getString(R.string.qty_or_amount_invalid), Toast.LENGTH_SHORT).show()
                } else {
                    val u = Money.parse(unitPrice) ?: Money.divide(t, q.toPlainString())
                    onSave(q.toDouble(), unit, u, t, date)
                }
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
    if (pickDate) DatePickDialog(date, onPick = { date = it }, onDismiss = { pickDate = false })
}
