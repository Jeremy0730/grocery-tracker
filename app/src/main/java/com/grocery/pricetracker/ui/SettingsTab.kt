package com.grocery.pricetracker.ui

import androidx.compose.ui.res.stringResource
import com.grocery.pricetracker.R
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Info
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.grocery.pricetracker.sync.ImapConfig
import com.grocery.pricetracker.domain.ColesStores
import com.grocery.pricetracker.radar.ColesStorePrefs
import com.grocery.pricetracker.sync.ImapPrefs
import com.grocery.pricetracker.sync.ImapReceiptClient
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.grocery.pricetracker.DateOrder
import com.grocery.pricetracker.DatePrefs
import com.grocery.pricetracker.DateSeparator
import com.grocery.pricetracker.model.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import android.net.Uri
import com.grocery.pricetracker.data.BackupArchive
import com.grocery.pricetracker.LocaleHelper
import com.grocery.pricetracker.update.UpdatePrefs
import com.grocery.pricetracker.update.UpdateState
import com.grocery.pricetracker.update.Updater
import com.grocery.pricetracker.update.updateStatusText
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Palette
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Language
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Switch

@Composable
fun SettingsTab(vm: AppViewModel, onConnect: (Store) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val summaries by vm.summaries.collectAsStateWithLifecycle()
    val orders by vm.orders.collectAsStateWithLifecycle()

    var pendingImport by remember { mutableStateOf<Uri?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = context.getString(R.string.exporting)
            val msg = try {
                val r = withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { BackupArchive.export(context, vm.repo, it) }
                        ?: error(context.getString(R.string.err_write_file))
                }
                context.getString(R.string.exported, r.products, r.orders, r.images)
            } catch (e: Exception) {
                context.getString(R.string.export_failed, e.message ?: "")
            }
            busy = null
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        pendingImport = uri
    }
    val eReceiptPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        vm.importEReceiptUri(uri) { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }
    var showImapDialog by remember { mutableStateOf(false) }
    var showStoreDialog by remember { mutableStateOf(false) }
    var colesStoreState by remember { mutableStateOf(ColesStorePrefs.load(context)) }
    var imapBusy by remember { mutableStateOf(false) }
    var imapConfig by remember { mutableStateOf(ImapPrefs.load(context)) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        GradientHeader(title = stringResource(R.string.settings), subtitle = stringResource(R.string.settings_subtitle))
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            SectionCard(title = stringResource(R.string.accounts_title)) {
                Text(
                    stringResource(R.string.accounts_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SettingRow(Icons.Default.Sync, "Woolworths", stringResource(R.string.ww_desc)) {
                    onConnect(Store.WOOLWORTHS)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingRow(Icons.Default.Sync, "Coles", stringResource(R.string.coles_desc)) {
                    onConnect(Store.COLES)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingRow(
                    Icons.Default.Info,
                    stringResource(R.string.coles_store_title),
                    if (colesStoreState.configuredStoreIds.isNotEmpty()) {
                        colesStoreState.configuredStoreIds.joinToString("、") { ColesStores.displayName(it) }
                    } else if (colesStoreState.lastScannedStoreIds.isNotEmpty()) {
                        stringResource(
                            R.string.coles_store_auto_detected,
                            colesStoreState.lastScannedStoreIds.joinToString("、") { ColesStores.displayName(it) },
                        )
                    } else {
                        stringResource(R.string.coles_store_auto)
                    },
                ) {
                    colesStoreState = ColesStorePrefs.load(context)
                    showStoreDialog = true
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingRow(
                    Icons.Default.Receipt,
                    stringResource(R.string.ereceipt_import_title),
                    stringResource(R.string.ereceipt_import_desc),
                ) {
                    eReceiptPicker.launch(arrayOf("application/pdf", "message/rfc822", "text/plain", "text/html", "*/*"))
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingRow(
                    Icons.Default.Email,
                    stringResource(R.string.imap_title),
                    if (imapBusy) stringResource(R.string.imap_syncing)
                    else if (imapConfig.isConfigured) stringResource(R.string.imap_configured_desc, imapConfig.email)
                    else stringResource(R.string.imap_desc),
                ) {
                    imapConfig = ImapPrefs.load(context)
                    showImapDialog = true
                }
            }

            SectionCard(title = stringResource(R.string.data)) {
                Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.SpaceAround) {
                    Stat(stringResource(R.string.products), summaries.size)
                    Stat(stringResource(R.string.orders), orders.size)
                    Stat(stringResource(R.string.purchases), summaries.sumOf { it.purchaseCount })
                    Stat(stringResource(R.string.barcodes_short), summaries.sumOf { it.barcodeCount })
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingRow(Icons.Default.CloudUpload, stringResource(R.string.export_data), busy ?: stringResource(R.string.export_desc)) {
                    if (busy == null) exporter.launch("grocery-tracker-backup-${LocalDate.now()}.zip")
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingRow(Icons.Default.CloudDownload, stringResource(R.string.import_data), stringResource(R.string.import_desc)) {
                    if (busy == null) {
                        importer.launch(arrayOf("application/zip", "application/json", "text/plain", "application/octet-stream"))
                    }
                }
            }

            SectionCard(title = stringResource(R.string.appearance)) {
                ThemeRow()
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                LanguageRow()
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                DateFormatRow()
            }

            SectionCard(title = stringResource(R.string.about)) {
                val update by Updater.state.collectAsStateWithLifecycle()
                SettingRow(
                    Icons.Default.SystemUpdate,
                    stringResource(R.string.update_check),
                    updateStatusText(update) ?: stringResource(R.string.update_current_version, appVersion(context)),
                ) {
                    if (update !is UpdateState.Checking && update !is UpdateState.Downloading) Updater.check(context)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                var auto by remember { mutableStateOf(UpdatePrefs.auto(context)) }
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    SettingIcon(Icons.Default.Autorenew)
                    Column(Modifier.weight(1f).padding(start = 14.dp, end = 8.dp)) {
                        Text(stringResource(R.string.update_auto), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(R.string.update_auto_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = auto, onCheckedChange = { auto = it; UpdatePrefs.setAuto(context, it) })
                }
            }
            Box(Modifier.height(8.dp))
        }
    }


    if (showStoreDialog) {
        var input by remember(colesStoreState) { mutableStateOf(colesStoreState.configuredStoreIds.joinToString(", ")) }
        AlertDialog(
            onDismissRequest = { showStoreDialog = false },
            title = { Text(stringResource(R.string.coles_store_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.coles_store_dialog_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        label = { Text(stringResource(R.string.coles_store_label)) },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    ColesStorePrefs.setConfiguredStoreIds(context, input)
                    colesStoreState = ColesStorePrefs.load(context)
                    showStoreDialog = false
                }) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showStoreDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (showImapDialog) {
        var host by remember(imapConfig) { mutableStateOf(imapConfig.host) }
        var port by remember(imapConfig) { mutableStateOf(imapConfig.port.toString()) }
        var useSsl by remember(imapConfig) { mutableStateOf(imapConfig.useSsl) }
        var email by remember(imapConfig) { mutableStateOf(imapConfig.email) }
        var password by remember(imapConfig) { mutableStateOf(imapConfig.password) }
        var folder by remember(imapConfig) { mutableStateOf(imapConfig.folder) }
        var sender by remember(imapConfig) { mutableStateOf(imapConfig.senderFilter) }

        fun currentDraft() = ImapConfig(
            host = host.trim(),
            port = port.trim().toIntOrNull() ?: 993,
            useSsl = useSsl,
            email = email.trim(),
            password = password,
            folder = folder.trim().ifBlank { "INBOX" },
            senderFilter = sender.trim().ifBlank { "coles" },
            lastSyncAtMillis = imapConfig.lastSyncAtMillis,
        )

        AlertDialog(
            onDismissRequest = { if (!imapBusy) showImapDialog = false },
            title = { Text(stringResource(R.string.imap_title)) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        stringResource(R.string.imap_outlook_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = host,
                        onValueChange = { host = it },
                        label = { Text(stringResource(R.string.imap_host)) },
                        placeholder = { Text("imap.gmail.com") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = port,
                            onValueChange = { port = it.filter { ch -> ch.isDigit() } },
                            label = { Text(stringResource(R.string.imap_port)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("SSL", style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.width(4.dp))
                            Switch(checked = useSsl, onCheckedChange = { useSsl = it })
                        }
                    }
                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it },
                        label = { Text(stringResource(R.string.imap_email)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text(stringResource(R.string.imap_password)) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = folder,
                            onValueChange = { folder = it },
                            label = { Text(stringResource(R.string.imap_folder)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = sender,
                            onValueChange = { sender = it },
                            label = { Text(stringResource(R.string.imap_sender)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !imapBusy,
                    onClick = {
                        val cfg = currentDraft()
                        ImapPrefs.save(context, cfg)
                        imapConfig = cfg
                        if (!cfg.isConfigured) {
                            Toast.makeText(context, context.getString(R.string.imap_incomplete), Toast.LENGTH_SHORT).show()
                            return@TextButton
                        }
                        imapBusy = true
                        scope.launch {
                            val msg = try {
                                val res = ImapReceiptClient.syncReceipts(cfg, vm.repo)
                                ImapPrefs.markSynced(context)
                                imapConfig = ImapPrefs.load(context)
                                context.getString(R.string.imap_sync_done, res.imported, res.duplicatesSkipped, res.scannedEmails)
                            } catch (e: Exception) {
                                context.getString(R.string.imap_sync_failed, e.message ?: "")
                            }
                            imapBusy = false
                            showImapDialog = false
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        }
                    },
                ) { Text(if (imapBusy) stringResource(R.string.imap_syncing) else stringResource(R.string.imap_save_and_sync)) }
            },
            dismissButton = {
                Row {
                    TextButton(
                        enabled = !imapBusy,
                        onClick = {
                            val cfg = currentDraft()
                            ImapPrefs.save(context, cfg)
                            imapConfig = cfg
                            showImapDialog = false
                        },
                    ) { Text(stringResource(R.string.save)) }
                    TextButton(
                        enabled = !imapBusy,
                        onClick = { showImapDialog = false },
                    ) { Text(stringResource(R.string.cancel)) }
                }
            },
        )
    }

    pendingImport?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text(stringResource(R.string.replace_title)) },
            text = { Text(stringResource(R.string.replace_text, summaries.size, orders.size)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingImport = null
                    scope.launch {
                        busy = context.getString(R.string.importing)
                        val msg = try {
                            val n = withContext(Dispatchers.IO) {
                                context.contentResolver.openInputStream(uri)?.use { BackupArchive.import(context, vm.repo, it) }
                                    ?: error(context.getString(R.string.err_read_file))
                            }
                            context.getString(R.string.imported_products, n)
                        } catch (e: Exception) {
                            context.getString(R.string.import_failed, e.message ?: "")
                        }
                        busy = null
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    }
                }) { Text(stringResource(R.string.replace), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingImport = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun Stat(label: String, value: Int) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("$value", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ThemeRow() {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val current = ThemePrefs.palette
    Box {
        SettingRow(Icons.Default.Palette, stringResource(R.string.theme), stringResource(current.labelRes)) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            AppPalette.entries.forEach { palette ->
                DropdownMenuItem(
                    text = { Text(stringResource(palette.labelRes)) },
                    leadingIcon = {
                        Box(
                            Modifier.size(22.dp).clip(CircleShape)
                                .background(androidx.compose.ui.graphics.Brush.linearGradient(palette.header)),
                        )
                    },
                    trailingIcon = { if (palette == current) Icon(Icons.Default.Check, null) },
                    onClick = {
                        open = false
                        ThemePrefs.set(context, palette)
                    },
                )
            }
        }
    }
}

@Composable
private fun LanguageRow() {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val current = LocaleHelper.current(context)
    val options = listOf(
        LocaleHelper.SYSTEM to stringResource(R.string.language_system),
        "en" to stringResource(R.string.language_en),
        "zh-CN" to stringResource(R.string.language_zh),
    )
    Box {
        SettingRow(
            Icons.Default.Language,
            stringResource(R.string.language),
            if (LocaleHelper.supported) options.first { it.first == current }.second else stringResource(R.string.language_hint),
        ) { if (LocaleHelper.supported) open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (tag, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    trailingIcon = { if (tag == current) Icon(Icons.Default.Check, null) },
                    onClick = {
                        open = false
                        LocaleHelper.set(context, tag)
                    },
                )
            }
        }
    }
}

@Composable
private fun DateFormatRow() {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val currentOrder = DatePrefs.order
    val currentSeparator = DatePrefs.separator
    val choices = listOf(
        DateOrder.YMD to DateSeparator.DASH,
        DateOrder.YMD to DateSeparator.SLASH,
        DateOrder.DMY to DateSeparator.DASH,
        DateOrder.DMY to DateSeparator.SLASH,
        DateOrder.MDY to DateSeparator.DASH,
        DateOrder.MDY to DateSeparator.SLASH,
    )
    Box {
        SettingRow(Icons.Default.CalendarMonth, stringResource(R.string.date_format), DatePrefs.sample()) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEach { (order, separator) ->
                DropdownMenuItem(
                    text = { Text(DatePrefs.sample(order, separator)) },
                    trailingIcon = {
                        if (order == currentOrder && separator == currentSeparator) Icon(Icons.Default.Check, null)
                    },
                    onClick = {
                        open = false
                        DatePrefs.set(context, order, separator)
                    },
                )
            }
        }
    }
}

@Composable
private fun SettingIcon(icon: ImageVector) {
    Box(
        Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp)) }
}

@Composable
private fun SettingRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingIcon(icon)
        Column(Modifier.padding(start = 14.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun appVersion(context: Context): String = try {
    context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
} catch (_: Exception) {
    "?"
}

