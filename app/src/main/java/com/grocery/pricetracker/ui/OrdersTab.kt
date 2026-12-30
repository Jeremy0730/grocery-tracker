package com.grocery.pricetracker.ui

import androidx.compose.ui.res.stringResource
import com.grocery.pricetracker.DatePrefs
import com.grocery.pricetracker.R
import com.grocery.pricetracker.str
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.grocery.pricetracker.data.OrderSummary
import com.grocery.pricetracker.domain.Money
import com.grocery.pricetracker.domain.StorePlace
import com.grocery.pricetracker.model.Store
import com.grocery.pricetracker.sync.SyncService
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrdersTab(vm: AppViewModel, onOpenOrder: (Long) -> Unit, onImportStarted: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val orders by vm.orders.collectAsStateWithLifecycle()
    val sync by SyncService.status.collectAsStateWithLifecycle()
    var dismissedSync by remember { mutableStateOf<String?>(null) }

    val (from, to) = vm.orderRange.bounds(vm.customRange)
    val shown = remember(orders, vm.orderRange, vm.customRange, vm.orderStores) {
        orders.filter { o ->
            val d = LocalDate.ofEpochDay(o.purchasedAt)
            o.store in vm.orderStores && (from == null || !d.isBefore(from)) && (to == null || !d.isAfter(to))
        }
    }
    val selected = remember { mutableStateListOf<Long>() }
    val selecting = selected.isNotEmpty()
    var confirmDelete by remember { mutableStateOf(false) }
    var rangeMenu by remember { mutableStateOf(false) }
    var spendOpen by rememberSaveable { mutableStateOf(false) }
    var storeMenu by remember { mutableStateOf(false) }
    var customPicker by remember { mutableStateOf(false) }

    BackHandler(enabled = selecting) { selected.clear() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
        if (uris.isNotEmpty()) {
            vm.startImport(uris)
            onImportStarted()
        }
    }
    val eReceiptPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        vm.importEReceiptUri(uri) { msg ->
            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    val rangeLabel = if (vm.orderRange == DateRange.CUSTOM && vm.customRange != null) {
        "${dayText(vm.customRange!!.first)} ~ ${dayText(vm.customRange!!.second)}"
    } else {
        vm.orderRange.label
    }
    val storeLabel = when {
        vm.orderStores.size == Store.entries.size -> stringResource(R.string.all_stores)
        else -> vm.orderStores.joinToString(" + ") { it.label }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                GradientHeader(
                    title = stringResource(R.string.orders),
                    subtitle = stringResource(R.string.orders_subtitle),
                    actions = {
                        IconButton(onClick = {
                            eReceiptPicker.launch(arrayOf("application/pdf", "message/rfc822", "text/plain", "text/html", "*/*"))
                        }) {
                            Icon(
                                Icons.Default.Receipt,
                                contentDescription = stringResource(R.string.ereceipt_import_title),
                                tint = Color.White,
                            )
                        }
                    },
                ) {
                    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box {
                            FilterPill(Icons.Default.CalendarMonth, rangeLabel) { rangeMenu = true }
                            DropdownMenu(expanded = rangeMenu, onDismissRequest = { rangeMenu = false }) {
                                DateRange.entries.forEach { r ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                if (r == DateRange.CUSTOM) stringResource(R.string.custom_range) else r.label,
                                                fontWeight = if (vm.orderRange == r) FontWeight.Bold else FontWeight.Normal,
                                                color = if (vm.orderRange == r) MaterialTheme.colorScheme.primary else Color.Unspecified,
                                            )
                                        },
                                        onClick = {
                                            rangeMenu = false
                                            if (r == DateRange.CUSTOM) customPicker = true else vm.orderRange = r
                                        },
                                    )
                                }
                            }
                        }
                        Box {
                            FilterPill(Icons.Default.Storefront, storeLabel) { storeMenu = true }
                            DropdownMenu(expanded = storeMenu, onDismissRequest = { storeMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.all_stores)) },
                                    onClick = { vm.orderStores = Store.entries.toSet(); storeMenu = false },
                                )
                                HorizontalDivider()
                                Store.entries.forEach { store ->
                                    val checked = store in vm.orderStores
                                    DropdownMenuItem(
                                        text = { Text(store.label) },
                                        leadingIcon = {
                                            Checkbox(checked = checked, onCheckedChange = null)
                                        },
                                        onClick = {
                                            val next = if (checked) vm.orderStores - store else vm.orderStores + store
                                            if (next.isNotEmpty()) vm.orderStores = next
                                        },
                                    )
                                }
                                HorizontalDivider()
                                Store.entries.forEach { store ->
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.only_store, store.label)) },
                                        onClick = { vm.orderStores = setOf(store); storeMenu = false },
                                    )
                                }
                            }
                        }
                    }
                    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HeaderStat(
                            stringResource(R.string.stat_spent),
                            Money.format(shown.sumOf { it.totalCents }),
                            Modifier.weight(1.3f),
                            icon = Icons.Outlined.Payments,
                            trailing = if (spendOpen) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            onClickLabel = stringResource(if (spendOpen) R.string.spend_collapse else R.string.spend_expand),
                            onClick = { spendOpen = !spendOpen },
                        )
                        HeaderStat(
                            stringResource(R.string.orders),
                            stringResource(R.string.count_orders, shown.size),
                            Modifier.weight(1f),
                            icon = Icons.AutoMirrored.Filled.ReceiptLong,
                        )
                        HeaderStat(
                            stringResource(R.string.items),
                            stringResource(R.string.count_items, shown.sumOf { it.itemCount }),
                            Modifier.weight(1f),
                            icon = Icons.Outlined.ShoppingBag,
                        )
                    }
                    AnimatedVisibility(
                        visible = spendOpen,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut(),
                    ) {
                        SpendPanel(shown, from, to, vm.orderRange.toSpendPreset())
                    }
                }
            }
            val s = sync
            if (s != null && (s.running || dismissedSync != s.message)) {
                item(key = "sync") {
                    SyncBanner(
                        running = s.running,
                        text = "${s.store.label}：${s.message}",
                        failed = s.failed,
                        onStop = { SyncService.stop(context) },
                        onDismiss = { dismissedSync = s.message },
                    )
                }
            }
            if (shown.isEmpty()) {
                item { EmptyOrders(hasAny = orders.isNotEmpty()) }
            }
            var lastMonth: String? = null
            val monthSums = shown.groupBy { DatePrefs.formatMonth(LocalDate.ofEpochDay(it.purchasedAt)) }
                .mapValues { (_, list) -> list.sumOf { it.totalCents } }
            for (order in shown) {
                val month = DatePrefs.formatMonth(LocalDate.ofEpochDay(order.purchasedAt))
                if (month != lastMonth) {
                    lastMonth = month
                    item(key = "m$month") {
                        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 6.dp)) {
                            Text(month, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text(Money.format(monthSums[month] ?: 0), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                item(key = order.id) {
                    OrderCard(
                        order = order,
                        selecting = selecting,
                        selected = order.id in selected,
                        onClick = {
                            if (selecting) {
                                if (order.id in selected) selected -= order.id else selected += order.id
                            } else {
                                onOpenOrder(order.id)
                            }
                        },
                        onLongClick = { if (order.id !in selected) selected += order.id },
                    )
                }
            }
        }

        if (selecting) {
            Surface(
                shadowElevation = 10.dp,
                tonalElevation = 3.dp,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            ) {
                Row(
                    Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { selected.clear() }) { Icon(Icons.Default.Close, stringResource(R.string.cancel)) }
                    Text(stringResource(R.string.selected_orders, selected.size), fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        if (selected.size == shown.size) {
                            selected.clear()
                        } else {
                            selected.clear()
                            selected.addAll(shown.map { it.id })
                        }
                    }) { Text(if (selected.size == shown.size) stringResource(R.string.select_none) else stringResource(R.string.select_all)) }
                    Button(
                        onClick = { confirmDelete = true },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    ) {
                        Icon(Icons.Default.Delete, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.delete))
                    }
                }
            }
        } else {
            ExtendedFloatingActionButton(
                onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                icon = { Icon(Icons.Default.AddPhotoAlternate, null) },
                text = { Text(stringResource(R.string.import_screenshots)) },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            )
        }
    }

    if (confirmDelete) {
        val chosen = orders.filter { it.id in selected }
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.delete_orders_title, chosen.size)) },
            text = {
                Text(
                    stringResource(R.string.delete_orders_text, Money.format(chosen.sumOf { it.totalCents })),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    val ids = selected.toList()
                    selected.clear()
                    scope.launch { vm.repo.deleteOrders(ids) }
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    if (customPicker) {
        val today = LocalDate.now()
        val initial = vm.customRange ?: (today.minusDays(30) to today)
        val state = rememberDateRangePickerState(
            initialSelectedStartDateMillis = initial.first.toUtcMillis(),
            initialSelectedEndDateMillis = initial.second.toUtcMillis(),
        )
        DatePickerDialog(
            onDismissRequest = { customPicker = false },
            confirmButton = {
                TextButton(
                    enabled = state.selectedStartDateMillis != null,
                    onClick = {
                        val start = state.selectedStartDateMillis!!.toUtcDate()
                        val end = state.selectedEndDateMillis?.toUtcDate() ?: start
                        vm.customRange = start to end
                        vm.orderRange = DateRange.CUSTOM
                        customPicker = false
                    },
                ) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { customPicker = false }) { Text(stringResource(R.string.cancel)) } },
        ) {
            DateRangePicker(
                state = state,
                title = { Text(stringResource(R.string.pick_range), modifier = Modifier.padding(start = 24.dp, top = 16.dp)) },
                headline = {
                    RangeHeadline(
                        startMillis = state.selectedStartDateMillis,
                        endMillis = state.selectedEndDateMillis,
                        modifier = Modifier.padding(start = 24.dp, end = 12.dp, bottom = 12.dp),
                    )
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RangeHeadline(startMillis: Long?, endMillis: Long?, modifier: Modifier = Modifier) {
    val startText = startMillis?.toUtcDate()?.let { DatePrefs.format(it) } ?: stringResource(R.string.range_start)
    val endText = endMillis?.toUtcDate()?.let { DatePrefs.format(it) } ?: stringResource(R.string.range_end)
    val joined = "$startText – $endText"
    val style = MaterialTheme.typography.titleLarge
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val measurer = rememberTextMeasurer()
        val fits = measurer.measure(joined, style).size.width <= with(LocalDensity.current) { maxWidth.toPx() }
        if (fits) {
            Text(joined, style = style, maxLines = 1)
        } else {
            Column {
                Text(startText, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(endText, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private fun LocalDate.toUtcMillis() = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun Long.toUtcDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()

@Composable
private fun FilterPill(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White.copy(alpha = 0.18f))
            .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = Color.White, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        Icon(Icons.Default.ArrowDropDown, null, tint = Color.White)
    }
}

@Composable
private fun SyncBanner(running: Boolean, text: String, failed: Boolean, onStop: () -> Unit, onDismiss: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (failed) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    ) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (running) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            } else {
                Icon(Icons.Default.Sync, null, Modifier.size(18.dp))
            }
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            if (running) {
                TextButton(onClick = onStop) { Text(stringResource(R.string.stop)) }
            } else {
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, stringResource(R.string.close), Modifier.size(18.dp)) }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OrderCard(
    order: OrderSummary,
    selecting: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val date = LocalDate.ofEpochDay(order.purchasedAt)
    val shape = RoundedCornerShape(18.dp)
    Surface(
        shape = shape,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .then(if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
            .clip(shape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Row(Modifier.height(88.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(6.dp).fillMaxHeight().background(storeColor(order.store)))
            if (selecting) {
                Checkbox(checked = selected, onCheckedChange = { onClick() }, modifier = Modifier.padding(start = 4.dp))
            }
            Column(
                Modifier.padding(start = if (selecting) 0.dp else 14.dp).width(44.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("${date.dayOfMonth}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    date.format(DateTimeFormatter.ofPattern("EEE", Locale.getDefault())),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                StoreBadge(order.store, label = StorePlace.label(order.store, order.storeName))
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.items_on_date, order.itemCount, dayText(order.purchasedAt)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val thumb = order.imagePaths.split('\n').firstOrNull { it.isNotBlank() }
            if (thumb != null) {
                val bmp = rememberImage(thumb, maxWidth = 160)
                Surface(shape = RoundedCornerShape(6.dp), modifier = Modifier.size(36.dp, 60.dp)) {
                    bmp?.let { Image(it, null, contentScale = ContentScale.Crop) }
                }
                Spacer(Modifier.width(10.dp))
            }
            Text(Money.format(order.totalCents), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (selecting) {
                Spacer(Modifier.width(16.dp))
            } else {
                Icon(Icons.Default.ChevronRight, null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(end = 6.dp))
            }
        }
    }
}

@Composable
private fun EmptyOrders(hasAny: Boolean) {
    Column(
        Modifier.fillMaxWidth().padding(40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(84.dp).clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.AutoMirrored.Filled.ReceiptLong, null, Modifier.size(42.dp), tint = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(16.dp))
        Text(if (hasAny) stringResource(R.string.no_orders_in_range) else stringResource(R.string.no_orders), style = MaterialTheme.typography.titleMedium)
        Text(
            if (hasAny) stringResource(R.string.hint_try_other) else stringResource(R.string.hint_import),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

