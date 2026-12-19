package com.grocery.pricetracker.ui

import androidx.compose.ui.res.stringResource
import com.grocery.pricetracker.R
import com.grocery.pricetracker.str
import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.grocery.pricetracker.data.BarcodeLink
import com.grocery.pricetracker.data.BarcodeLookup
import com.grocery.pricetracker.domain.Money
import com.grocery.pricetracker.domain.matchesProductQuery
import com.grocery.pricetracker.domain.priceStats
import com.grocery.pricetracker.domain.shelfComparison
import com.grocery.pricetracker.model.UnitType
import com.grocery.pricetracker.ocr.Recognizer
import kotlinx.coroutines.launch

internal sealed interface ScanResult {
    data class Found(val lookup: BarcodeLookup) : ScanResult
    data class NotFound(val code: String) : ScanResult
}

/** [bindProductId] != null: scan once and bind the code to that product. */
@Composable
fun ScanScreen(
    vm: AppViewModel,
    bindProductId: Long?,
    onBack: () -> Unit,
    onOpenProduct: (Long) -> Unit,
    inTab: Boolean = false,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) permission.launch(Manifest.permission.CAMERA) }

    var result by remember { mutableStateOf<ScanResult?>(null) }
    var busy by remember { mutableStateOf(false) }
    var torch by remember { mutableStateOf(false) }
    var manual by remember { mutableStateOf(false) }
    var bindConflict by remember { mutableStateOf<String?>(null) }

    fun handle(code: String) {
        if (busy || result != null || bindConflict != null) return
        busy = true
        scope.launch {
            try {
                if (bindProductId != null) {
                    val link = vm.repo.addBarcode(bindProductId, code)
                    if (link is BarcodeLink.UsedByOther) {
                        bindConflict = str(R.string.barcode_bound_to, code, link.productName)
                    } else {
                        Toast.makeText(context, barcodeLinkMessage(link) + "：$code", Toast.LENGTH_SHORT).show()
                        onBack()
                    }
                } else {
                    val found = vm.repo.lookupBarcode(code)
                    result = if (found != null) ScanResult.Found(found) else ScanResult.NotFound(code)
                }
            } finally {
                busy = false
            }
        }
    }

    val galleryPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val code = runCatching { Recognizer.readBarcode(context, uri) }.getOrNull()
                if (code == null) Toast.makeText(context, context.getString(R.string.no_barcode_in_image), Toast.LENGTH_SHORT).show() else handle(code)
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (granted) {
            BarcodeCamera(
                paused = result != null || busy || manual || bindConflict != null,
                torch = torch,
                onCode = ::handle,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                Modifier.align(Alignment.Center)
                    .padding(bottom = 120.dp)
                    .size(280.dp, 160.dp)
                    .border(2.dp, Color.White.copy(alpha = 0.8f), RoundedCornerShape(12.dp)),
            )
        } else {
            Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.camera_needed_scan), color = Color.White)
                Spacer(Modifier.size(12.dp))
                Button(onClick = { permission.launch(Manifest.permission.CAMERA) }) { Text(stringResource(R.string.grant)) }
            }
        }

        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val iconColors = IconButtonDefaults.iconButtonColors(containerColor = Color.Black.copy(alpha = 0.45f), contentColor = Color.White)
            if (!inTab) {
                IconButton(onClick = onBack, colors = iconColors) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
            }
            Text(
                if (bindProductId != null) stringResource(R.string.scan_to_bind) else stringResource(R.string.scan_price),
                color = Color.White,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
            IconButton(onClick = { manual = true }, colors = iconColors) { Icon(Icons.Default.Keyboard, stringResource(R.string.enter_manually)) }
            IconButton(
                onClick = { galleryPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                colors = iconColors,
            ) { Icon(Icons.Default.Image, stringResource(R.string.from_photo)) }
            IconButton(onClick = { torch = !torch }, colors = iconColors) {
                Icon(if (torch) Icons.Default.FlashOn else Icons.Default.FlashOff, stringResource(R.string.torch))
            }
        }

        val r = result
        if (r == null) {
            Text(
                stringResource(R.string.scan_hint),
                color = Color.White,
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 48.dp),
            )
        } else {
            ScanResultSheet(
                vm = vm,
                result = r,
                onContinue = { result = null },
                onOpenProduct = onOpenProduct,
                onResult = { result = it },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }

    if (manual) {
        var code by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { manual = false },
            title = { Text(stringResource(R.string.enter_barcode)) },
            text = {
                OutlinedTextField(
                    value = code,
                    onValueChange = { v -> code = v.filter { it.isLetterOrDigit() } },
                    singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Number,
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    manual = false
                    if (code.isNotBlank()) handle(code)
                }) { Text(stringResource(R.string.find)) }
            },
            dismissButton = { TextButton(onClick = { manual = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    bindConflict?.let { msg ->
        AlertDialog(
            onDismissRequest = { bindConflict = null },
            title = { Text(stringResource(R.string.barcode_in_use)) },
            text = { Text(stringResource(R.string.barcode_in_use_text, msg)) },
            confirmButton = { TextButton(onClick = { bindConflict = null }) { Text(stringResource(R.string.got_it)) } },
        )
    }
}

@Composable
internal fun ScanResultSheet(
    vm: AppViewModel,
    result: ScanResult,
    onContinue: () -> Unit,
    onOpenProduct: (Long) -> Unit,
    onResult: (ScanResult) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    Surface(
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        modifier = modifier.fillMaxWidth().heightIn(max = 560.dp),
    ) {
        Column(
            Modifier.navigationBarsPadding().padding(16.dp).verticalScroll(rememberScrollState()),
        ) {
            when (result) {
                is ScanResult.Found -> FoundPanel(
                    vm = vm,
                    lookup = result.lookup,
                    onDetail = { onOpenProduct(result.lookup.product.id) },
                )
                is ScanResult.NotFound -> NotFoundPanel(vm, result.code) { productId ->
                    scope.launch {
                        val found = vm.repo.lookupBarcode(result.code)
                        onResult(if (found != null) ScanResult.Found(found) else result)
                        if (found == null && productId > 0) onOpenProduct(productId)
                    }
                }
            }
            OutlinedButton(onClick = onContinue, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text(stringResource(R.string.continue_scan))
            }
        }
    }
}

@Composable
private fun FoundPanel(vm: AppViewModel, lookup: BarcodeLookup, onDetail: () -> Unit) {
    val scope = rememberCoroutineScope()
    val stats = priceStats(lookup.history)
    var shelf by remember { mutableStateOf("") }
    var comparison by remember { mutableStateOf<String?>(null) }
    val unit = stats.latest?.unitType ?: lookup.product.unitType

    Text(
        lookup.product.name,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
    )
    Text(
        stringResource(R.string.barcode_n, lookup.code),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val latest = stats.latest
    if (latest == null) {
        Text(stringResource(R.string.bought_never), modifier = Modifier.padding(vertical = 8.dp))
    } else {
        Text(
            stringResource(R.string.bought_times, lookup.history.size),
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(top = 6.dp),
        )
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Column {
                Text(stringResource(R.string.latest_short), style = MaterialTheme.typography.labelSmall)
                Text(unitPriceText(latest.unitPriceCents, latest.unitType), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Column {
                Text(stringResource(R.string.low), style = MaterialTheme.typography.labelSmall)
                Text(stats.minCents?.let { Money.format(it) } ?: "-", style = MaterialTheme.typography.titleLarge, color = PriceDown)
            }
            Column {
                Text(stringResource(R.string.high), style = MaterialTheme.typography.labelSmall)
                Text(stats.maxCents?.let { Money.format(it) } ?: "-", style = MaterialTheme.typography.titleLarge, color = PriceUp)
            }
        }
        lookup.history.take(5).forEach {
            HistoryRow(it)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
            NumberField(shelf, if (unit == UnitType.KG) stringResource(R.string.field_shelf_kg) else stringResource(R.string.field_shelf), Modifier.weight(1f)) {
                shelf = it
                comparison = null
            }
            Spacer(Modifier.width(8.dp))
            Button(onClick = {
                val cents = Money.parse(shelf) ?: return@Button
                comparison = shelfComparison(cents, lookup.history)
                scope.launch { vm.repo.saveShelf(lookup.product.id, cents, unit, null) }
            }) { Text(stringResource(R.string.compare)) }
        }
        comparison?.let {
            Text(it, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 6.dp))
        }
    }
    TextButton(onClick = onDetail) { Text(stringResource(R.string.view_full)) }
}

@Composable
private fun NotFoundPanel(vm: AppViewModel, code: String, onBound: (Long) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val summaries by vm.summaries.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }

    Text(stringResource(R.string.barcode_not_found, code), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Text(
        stringResource(R.string.not_found_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 6.dp),
    )
    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        placeholder = { Text(stringResource(R.string.search_bought)) },
        leadingIcon = { Icon(Icons.Default.Search, null) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    val candidates = summaries
        .filter { matchesProductQuery(it.name, null, query) }
        .sortedByDescending { it.latestPurchasedAt ?: -1 }
        .take(30)
    LazyColumn(Modifier.heightIn(max = 260.dp)) {
        items(candidates, key = { it.id }) { s ->
            Row(
                Modifier.fillMaxWidth().clickable {
                    scope.launch {
                        val link = vm.repo.addBarcode(s.id, code)
                        Toast.makeText(context, barcodeLinkMessage(link), Toast.LENGTH_SHORT).show()
                        onBound(0)
                    }
                }.padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(s.name, modifier = Modifier.weight(1f))
                s.latestUnitPriceCents?.let {
                    Text(unitPriceText(it, s.latestUnitType ?: s.unitType), style = MaterialTheme.typography.labelMedium)
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
    TextButton(onClick = { creating = true }) { Text(stringResource(R.string.new_and_bind)) }

    if (creating) {
        var name by remember { mutableStateOf("") }
        var unit by remember { mutableStateOf(UnitType.EACH) }
        AlertDialog(
            onDismissRequest = { creating = false },
            title = { Text(stringResource(R.string.new_product)) },
            text = {
                Column {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(stringResource(R.string.name)) })
                    Row(Modifier.padding(top = 6.dp)) {
                        UnitType.entries.forEach { u ->
                            FilterChip(
                                selected = unit == u,
                                onClick = { unit = u },
                                label = { Text(u.label) },
                                modifier = Modifier.padding(end = 6.dp),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (name.trim().length < 2) return@TextButton
                    scope.launch {
                        val id = vm.repo.createProduct(name, unit)
                        val link = vm.repo.addBarcode(id, code)
                        Toast.makeText(context, barcodeLinkMessage(link), Toast.LENGTH_SHORT).show()
                        creating = false
                        onBound(id)
                    }
                }) { Text(stringResource(R.string.create)) }
            },
            dismissButton = { TextButton(onClick = { creating = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
