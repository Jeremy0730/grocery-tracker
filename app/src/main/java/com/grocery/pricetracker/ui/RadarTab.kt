package com.grocery.pricetracker.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.grocery.pricetracker.R
import com.grocery.pricetracker.data.WatchItemRow
import com.grocery.pricetracker.domain.DealState
import com.grocery.pricetracker.domain.DealVerdict
import com.grocery.pricetracker.domain.HalfPriceCycle
import com.grocery.pricetracker.domain.CataloguePricing
import com.grocery.pricetracker.domain.ColesStores
import com.grocery.pricetracker.domain.Money
import com.grocery.pricetracker.domain.PriceObservation
import com.grocery.pricetracker.domain.UnitBasis
import com.grocery.pricetracker.domain.UnitPrice
import com.grocery.pricetracker.model.Store
import androidx.compose.material3.OutlinedButton
import com.grocery.pricetracker.radar.ColesStorePrefs
import com.grocery.pricetracker.radar.RadarScheduler
import com.grocery.pricetracker.sync.SyncService
import java.time.Instant
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

@Composable
fun RadarTab(vm: AppViewModel, onOpenProduct: (Long) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val watchlist by vm.repo.observeWatchlist().collectAsStateWithLifecycle(emptyList())
    val status by SyncService.status.collectAsStateWithLifecycle()
    val running = status?.running == true && status?.task == SyncService.TASK_PRICES
    var editingTarget by remember { mutableStateOf<WatchItemRow?>(null) }
    var verdicts by remember { mutableStateOf<Map<Long, DealVerdict>>(emptyMap()) }
    var summaries by remember { mutableStateOf<Map<Long, CataloguePricing.MultiStoreSummary>>(emptyMap()) }
    var syncedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var retryState by remember { mutableStateOf(RadarScheduler.retryState(context)) }
    var pendingForceAll by remember { mutableStateOf(false) }

    LaunchedEffect(watchlist, status) {
        val weekStart = RadarScheduler.currentWeekStart()
        syncedIds = vm.repo.syncedWatchIdsForWeek(weekStart)
        retryState = RadarScheduler.retryState(context)
        val map = LinkedHashMap<Long, DealVerdict>()
        val sumMap = LinkedHashMap<Long, CataloguePricing.MultiStoreSummary>()
        for (row in watchlist) {
            val isKg = row.unitType == com.grocery.pricetracker.model.UnitType.KG
            val snaps = vm.repo.snapshotsForWatch(row.id)
            val observations = CataloguePricing.observationsFor(snaps, isKg)
            map[row.id] = HalfPriceCycle.analyse(observations, targetUnitCents = row.targetUnitPriceCents)
            CataloguePricing.summarizeCurrentWeek(snaps, isKg)?.let { sumMap[row.id] = it }
        }
        verdicts = map
        summaries = sumMap
    }

    val notifyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        SyncService.startPrices(context, forceRefreshAll = pendingForceAll)
    }
    fun startSync(forceAll: Boolean) {
        if (running) return
        pendingForceAll = forceAll
        if (Build.VERSION.SDK_INT >= 33) notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        else SyncService.startPrices(context, forceRefreshAll = forceAll)
    }

    val enabledWatches = watchlist.filter { it.enabled }
    val syncedThisWeek = enabledWatches.count { it.id in syncedIds }
    val pendingThisWeek = (enabledWatches.size - syncedThisWeek).coerceAtLeast(0)

    val dealCount = verdicts.values.count {
        it.state == DealState.RECORD_LOW || it.state == DealState.HALF_PRICE || it.state == DealState.BELOW_TARGET
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item {
            GradientHeader(
                title = stringResource(R.string.radar_title),
                subtitle = stringResource(R.string.radar_subtitle),
                actions = {
                    IconButton(onClick = { startSync(forceAll = pendingThisWeek == 0) }, enabled = !running) {
                        Icon(Icons.Default.Refresh, stringResource(R.string.radar_refresh), tint = androidx.compose.ui.graphics.Color.White)
                    }
                },
            ) {
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HeaderStat(
                        label = stringResource(R.string.radar_watching),
                        value = "${watchlist.size}",
                        modifier = Modifier.weight(1f),
                        icon = Icons.Filled.Radar,
                    )
                    HeaderStat(
                        label = stringResource(R.string.radar_deals),
                        value = "$dealCount",
                        modifier = Modifier.weight(1f),
                    )
                }
                if (running) {
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(
                        status?.message.orEmpty(),
                        color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.85f),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }

        if (enabledWatches.isNotEmpty()) {
            item {
                val timeFmt = remember { DateTimeFormatter.ofPattern("HH:mm") }
                val dateTimeFmt = remember { DateTimeFormatter.ofPattern("MM-dd HH:mm") }
                val lastSyncedText = retryState.lastSuccessAtMillis
                    .takeIf { it > 0L }
                    ?.let { Instant.ofEpochMilli(it).atZone(RadarScheduler.ZONE).format(dateTimeFmt) }
                val nextRetryText = retryState.nextRetryAtMillis
                    .takeIf { it > System.currentTimeMillis() }
                    ?.let { Instant.ofEpochMilli(it).atZone(RadarScheduler.ZONE).format(timeFmt) }
                Card(
                    Modifier.padding(horizontal = 16.dp, vertical = 10.dp).fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                stringResource(R.string.radar_week_progress, syncedThisWeek, enabledWatches.size),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            if (lastSyncedText != null) {
                                Text(
                                    stringResource(R.string.radar_last_sync, lastSyncedText),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        val storeState = remember(status, pendingThisWeek) { ColesStorePrefs.load(context) }
                        val activeIds = storeState.lastScannedStoreIds.ifEmpty { storeState.configuredStoreIds }
                        val storeNote = when {
                            storeState.usedDefaultFallback -> stringResource(R.string.radar_store_default)
                            activeIds.isNotEmpty() -> stringResource(
                                R.string.radar_store_local,
                                activeIds.joinToString(" · ") { ColesStores.displayName(it) },
                            )
                            else -> null
                        }
                        if (storeNote != null) {
                            Text(
                                storeNote,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (pendingThisWeek > 0) {
                            val pendingNote = if (nextRetryText != null) {
                                stringResource(R.string.radar_pending_with_retry, pendingThisWeek, nextRetryText)
                            } else {
                                stringResource(R.string.radar_pending_only, pendingThisWeek)
                            }
                            Text(
                                pendingNote,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        val lastErrRaw = retryState.lastError?.trim().orEmpty()
                        if (pendingThisWeek > 0 && lastErrRaw.isNotEmpty() && !running) {
                            val friendlyErr = when {
                                lastErrRaw.equals("blocked", true) -> stringResource(R.string.radar_err_blocked)
                                lastErrRaw.contains("503") -> stringResource(R.string.radar_err_unavailable)
                                lastErrRaw.contains("500") -> stringResource(R.string.radar_err_server)
                                else -> lastErrRaw
                            }
                            Text(
                                stringResource(R.string.radar_last_error, friendlyErr),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        } else if (!running && status?.task == SyncService.TASK_PRICES && !status?.message.isNullOrBlank()) {
                            Text(
                                status?.message.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (status?.failed == true) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (pendingThisWeek > 0) {
                                OutlinedButton(
                                    onClick = { startSync(forceAll = false) },
                                    enabled = !running,
                                ) {
                                    Text(stringResource(R.string.radar_retry_pending))
                                }
                            }
                            TextButton(
                                onClick = { startSync(forceAll = true) },
                                enabled = !running,
                            ) {
                                Text(stringResource(R.string.radar_refresh_all))
                            }
                        }
                    }
                }
            }
        }

        if (watchlist.isEmpty()) {
            item {
                Card(
                    Modifier.padding(16.dp).fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                ) {
                    Column(Modifier.padding(20.dp)) {
                        Icon(Icons.Outlined.Radar, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.radar_empty_title), fontWeight = FontWeight.SemiBold)
                        Text(
                            stringResource(R.string.radar_empty_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
        }

        items(watchlist, key = { it.id }) { row ->
            val verdict = verdicts[row.id]
            RadarWatchCard(
                row = row,
                verdict = verdict,
                summary = summaries[row.id],
                onOpen = { onOpenProduct(row.productId) },
                onEditTarget = { editingTarget = row },
                onToggle = { enabled ->
                    scope.launch { vm.repo.setWatchEnabled(row.id, enabled) }
                },
                onRemove = {
                    scope.launch { vm.repo.removeWatch(row.id) }
                },
            )
        }
    }

    val targetRow = editingTarget
    if (targetRow != null) {
        var text by remember(targetRow.id) {
            mutableStateOf(targetRow.targetUnitPriceCents?.let { Money.formatPlain(it) }.orEmpty())
        }
        AlertDialog(
            onDismissRequest = { editingTarget = null },
            title = { Text(stringResource(R.string.radar_target_title)) },
            text = {
                Column {
                    Text(
                        stringResource(R.string.radar_target_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text(stringResource(R.string.radar_target_label)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.padding(top = 8.dp).fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val cents = text.trim().takeIf { it.isNotEmpty() }?.let { Money.parse(it) }
                        vm.repo.setWatchTarget(targetRow.id, cents)
                        editingTarget = null
                    }
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = {
                TextButton(onClick = { editingTarget = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun RadarWatchCard(
    row: WatchItemRow,
    verdict: DealVerdict?,
    summary: CataloguePricing.MultiStoreSummary?,
    onOpen: () -> Unit,
    onEditTarget: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onRemove: () -> Unit,
) {
    Card(
        onClick = onOpen,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ProductImage(path = row.imagePath, name = row.productName, size = 44.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        row.productName,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StoreBadge(row.store)
                        if (!row.enabled) {
                            Text(
                                stringResource(R.string.radar_paused),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            val displayBasis = verdict?.currentBasis ?: if (row.unitType == com.grocery.pricetracker.model.UnitType.KG) UnitBasis.PER_KG else UnitBasis.EACH
            if (verdict != null) {
                Spacer(Modifier.height(10.dp))
                DealBadge(verdict.state)
                val unit = verdict.currentUnitCents
                val basis = verdict.currentBasis
                if (unit != null) {
                    val priceLabel = CataloguePricing.format(unit, displayBasis)
                    val was = verdict.currentWasCents?.takeIf { it > unit }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 4.dp),
                    ) {
                        val headline = when {
                            summary != null && summary.isReceiptFallback -> priceLabel
                            summary != null && summary.quotes.size > 1 -> stringResource(
                                R.string.radar_lowest_at,
                                priceLabel,
                                summary.lowest.storeName,
                            )
                            summary != null && summary.lowest.storeCode.isNotBlank() && summary.lowest.storeCode != "local" ->
                                "$priceLabel · ${summary.lowest.storeName}"
                            else -> priceLabel
                        }
                        Text(
                            headline,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        if (was != null) {
                            Text(
                                stringResource(R.string.radar_was_price, CataloguePricing.format(was, displayBasis)),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (summary != null && summary.isReceiptFallback) {
                        Text(
                            stringResource(R.string.radar_receipt_fallback),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    } else if (summary != null && summary.quotes.size > 1) {
                        val breakdown = summary.quotes.joinToString(" · ") { q ->
                            "${q.storeName} ${CataloguePricing.format(q.priceCents, displayBasis)}"
                        }
                        Text(
                            breakdown,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
                val stats = verdict.stats
                val parts = buildList {
                    stats.historicalLowUnitCents?.let {
                        add(stringResource(R.string.radar_stat_low, CataloguePricing.format(it, displayBasis)))
                    }
                    stats.medianIntervalDays?.let {
                        add(stringResource(R.string.radar_stat_cycle, it.toString()))
                    }
                    stats.daysSinceHalfPrice?.let {
                        add(stringResource(R.string.radar_stat_since, it.toString()))
                    }
                }
                if (parts.isNotEmpty()) {
                    Text(
                        parts.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }

            Row(
                Modifier.padding(top = 8.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val target = row.targetUnitPriceCents
                FilterChip(
                    selected = target != null,
                    onClick = onEditTarget,
                    label = {
                        Text(
                            if (target != null) {
                                stringResource(R.string.radar_target_value, CataloguePricing.format(target, displayBasis))
                            } else {
                                stringResource(R.string.radar_set_target)
                            },
                        )
                    },
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { onToggle(!row.enabled) }) {
                    Text(stringResource(if (row.enabled) R.string.radar_pause else R.string.radar_resume))
                }
                TextButton(onClick = onRemove) { Text(stringResource(R.string.remove)) }
            }
        }
    }
}

@Composable
fun DealBadge(state: DealState) {
    val (label, color) = when (state) {
        DealState.RECORD_LOW -> stringResource(R.string.radar_badge_record_low) to MaterialTheme.colorScheme.tertiary
        DealState.HALF_PRICE -> stringResource(R.string.radar_badge_half_price) to MaterialTheme.colorScheme.primary
        DealState.BELOW_TARGET -> stringResource(R.string.radar_badge_below_target) to MaterialTheme.colorScheme.secondary
        DealState.APPROACHING_CYCLE -> stringResource(R.string.radar_badge_wait) to MaterialTheme.colorScheme.outline
        DealState.MINOR_PROMO -> stringResource(R.string.radar_badge_minor) to MaterialTheme.colorScheme.onSurfaceVariant
        DealState.INSUFFICIENT_DATA -> stringResource(R.string.radar_badge_need_data) to MaterialTheme.colorScheme.onSurfaceVariant
        DealState.WATCHING -> stringResource(R.string.radar_badge_watching) to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(
        label,
        color = color,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
    )
}


