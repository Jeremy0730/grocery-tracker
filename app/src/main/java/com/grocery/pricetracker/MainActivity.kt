package com.grocery.pricetracker

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.grocery.pricetracker.ui.AppTheme
import com.grocery.pricetracker.ui.AppViewModel
import com.grocery.pricetracker.ui.ImportScreen
import com.grocery.pricetracker.ui.MainScreen
import com.grocery.pricetracker.ui.OrderScreen
import com.grocery.pricetracker.ui.ProductScreen
import com.grocery.pricetracker.ui.ScanScreen
import com.grocery.pricetracker.ui.SyncScreen
import com.grocery.pricetracker.ui.TermsAcceptance
import com.grocery.pricetracker.ui.TermsScreen
import com.grocery.pricetracker.model.Store

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()
    private var openRadarRequest by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            handleShare(intent)
            handleRadar(intent)
            com.grocery.pricetracker.update.Updater.autoCheck(this)
        }
        setContent {
            AppTheme {
                val dark = com.grocery.pricetracker.ui.ThemePrefs.palette.dark
                LaunchedEffect(dark) {
                    val style = if (dark) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    }
                    enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                }
                var termsAccepted by remember { mutableStateOf(TermsAcceptance.isAccepted(this@MainActivity)) }
                if (!termsAccepted) {
                    TermsScreen(
                        onAccept = {
                            TermsAcceptance.accept(this@MainActivity)
                            termsAccepted = true
                        },
                        onDecline = { finishAffinity() },
                    )
                    return@AppTheme
                }
                val nav = rememberNavController()
                LaunchedEffect(vm.externalImportRequests) {
                    if (vm.externalImportRequests > 0) {
                        nav.navigate("import") { launchSingleTop = true }
                    }
                }
                com.grocery.pricetracker.update.UpdateDialog()
                NavHost(navController = nav, startDestination = "main") {
                    composable("main") {
                        MainScreen(
                            vm = vm,
                            onOpenOrder = { nav.navigate("order/$it") },
                            onOpenProduct = { nav.navigate("product/$it") },
                            onImportStarted = { nav.navigate("import") { launchSingleTop = true } },
                            onConnect = { nav.navigate("sync/${it.name}") },
                            openRadar = openRadarRequest,
                            onRadarOpened = { openRadarRequest = false },
                        )
                    }
                    composable("sync/{store}") { entry ->
                        val store = Store.valueOf(entry.arguments?.getString("store") ?: Store.WOOLWORTHS.name)
                        SyncScreen(store = store, onBack = { nav.popBackStack() })
                    }
                    composable("import") {
                        ImportScreen(vm = vm, onClose = { nav.popBackStack("main", inclusive = false) })
                    }
                    composable(
                        "order/{id}",
                        arguments = listOf(navArgument("id") { type = NavType.LongType }),
                    ) { entry ->
                        OrderScreen(
                            vm = vm,
                            orderId = entry.arguments?.getLong("id") ?: 0L,
                            onBack = { nav.popBackStack() },
                            onOpenProduct = { nav.navigate("product/$it") },
                        )
                    }
                    composable(
                        "product/{id}",
                        arguments = listOf(navArgument("id") { type = NavType.LongType }),
                    ) { entry ->
                        val id = entry.arguments?.getLong("id") ?: 0L
                        ProductScreen(
                            vm = vm,
                            productId = id,
                            onBack = { nav.popBackStack() },
                            onScanBind = { nav.navigate("bind/$id") },
                        )
                    }
                    composable(
                        "bind/{id}",
                        arguments = listOf(navArgument("id") { type = NavType.LongType }),
                    ) { entry ->
                        ScanScreen(
                            vm = vm,
                            bindProductId = entry.arguments?.getLong("id"),
                            onBack = { nav.popBackStack() },
                            onOpenProduct = { nav.navigate("product/$it") },
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        com.grocery.pricetracker.update.Updater.onResume(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShare(intent)
        handleRadar(intent)
    }

    private fun handleRadar(intent: Intent?) {
        if (intent?.getBooleanExtra(com.grocery.pricetracker.radar.RadarNotify.EXTRA_OPEN_RADAR, false) == true) {
            openRadarRequest = true
        }
    }

    private fun handleShare(intent: Intent?) {
        intent ?: return
        val type = intent.type.orEmpty().lowercase()
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                if (type.startsWith("image/") && uri != null) {
                    vm.startImport(listOf(uri), external = true)
                } else if (uri != null) {
                    vm.importEReceiptUri(uri, type) { msg ->
                        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show()
                    }
                } else if (!sharedText.isNullOrBlank()) {
                    vm.importEReceiptText(sharedText) { msg ->
                        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                if (uris.isNotEmpty()) vm.startImport(uris, external = true)
            }
        }
    }
}

