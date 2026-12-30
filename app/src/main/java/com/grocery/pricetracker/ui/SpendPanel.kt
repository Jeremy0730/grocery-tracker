package com.grocery.pricetracker.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Leaderboard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import com.grocery.pricetracker.DatePrefs
import com.grocery.pricetracker.R
import com.grocery.pricetracker.data.OrderSummary
import com.grocery.pricetracker.domain.Money
import com.grocery.pricetracker.domain.SpendChart
import com.grocery.pricetracker.domain.SpendGrain
import com.grocery.pricetracker.domain.SpendPoint
import com.grocery.pricetracker.domain.SpendPreset
import com.grocery.pricetracker.domain.StorePlace
import com.grocery.pricetracker.model.Store
import java.time.LocalDate
import kotlin.math.roundToInt

fun DateRange.toSpendPreset(): SpendPreset = when (this) {
    DateRange.WEEK -> SpendPreset.WEEK
    DateRange.MONTH -> SpendPreset.MONTH
    DateRange.QUARTER -> SpendPreset.QUARTER
    DateRange.YEAR -> SpendPreset.YEAR
    DateRange.ALL, DateRange.CUSTOM -> SpendPreset.AUTO
}

/** Spending bars and per-store totals for the orders header. Collapsed by the caller. */
@Composable
fun SpendPanel(
    orders: List<OrderSummary>,
    rangeStart: LocalDate?,
    rangeEnd: LocalDate?,
    preset: SpendPreset,
) {
    val today = LocalDate.now()
    val window = SpendChart.window(rangeStart, rangeEnd, orders.map { it.purchasedAt }, today)
    Column(
        Modifier
            .padding(top = 12.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (orders.isEmpty() || window == null) {
            Text(
                stringResource(R.string.spend_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            )
        } else {
            val (start, end) = window
            val span = SpendChart.spanDays(start, end)
            val grain = SpendChart.grain(preset, span)
            val points = SpendChart.points(orders.map { it.purchasedAt to it.totalCents }, start, end, grain)
            SpendBars(points, grain, preset, span)
            StoreRanks(orders)
        }
    }
}

@Composable
private fun SpendBars(
    points: List<SpendPoint>,
    grain: SpendGrain,
    preset: SpendPreset,
    spanDays: Long,
) {
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()
    val max = points.maxOfOrNull { it.cents } ?: 0L
    val page = SpendChart.pagedMonths(preset, spanDays) && points.size > 12
    var selected by remember(points.map { it.start }) { mutableStateOf<LocalDate?>(null) }
    var jumped by remember(points.firstOrNull()?.start, points.size) { mutableStateOf(false) }
    val chosen = points.firstOrNull { it.start == selected }
    LaunchedEffect(page, scrollState.maxValue) {
        if (page && !jumped && scrollState.maxValue > 0) {
            scrollState.scrollTo(scrollState.maxValue)
            jumped = true
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PanelTitle(Icons.Outlined.BarChart, stringResource(R.string.spend_chart))
            Spacer(Modifier.weight(1f))
            if (chosen == null) {
                Text(
                    stringResource(R.string.spend_peak, Money.format(max)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (chosen != null) {
            val amount = Money.format(chosen.cents)
            val fromText = DatePrefs.format(chosen.from)
            val toText = DatePrefs.format(chosen.to)
            val single = if (chosen.from == chosen.to) {
                stringResource(R.string.spend_bar, fromText, amount)
            } else {
                stringResource(R.string.spend_span, fromText, toText, amount)
            }
            val style = MaterialTheme.typography.titleSmall.copy(
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val measurer = rememberTextMeasurer()
                val fits = chosen.from == chosen.to ||
                    measurer.measure(single, style).size.width <= with(LocalDensity.current) { maxWidth.toPx() }
                if (fits) {
                    Text(single, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.End, style = style)
                } else {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                        Text("$fromText –", textAlign = TextAlign.End, style = style)
                        Text(
                            stringResource(R.string.spend_bar, toText, amount),
                            textAlign = TextAlign.End,
                            style = style,
                        )
                    }
                }
            }
        }
        if (points.isNotEmpty()) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val viewport = maxWidth
                val slot = if (page) viewport / 12 else viewport / points.size.coerceAtLeast(1)
                val measurer = rememberTextMeasurer()
                val labelStyle = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Bold)
                val fullLabel = axisLabel(points.first().start, grain)
                val fullWidth = measurer.measure(fullLabel, labelStyle).size.width
                val slotPx = with(LocalDensity.current) { slot.toPx() }
                val dropYear = fullWidth > slotPx
                Box(Modifier.fillMaxWidth().height(132.dp)) {
                    Row(
                        if (page) Modifier.horizontalScroll(scrollState).height(132.dp)
                        else Modifier.fillMaxWidth().height(132.dp),
                    ) {
                        points.forEach { point ->
                            val label = axisLabel(point.start, grain, dropYear)
                            SpendBar(
                                cents = point.cents,
                                max = max.coerceAtLeast(1L),
                                label = label,
                                selected = point.start == selected,
                                onClick = { selected = if (selected == point.start) null else point.start },
                                modifier = if (page) Modifier.width(slot).fillMaxHeight()
                                else Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                    }
                    if (page && scrollState.maxValue > 0) {
                        val distance = with(LocalDensity.current) { viewport.toPx() }
                        if (scrollState.value > 0) {
                            EdgeFade(atStart = true)
                            IconButton(
                                onClick = { scope.launch { scrollState.animateScrollBy(-distance) } },
                                modifier = Modifier.align(Alignment.CenterStart).size(36.dp),
                            ) {
                                Icon(Icons.Filled.ChevronLeft, stringResource(R.string.spend_scroll), tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                        if (scrollState.value < scrollState.maxValue) {
                            EdgeFade(atStart = false)
                            IconButton(
                                onClick = { scope.launch { scrollState.animateScrollBy(distance) } },
                                modifier = Modifier.align(Alignment.CenterEnd).size(36.dp),
                            ) {
                                Icon(Icons.Filled.ChevronRight, stringResource(R.string.spend_scroll), tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
            if (page) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.ChevronLeft, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(
                        stringResource(R.string.spend_scroll),
                        modifier = Modifier.padding(horizontal = 4.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Icon(Icons.Filled.ChevronRight, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
private fun BoxScope.EdgeFade(atStart: Boolean) {
    val color = MaterialTheme.colorScheme.surfaceContainerHigh
    Box(
        Modifier
            .align(if (atStart) Alignment.CenterStart else Alignment.CenterEnd)
            .width(28.dp)
            .fillMaxHeight()
            .background(
                Brush.horizontalGradient(
                    if (atStart) listOf(color, Color.Transparent) else listOf(Color.Transparent, color),
                ),
            ),
    )
}

@Composable
private fun SpendBar(
    cents: Long,
    max: Long,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val bar = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    Column(
        modifier.clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.BottomCenter) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(MaterialTheme.colorScheme.outlineVariant),
            )
            if (cents > 0L) {
                val fraction = (cents.toFloat() / max.toFloat()).coerceIn(0.04f, 1f)
                Box(
                    Modifier
                        .fillMaxWidth(if (selected) 0.78f else 0.62f)
                        .fillMaxHeight(fraction)
                        .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                        .background(bar),
                )
            }
        }
        Text(
            label,
            fontSize = 10.sp,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun StoreRanks(orders: List<OrderSummary>) {
    val ranked = orders.groupBy { StorePlace.label(it.store, it.storeName).lowercase() }
        .map { (_, list) ->
            val sample = list.first()
            RankedStore(sample.store, StorePlace.label(sample.store, sample.storeName), list.sumOf { it.totalCents })
        }
        .sortedWith(compareByDescending<RankedStore> { it.cents }.thenBy { it.label.lowercase() })
    val total = ranked.sumOf { it.cents }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PanelTitle(Icons.Outlined.Leaderboard, stringResource(R.string.spend_by_store))
        ranked.forEachIndexed { index, place ->
            val cents = place.cents
            val share = if (total <= 0L) 0f else cents.toFloat() / total
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${index + 1}",
                        modifier = Modifier.width(18.dp),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Icon(Icons.Filled.Storefront, null, tint = storeColor(place.chain), modifier = Modifier.size(16.dp))
                    Text(
                        place.label,
                        modifier = Modifier.weight(1f).padding(start = 6.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(R.string.spend_share, (share * 100).roundToInt()),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        Money.format(cents),
                        modifier = Modifier.padding(start = 8.dp),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Box(
                    Modifier
                        .padding(start = 18.dp)
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(share.coerceIn(0f, 1f))
                            .background(storeColor(place.chain)),
                    )
                }
            }
        }
    }
}

@Composable
private fun PanelTitle(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        Text(
            text,
            modifier = Modifier.padding(start = 6.dp),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

private data class RankedStore(val chain: Store, val label: String, val cents: Long)

private fun axisLabel(date: LocalDate, grain: SpendGrain, dropYear: Boolean = false): String =
    if (grain == SpendGrain.MONTH) DatePrefs.formatMonth(date, dropYear) else DatePrefs.format(date, dropYear)
