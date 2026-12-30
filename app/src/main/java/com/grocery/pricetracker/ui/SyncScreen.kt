package com.grocery.pricetracker.ui

import androidx.compose.ui.res.stringResource
import com.grocery.pricetracker.R
import android.Manifest
import android.graphics.Bitmap
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.grocery.pricetracker.model.Store
import com.grocery.pricetracker.sync.SyncService
import com.grocery.pricetracker.sync.WebSession

/** Login page for a store, and the button that starts the background sync. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncScreen(store: Store, onBack: () -> Unit) {
    val context = LocalContext.current
    var loading by remember { mutableStateOf(true) }
    var menu by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    val status by SyncService.status.collectAsStateWithLifecycle()
    val mine = status?.takeIf { it.store == store }
    val running = status?.running == true

    val notifyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        SyncService.start(context, store)
    }
    fun start() {
        if (Build.VERSION.SDK_INT >= 33) notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        else SyncService.start(context, store)
    }

    val webView = remember {
        WebView(context).also { view ->
            val session = WebSession(context, view, store.name.lowercase())
            session.install()
            WebSession.enableAutofill(view)
            view.webViewClient = object : WebViewClient() {
                override fun onPageStarted(v: WebView?, url: String?, favicon: Bitmap?) {
                    loading = true
                }

                override fun onPageFinished(v: WebView?, url: String?) {
                    loading = false
                    session.injectLate()
                    WebSession.flushCookies()
                }

                override fun doUpdateVisitedHistory(v: WebView?, url: String?, isReload: Boolean) {
                    super.doUpdateVisitedHistory(v, url, isReload)
                    WebSession.flushCookies()
                }
            }
            view.loadUrl(SyncService.startUrl(store))
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                WebSession.flushCookies()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            WebSession.flushCookies()
            webView.destroy()
        }
    }
    BackHandler { if (webView.canGoBack()) webView.goBack() else onBack() }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Column {
                            Text(stringResource(R.string.connect_store, store.label))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Lock, null, Modifier.size(12.dp), tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    stringResource(R.string.password_note),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
                    actions = {
                        IconButton(onClick = { webView.reload() }) { Icon(Icons.Default.Refresh, stringResource(R.string.refresh)) }
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.more)) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.back_to_orders)) },
                                onClick = { menu = false; webView.loadUrl(SyncService.startUrl(store)) },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.sign_out_clear)) },
                                onClick = { menu = false; confirmClear = true },
                            )
                        }
                    },
                )
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth()) else Spacer(Modifier.height(4.dp))
            }
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp, shadowElevation = 8.dp) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp)) {
                    if (mine != null) {
                        Text(
                            mine.message,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = if (mine.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        )
                    } else {
                        Text(
                            if (store == Store.WOOLWORTHS) {
                                stringResource(R.string.sync_hint_ww)
                            } else {
                                stringResource(R.string.sync_hint_coles)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (running) {
                        OutlinedButton(
                            onClick = { SyncService.stop(context) },
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(50.dp),
                        ) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(if (status?.store == store) stringResource(R.string.stop_sync) else stringResource(R.string.syncing_other, status?.store?.label ?: ""))
                        }
                    } else {
                        Button(
                            onClick = ::start,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(50.dp),
                        ) { Text(stringResource(R.string.sync_background)) }
                    }
                }
            }
        },
    ) { pad ->
        AndroidView(factory = { webView }, modifier = Modifier.padding(pad).fillMaxSize())
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.sign_out_title)) },
            text = { Text(stringResource(R.string.sign_out_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    WebSession.clearLogin()
                    webView.loadUrl(SyncService.startUrl(store))
                }) { Text(stringResource(R.string.sign_out)) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

