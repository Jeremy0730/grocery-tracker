package com.grocery.pricetracker.ui

import androidx.compose.ui.res.stringResource
import com.grocery.pricetracker.R
import com.grocery.pricetracker.str
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.grocery.pricetracker.data.ProductSummary
import com.grocery.pricetracker.domain.Money
import com.grocery.pricetracker.domain.matchesProductQuery
import com.grocery.pricetracker.model.Store
import com.grocery.pricetracker.model.UnitType

private enum class ProductFilter(private val labelRes: Int = 0, private val fixed: String = "") {
    ALL(R.string.filter_all), COLES(fixed = "Coles"), WOOLWORTHS(fixed = "Woolworths"), BARCODE(R.string.filter_barcode),
    NO_BARCODE(R.string.filter_no_barcode), KG(R.string.unit_kg);

    val label: String get() = if (labelRes != 0) str(labelRes) else fixed
}

private val primaryFilters = listOf(ProductFilter.ALL, ProductFilter.COLES, ProductFilter.WOOLWORTHS)
private val extraFilters = listOf(ProductFilter.BARCODE, ProductFilter.NO_BARCODE, ProductFilter.KG)

private enum class ProductSort(private val labelRes: Int) {
    RECENT(R.string.sort_recent), NAME(R.string.sort_name), COUNT(R.string.sort_count);

    val label: String get() = str(labelRes)
}

@Composable
fun ProductsTab(vm: AppViewModel, onOpenProduct: (Long) -> Unit) {
    val summaries by vm.summaries.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var scanning by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf(ProductFilter.ALL) }
    var sort by rememberSaveable { mutableStateOf(ProductSort.RECENT) }
    var moreOpen by remember { mutableStateOf(false) }
    val shown = remember(summaries, query, filter, sort) {
        summaries
            .filter { matchesProductQuery(it.name, it.barcodeText, query) }
            .filter {
                when (filter) {
                    ProductFilter.ALL -> true
                    ProductFilter.COLES -> (it.stores ?: "").contains(Store.COLES.name)
                    ProductFilter.WOOLWORTHS -> (it.stores ?: "").contains(Store.WOOLWORTHS.name)
                    ProductFilter.BARCODE -> it.barcodeCount > 0
                    ProductFilter.NO_BARCODE -> it.barcodeCount == 0
                    ProductFilter.KG -> (it.latestUnitType ?: it.unitType) == UnitType.KG
                }
            }
            .let { list ->
                when (sort) {
                    ProductSort.RECENT -> list.sortedWith(
                        compareByDescending<ProductSummary> { it.latestPurchasedAt ?: -1 }.thenBy { it.name },
                    )
                    ProductSort.NAME -> list.sortedBy { it.name.lowercase() }
                    ProductSort.COUNT -> list.sortedByDescending { it.purchaseCount }
                }
            }
    }

    if (scanning) BackHandler { scanning = false }
    if (scanning) {
        PackScan(
            vm = vm,
            onWords = { query = it.joinToString(" ") },
            onSearch = { scanning = false },
            onClose = { scanning = false },
            onOpenProduct = { id ->
                scanning = false
                onOpenProduct(id)
            },
            modifier = Modifier.fillMaxSize(),
        )
        return
    }

    Box(Modifier.fillMaxSize().then(keyboardLift())) {
        Column(Modifier.fillMaxSize()) {
            GradientHeader(
                title = stringResource(R.string.products),
                subtitle = stringResource(R.string.products_subtitle, summaries.size, summaries.count { it.barcodeCount > 0 }),
            ) {
                SearchBox(
                    query,
                    { query = it },
                    Modifier.padding(top = 12.dp),
                )
            }
            LazyColumn(
                Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 120.dp),
            ) {
                item {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        primaryFilters.forEach { f ->
                            FilterChip(
                                selected = filter == f,
                                onClick = { filter = f },
                                label = { Text(f.label) },
                                shape = RoundedCornerShape(20.dp),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                ),
                            )
                        }
                        Box {
                            FilterChip(
                                selected = filter in extraFilters,
                                onClick = { moreOpen = true },
                                label = { Text(if (filter in extraFilters) filter.label else stringResource(R.string.filter_more)) },
                                shape = RoundedCornerShape(20.dp),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                ),
                            )
                            DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
                                extraFilters.forEach { f ->
                                    DropdownMenuItem(
                                        text = { Text(f.label) },
                                        onClick = {
                                            filter = f
                                            moreOpen = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.count_products, shown.size),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        ProductSort.entries.forEach { s ->
                            Text(
                                s.label,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (sort == s) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                fontWeight = if (sort == s) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { sort = s }.padding(6.dp),
                            )
                        }
                    }
                }
                if (shown.isEmpty()) {
                    item {
                        Text(
                            if (summaries.isEmpty()) stringResource(R.string.no_products) else stringResource(R.string.no_match),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(40.dp),
                        )
                    }
                }
                items(shown, key = { it.id }) { item ->
                    ProductCard(item) { onOpenProduct(item.id) }
                }
            }
        }
        ExtendedFloatingActionButton(
            onClick = { scanning = true },
            icon = { Icon(Icons.Default.PhotoCamera, null) },
            text = { Text(stringResource(R.string.pack_camera)) },
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        )
    }
}

/** Keeps the list above the keyboard. The page already sits above the tab bar. */
@Composable
private fun keyboardLift(): Modifier {
    val density = LocalDensity.current
    val ime = WindowInsets.ime.getBottom(density)
    val nav = WindowInsets.navigationBars.getBottom(density)
    val bar = with(density) { 80.dp.roundToPx() }
    val lift = (ime - nav - bar).coerceAtLeast(0)
    return Modifier.padding(bottom = with(density) { lift.toDp() })
}

@Composable
private fun SearchBox(
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Search, null, tint = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(stringResource(R.string.search_hint), color = MaterialTheme.colorScheme.outline)
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (value.isNotEmpty()) {
            Icon(
                Icons.Default.Clear,
                stringResource(R.string.clear),
                tint = MaterialTheme.colorScheme.outline,
                modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { onChange("") },
            )
        }
    }
}

@Composable
private fun ProductCard(item: ProductSummary, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    item.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    val stores = (item.stores ?: "").split(',')
                        .mapNotNull { s -> Store.entries.find { it.name == s } }.distinct()
                    stores.forEach {
                        StoreBadge(it)
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        if (item.purchaseCount > 0) stringResource(R.string.times_bought, item.purchaseCount) else stringResource(R.string.not_bought),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (item.barcodeCount > 0) {
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Default.QrCode, stringResource(R.string.has_barcode), Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                val unit = item.latestUnitType ?: item.unitType
                item.latestUnitPriceCents?.let {
                    Text(Money.format(it), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (unit == UnitType.KG) stringResource(R.string.per_kg) else stringResource(R.string.per_each),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val min = item.minUnitPriceCents
                val max = item.maxUnitPriceCents
                if (min != null && max != null && min != max) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "${Money.format(min)}–${Money.format(max)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
        }
    }
}
