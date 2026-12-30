package com.grocery.pricetracker.ui

import androidx.compose.ui.res.stringResource
import com.grocery.pricetracker.R
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.grocery.pricetracker.domain.Money
import com.grocery.pricetracker.domain.normalizeProductName
import com.grocery.pricetracker.model.Store
import com.grocery.pricetracker.model.UnitType
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportScreen(vm: AppViewModel, onClose: () -> Unit) {
    val session = vm.importSession
    if (session == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val summaries by vm.summaries.collectAsStateWithLifecycle()
    val aliases by remember { vm.repo.observeAllAliases() }.collectAsStateWithLifecycle(emptyList())
    val byName = remember(summaries, aliases) {
        val byId = summaries.associateBy { it.id }
        aliases.mapNotNull { a -> byId[a.productId]?.let { a.normalizedName to it } }.toMap() +
            summaries.associateBy { it.normalizedName }
    }
    var showDate by remember { mutableStateOf(false) }
    var viewImage by remember { mutableStateOf<String?>(null) }
    var confirmLeave by remember { mutableStateOf(false) }

    BackHandler { confirmLeave = true }

    val total = session.items.sumOf { Money.parse(it.total) ?: 0L }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.import_title)) },
                navigationIcon = {
                    IconButton(onClick = { confirmLeave = true }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                },
            )
        },
        bottomBar = {
            if (!session.loading) {
                Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
                    Button(
                        enabled = !session.saving && session.items.isNotEmpty(),
                        onClick = {
                            scope.launch {
                                val n = session.items.size
                                val err = vm.saveImport()
                                if (err != null) {
                                    Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                                } else {
                                    Toast.makeText(context, context.getString(R.string.import_saved, n), Toast.LENGTH_SHORT).show()
                                    onClose()
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp).height(52.dp),
                    ) {
                        Text(stringResource(R.string.import_save_button, session.items.size, Money.format(total)))
                    }
                }
            }
        },
    ) { pad ->
        if (session.loading) {
            Column(
                Modifier.padding(pad).fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator()
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.import_recognizing, session.progress + 1, session.images.size))
            }
            return@Scaffold
        }
        LazyColumn(
            Modifier.padding(pad).fillMaxSize(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(stringResource(R.string.store), style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Store.entries.forEach { store ->
                                FilterChip(
                                    selected = session.store == store,
                                    onClick = { session.store = store },
                                    label = { Text(store.label) },
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(stringResource(R.string.purchase_date), style = MaterialTheme.typography.labelLarge)
                        OutlinedButton(onClick = { showDate = true }) {
                            Icon(Icons.Default.CalendarMonth, null)
                            Spacer(Modifier.width(6.dp))
                            Text(dayText(session.date))
                        }
                        Spacer(Modifier.height(8.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(session.images) { path ->
                                Thumb(path) { viewImage = path }
                            }
                        }
                        session.error?.let {
                            Text(stringResource(R.string.import_error, it), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                        }
                        if (session.items.isEmpty()) {
                            Text(
                                stringResource(R.string.import_none),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        } else {
                            Text(
                                stringResource(R.string.import_found, session.items.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }
                }
            }
            itemsIndexed(session.items, key = { _, it -> it.id }) { index, item ->
                val match = byName[normalizeProductName(item.name)]
                DraftCard(
                    item = item,
                    matchText = match?.let { m ->
                        val last = m.latestUnitPriceCents?.let { stringResource(R.string.import_match_last, unitPriceText(it, m.latestUnitType ?: m.unitType)) } ?: ""
                        stringResource(R.string.import_match, last)
                    },
                    onChange = { session.items[index] = it },
                    onDelete = { session.items.removeAt(index) },
                )
            }
            item {
                OutlinedButton(
                    onClick = { session.items += newDraft() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.Add, null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.import_add_row))
                }
            }
        }
    }

    if (showDate) {
        DatePickDialog(session.date, onPick = { session.date = it }, onDismiss = { showDate = false })
    }
    viewImage?.let { path -> ImageViewer(path) { viewImage = null } }
    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text(stringResource(R.string.import_discard_title)) },
            text = { Text(stringResource(R.string.import_discard_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmLeave = false
                    vm.cancelImport()
                    onClose()
                }) { Text(stringResource(R.string.discard)) }
            },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text(stringResource(R.string.import_keep)) } },
        )
    }
}

@Composable
private fun Thumb(path: String, onClick: () -> Unit) {
    val bitmap = rememberImage(path, maxWidth = 240)
    Surface(shape = RoundedCornerShape(6.dp), modifier = Modifier.size(64.dp, 110.dp).clickable(onClick = onClick)) {
        bitmap?.let { Image(it, null, contentScale = ContentScale.Crop) }
    }
}

@Composable
fun ImageViewer(path: String, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box {
                val bitmap = rememberImage(path)
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    bitmap?.let { Image(it, null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth) }
                }
                IconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                    Icon(Icons.Default.Close, stringResource(R.string.close))
                }
            }
        }
    }
}

@Composable
private fun DraftCard(
    item: DraftItem,
    matchText: String?,
    onChange: (DraftItem) -> Unit,
    onDelete: () -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                OutlinedTextField(
                    value = item.name,
                    onValueChange = { onChange(item.copy(name = it)) },
                    label = { Text(stringResource(R.string.product_name)) },
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, stringResource(R.string.delete)) }
            }
            if (matchText != null) {
                Text(
                    matchText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                UnitType.entries.forEach { unit ->
                    FilterChip(
                        selected = item.unitType == unit,
                        onClick = { onChange(item.copy(unitType = unit)) },
                        label = { Text(unit.label) },
                        modifier = Modifier.padding(end = 6.dp),
                    )
                }
            }
            Row(Modifier.padding(end = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                NumberField(
                    item.qty,
                    if (item.unitType == UnitType.KG) stringResource(R.string.field_weight) else stringResource(R.string.field_qty),
                    Modifier.weight(1f),
                ) { onChange(item.copy(qty = it)) }
                NumberField(
                    item.unitPrice,
                    if (item.unitType == UnitType.KG) stringResource(R.string.field_unit_price_kg) else stringResource(R.string.field_unit_price),
                    Modifier.weight(1.1f),
                ) { onChange(item.copy(unitPrice = it)) }
                NumberField(item.total, stringResource(R.string.field_paid), Modifier.weight(1.1f)) { onChange(item.copy(total = it)) }
            }
        }
    }
}

@Composable
fun NumberField(value: String, label: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { v -> onChange(v.filter { it.isDigit() || it == '.' }) },
        label = { Text(label, maxLines = 1) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier,
    )
}
