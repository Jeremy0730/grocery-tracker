package com.grocery.pricetracker.ui

import androidx.compose.ui.res.stringResource
import com.grocery.pricetracker.R
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.grocery.pricetracker.domain.Money
import com.grocery.pricetracker.domain.StorePlace
import com.grocery.pricetracker.model.Store
import com.grocery.pricetracker.model.UnitType
import kotlinx.coroutines.launch
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrderScreen(vm: AppViewModel, orderId: Long, onBack: () -> Unit, onOpenProduct: (Long) -> Unit) {
    val repo = vm.repo
    val scope = rememberCoroutineScope()
    val purchase by remember(orderId) { repo.observePurchase(orderId) }.collectAsStateWithLifecycle(null)
    val lines by remember(orderId) { repo.observeOrderLines(orderId) }.collectAsStateWithLifecycle(emptyList())
    var menu by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var pickDate by remember { mutableStateOf(false) }
    var viewImage by remember { mutableStateOf<String?>(null) }

    val p = purchase
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.order_detail)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
                actions = {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.more)) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.delete_order)) }, onClick = { menu = false; deleting = true })
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { pad ->
        if (p == null) return@Scaffold
        val total = lines.sumOf { it.lineTotalCents }
        val images = p.imagePaths.split('\n').filter { it.isNotBlank() }
        LazyColumn(
            Modifier.padding(pad).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            StoreBadge(p.store, label = StorePlace.label(p.store, p.storeName))
                            Text(
                                Money.format(total),
                                fontSize = 34.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                            Text(
                                stringResource(R.string.items_on_date, lines.size, dayText(p.purchasedAt)),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                        Store.entries.forEach { store ->
                            FilterChip(
                                selected = p.store == store,
                                onClick = {
                                    scope.launch { repo.updateOrder(p.id, store, LocalDate.ofEpochDay(p.purchasedAt)) }
                                },
                                label = { Text(store.label) },
                            )
                        }
                        OutlinedButton(onClick = { pickDate = true }) {
                            Icon(Icons.Default.CalendarMonth, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.change_date))
                        }
                    }
                    if (images.isNotEmpty()) {
                        Text(
                            stringResource(R.string.original_screenshots),
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(images) { path ->
                                val bmp = rememberImage(path, maxWidth = 240)
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.size(64.dp, 110.dp).clickable { viewImage = path },
                                ) { bmp?.let { Image(it, null, contentScale = ContentScale.Crop) } }
                            }
                        }
                    }
                }
            }
            item {
                SectionCard(title = stringResource(R.string.items)) {
                    lines.forEachIndexed { index, line ->
                        if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(
                            Modifier.fillMaxWidth().clickable { onOpenProduct(line.productId) }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ProductImage(line.imagePath, line.productName, 44.dp)
                            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                                Text(line.productName, style = MaterialTheme.typography.bodyMedium)
                                val detail = if (line.unitType == UnitType.KG) {
                                    "${qtyText(line.quantity, line.unitType)} @ ${unitPriceText(line.unitPriceCents, line.unitType)}"
                                } else if (line.quantity != 1.0) {
                                    "${qtyText(line.quantity, line.unitType)} @ ${Money.format(line.unitPriceCents)}"
                                } else {
                                    null
                                }
                                detail?.let {
                                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Text(Money.format(line.lineTotalCents), fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }

    if (pickDate && p != null) {
        DatePickDialog(
            LocalDate.ofEpochDay(p.purchasedAt),
            onPick = { d -> scope.launch { repo.updateOrder(p.id, p.store, d) } },
            onDismiss = { pickDate = false },
        )
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text(stringResource(R.string.delete_order_title)) },
            text = { Text(stringResource(R.string.delete_order_text)) },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        repo.deleteOrder(orderId)
                        deleting = false
                        onBack()
                    }
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    viewImage?.let { ImageViewer(it) { viewImage = null } }
}

