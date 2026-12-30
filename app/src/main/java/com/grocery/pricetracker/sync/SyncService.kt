package com.grocery.pricetracker.sync

import com.grocery.pricetracker.R
import com.grocery.pricetracker.str
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.grocery.pricetracker.GroceryApp
import com.grocery.pricetracker.MainActivity
import com.grocery.pricetracker.data.SavedLine
import com.grocery.pricetracker.model.Store
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.time.LocalDate

data class SyncStatus(
    val store: Store,
    val running: Boolean,
    val message: String,
    val imported: Int = 0,
    val failed: Boolean = false,
    /** "orders" while importing receipts, "photos" while filling product pictures, "prices" for radar. */
    val task: String = SyncService.TASK_ORDERS,
)

/**
 * Syncs in the background: an off-screen WebView opens the store's site with the login the
 * user made in the app, then reads receipts and product photos slowly, importing as it goes.
 */
class SyncService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var webView: WebView? = null
    private var taskName = TASK_ORDERS
    private var forceAll = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            job?.cancel()
            return START_NOT_STICKY
        }
        val store = runCatching { Store.valueOf(intent?.getStringExtra(EXTRA_STORE) ?: "") }.getOrNull()
        if (store == null || job?.isActive == true) return START_NOT_STICKY
        taskName = intent?.getStringExtra(EXTRA_TASK) ?: TASK_ORDERS
        forceAll = intent?.getBooleanExtra(EXTRA_FORCE_ALL, false) == true
        ensureChannel()
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification(store, str(R.string.sync_preparing), ongoing = true),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        val opening = when (taskName) {
            TASK_PHOTOS -> str(R.string.photo_opening)
            TASK_PRICES -> str(R.string.radar_opening)
            else -> str(R.string.sync_opening, store.label)
        }
        update(SyncStatus(store, true, opening))
        job = scope.launch { run(store) }
        return START_NOT_STICKY
    }

    private suspend fun run(store: Store) {
        val repo = (application as GroceryApp).repository
        var imported = 0
        var final: SyncStatus
        try {
            if (taskName == TASK_PRICES) {
                final = runMultiStorePriceCapture(repo)
                imported = final.imported
            } else {
            val session = openSite(
                when (taskName) {
                    TASK_PHOTOS -> Store.COLES
                    else -> store
                },
            )
            when (taskName) {
                TASK_PHOTOS -> {
                    val attached = ColesPhotoSync(session).fill(this, repo) { count, index, total, note ->
                        imported = count
                        val message = if (note.isBlank()) {
                            str(R.string.photo_progress, index, total, count)
                        } else {
                            str(R.string.photo_progress_note, index, total, count, note)
                        }
                        update(SyncStatus(Store.COLES, true, message, count))
                    }
                    final = SyncStatus(Store.COLES, false, str(R.string.photo_done, attached), attached)
                }
                TASK_PRICES -> {
                    final = runPriceCapture(session, repo)
                    imported = final.imported
                }
                else -> {
                    val known = repo.externalIds()
                    val needStore = if (store == Store.COLES) repo.externalIdsMissingStore(Store.COLES) else emptySet()
                    val onReceipt: suspend (SyncedReceipt) -> Unit = { r ->
                        val lines = r.items.map {
                            SavedLine(it.name, null, it.quantity, it.unitType, it.unitPriceCents, it.lineTotalCents)
                        }
                        if (repo.importSynced(store, r.externalId, r.date ?: LocalDate.now(), lines, r.storeName)) imported++
                    }
                    val progress: (String) -> Unit = { msg ->
                        update(SyncStatus(store, true, str(R.string.sync_progress_imported, msg, imported), imported))
                    }
                    when (store) {
                        Store.COLES -> ColesSync(session).sync(
                            known,
                            progress = progress,
                            onReceipt = onReceipt,
                            onStore = { id, name -> repo.rememberStore(id, name) },
                            needStore = needStore,
                        )
                        Store.WOOLWORTHS -> WoolworthsSync(session).sync(known, progress = progress, onReceipt = onReceipt)
                    }
                    final = SyncStatus(
                        store,
                        false,
                        if (imported > 0) str(R.string.sync_done_imported, imported) else str(R.string.sync_done_none),
                        imported,
                    )
                }
            }
            }
        } catch (e: CancellationException) {
            final = SyncStatus(
                store,
                false,
                when (taskName) {
                    TASK_PHOTOS -> str(R.string.photo_stopped, imported)
                    TASK_PRICES -> str(R.string.radar_stopped, imported)
                    else -> str(R.string.sync_stopped, imported)
                },
                imported,
            )
        } catch (e: BlockedException) {
            // Online Coles fetch blocked: still try shelf-check fallbacks for every watch.
            if (taskName == TASK_PRICES) {
                final = runPriceCapture(null, repo, onlineBlocked = true)
                imported = final.imported
            } else {
                final = SyncStatus(
                    store,
                    false,
                    if (taskName == TASK_PHOTOS) {
                        str(R.string.photo_blocked, imported)
                    } else {
                        str(R.string.sync_blocked, store.label, imported)
                    },
                    imported,
                    failed = true,
                )
            }
        } catch (e: ChallengeException) {
            if (taskName == TASK_PRICES) {
                final = runPriceCapture(null, repo, onlineBlocked = true)
                imported = final.imported
            } else {
                final = SyncStatus(store, false, str(R.string.sync_challenge, store.label), imported, failed = true)
            }
        } catch (e: NotLoggedInException) {
            if (taskName == TASK_PRICES) {
                final = runPriceCapture(null, repo, onlineBlocked = true)
                imported = final.imported
            } else {
                final = SyncStatus(store, false, str(R.string.sync_not_logged_in, store.label), imported, failed = true)
            }
        } catch (e: Exception) {
            final = SyncStatus(
                store,
                false,
                when (taskName) {
                    TASK_PHOTOS -> str(R.string.photo_error, e.message ?: "", imported)
                    TASK_PRICES -> str(R.string.radar_error, e.message ?: "", imported)
                    else -> str(R.string.sync_error, e.message ?: "", imported)
                },
                imported,
                failed = true,
            )
        } finally {
            CookieManager.getInstance().flush()
            webView?.destroy()
            webView = null
        }
        update(final)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, notification(store, final.message, ongoing = false))
        stopSelf()
    }

    private suspend fun runMultiStorePriceCapture(
        repo: com.grocery.pricetracker.data.Repository,
    ): SyncStatus {
        val watches = repo.enabledWatches()
        val weekStart = com.grocery.pricetracker.radar.RadarScheduler.currentWeekStart()
        if (watches.isEmpty()) {
            com.grocery.pricetracker.radar.RadarScheduler.markCompleted(this, weekStart)
            return SyncStatus(Store.COLES, false, str(R.string.radar_done_none), 0, task = TASK_PRICES)
        }
        val alreadyCaptured = if (forceAll) emptySet() else repo.capturedColesWatchIdsForWeek(weekStart)
        val colesPending = watches.filter { it.store == Store.COLES && (forceAll || it.id !in alreadyCaptured) }
        val wooliesPending = watches.filter { it.store == Store.WOOLWORTHS && (forceAll || it.id !in alreadyCaptured) }

        if (colesPending.isEmpty() && wooliesPending.isEmpty()) {
            com.grocery.pricetracker.radar.RadarScheduler.markCompleted(this, weekStart)
            return SyncStatus(Store.COLES, false, str(R.string.radar_already_synced, watches.size), 0, task = TASK_PRICES)
        }

        val dealLines = ArrayList<String>()
        val isDeal: suspend (com.grocery.pricetracker.data.WatchItem) -> String? = { watch ->
            dealReason(repo, watch)?.also { dealLines += "\${repo.getProduct(watch.productId)?.name}: $it" }
        }
        val progressCb: (Int, Int, String) -> Unit = { index, total, note ->
            val message = if (note.isBlank()) {
                str(R.string.radar_progress, index, total)
            } else {
                str(R.string.radar_progress_note, index, total, note)
            }
            update(SyncStatus(Store.COLES, true, message, index, task = TASK_PRICES))
        }

        var captured = 0
        var shelfFallback = 0
        val alreadySynced = watches.size - colesPending.size - wooliesPending.size
        var pendingCount = 0
        var skipped = 0
        var blocked = false
        var errorMessage: String? = null

        if (colesPending.isNotEmpty()) {
            val colesRes = try {
                val session = openSite(Store.COLES, urlOverride = PUBLIC_COLES_URL)
                ColesPriceSync(session).capture(
                    repo = repo,
                    watches = watches,
                    alreadyCapturedIds = alreadyCaptured,
                    forceRefreshAll = forceAll,
                    progress = { i, _, note -> progressCb(i, watches.size, note) },
                    isDeal = isDeal,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                var shelf = 0
                for (w in colesPending) {
                    if (repo.snapshotFromShelf(w)) {
                        shelf++
                        isDeal(w)
                    }
                }
                val isBlock = e is BlockedException || e is ChallengeException
                ColesPriceSync.Result(
                    captured = 0,
                    shelfFallback = shelf,
                    alreadySynced = 0,
                    pendingCount = colesPending.size,
                    skipped = (colesPending.size - shelf).coerceAtLeast(0),
                    blocked = isBlock,
                    errorMessage = if (isBlock) "blocked" else (e.message ?: "network error"),
                    deals = emptyList(),
                )
            }
            captured += colesRes.captured
            shelfFallback += colesRes.shelfFallback
            pendingCount += colesRes.pendingCount
            skipped += colesRes.skipped
            if (colesRes.blocked) blocked = true
            if (colesRes.errorMessage != null) errorMessage = colesRes.errorMessage
        }

        if (wooliesPending.isNotEmpty()) {
            val wooliesRes = try {
                update(SyncStatus(Store.WOOLWORTHS, true, str(R.string.radar_opening_woolworths), task = TASK_PRICES))
                val session = openSite(Store.WOOLWORTHS, urlOverride = PUBLIC_WOOLWORTHS_URL)
                WoolworthsPriceSync(session).capture(
                    repo = repo,
                    watches = watches,
                    alreadyCapturedIds = alreadyCaptured,
                    forceRefreshAll = forceAll,
                    progressOffset = watches.count { it.store == Store.COLES },
                    totalWatches = watches.size,
                    progress = progressCb,
                    isDeal = isDeal,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                var shelf = 0
                for (w in wooliesPending) {
                    if (repo.snapshotFromShelf(w)) {
                        shelf++
                        isDeal(w)
                    }
                }
                val isBlock = e is BlockedException || e is ChallengeException
                ColesPriceSync.Result(
                    captured = 0,
                    shelfFallback = shelf,
                    alreadySynced = 0,
                    pendingCount = wooliesPending.size,
                    skipped = (wooliesPending.size - shelf).coerceAtLeast(0),
                    blocked = isBlock,
                    errorMessage = if (isBlock) "blocked" else (e.message ?: "network error"),
                    deals = emptyList(),
                )
            }
            captured += wooliesRes.captured
            shelfFallback += wooliesRes.shelfFallback
            pendingCount += wooliesRes.pendingCount
            skipped += wooliesRes.skipped
            if (wooliesRes.blocked) blocked = true
            if (wooliesRes.errorMessage != null) errorMessage = wooliesRes.errorMessage
        }

        val totalCaptured = captured + shelfFallback
        if (dealLines.isNotEmpty()) {
            com.grocery.pricetracker.radar.RadarNotify.postDeals(this, dealLines)
        }

        val incomplete = pendingCount > 0 || blocked || errorMessage != null
        if (!incomplete) {
            com.grocery.pricetracker.radar.RadarScheduler.markCompleted(this, weekStart)
        } else {
            if (captured > 0) {
                com.grocery.pricetracker.radar.RadarScheduler.markPartialSuccess(this, weekStart)
            }
            val decision = com.grocery.pricetracker.domain.RadarRetryPolicy.nextRetry(
                currentWeekStart = weekStart,
                state = com.grocery.pricetracker.radar.RadarScheduler.retryState(this),
                pendingCount = pendingCount.coerceAtLeast(1),
            )
            if (decision.shouldSchedule) {
                com.grocery.pricetracker.radar.RadarScheduler.scheduleRetry(
                    context = this,
                    delayMillis = decision.delayMillis,
                    nextRetryCount = decision.nextRetryCount,
                    weekStart = weekStart,
                    error = errorMessage ?: "blocked",
                )
            } else {
                com.grocery.pricetracker.radar.RadarScheduler.recordAttempt(
                    context = this,
                    weekStart = weekStart,
                    error = errorMessage ?: "blocked",
                )
            }
        }

        val message = when {
            blocked && pendingCount > 0 ->
                str(R.string.radar_partial_retry, captured + alreadySynced, pendingCount)
            errorMessage != null && pendingCount > 0 ->
                str(R.string.radar_partial_retry, captured + alreadySynced, pendingCount)
            totalCaptured > 0 -> str(R.string.radar_done, captured, shelfFallback)
            alreadySynced > 0 -> str(R.string.radar_already_synced, alreadySynced)
            else -> str(R.string.radar_done_none)
        }
        return SyncStatus(
            Store.COLES,
            false,
            message,
            totalCaptured,
            failed = incomplete && totalCaptured == 0 && alreadySynced == 0,
            task = TASK_PRICES,
        )
    }

    private suspend fun runPriceCapture(
        session: WebSession?,
        repo: com.grocery.pricetracker.data.Repository,
        onlineBlocked: Boolean = false,
    ): SyncStatus {
        val watches = repo.enabledWatches()
        val weekStart = com.grocery.pricetracker.radar.RadarScheduler.currentWeekStart()
        if (watches.isEmpty()) {
            com.grocery.pricetracker.radar.RadarScheduler.markCompleted(this, weekStart)
            return SyncStatus(Store.COLES, false, str(R.string.radar_done_none), 0)
        }
        val alreadyCaptured = if (forceAll) emptySet() else repo.capturedColesWatchIdsForWeek(weekStart)
        val dealLines = ArrayList<String>()
        val result = if (session != null && !onlineBlocked) {
            ColesPriceSync(session).capture(
                repo = repo,
                watches = watches,
                alreadyCapturedIds = alreadyCaptured,
                forceRefreshAll = forceAll,
                progress = { index, total, note ->
                    val message = if (note.isBlank()) {
                        str(R.string.radar_progress, index, total)
                    } else {
                        str(R.string.radar_progress_note, index, total, note)
                    }
                    update(SyncStatus(Store.COLES, true, message, index))
                },
                isDeal = { watch -> dealReason(repo, watch)?.also { dealLines += "${repo.getProduct(watch.productId)?.name}: $it" } },
            )
        } else {
            val pendingColes = watches.count { it.store == Store.COLES && it.id !in alreadyCaptured }
            var shelf = 0
            for (watch in watches) {
                if (watch.id !in alreadyCaptured && repo.snapshotFromShelf(watch)) {
                    shelf++
                    dealReason(repo, watch)?.let { reason ->
                        val name = repo.getProduct(watch.productId)?.name ?: return@let
                        dealLines += "$name: $reason"
                    }
                }
            }
            ColesPriceSync.Result(
                captured = 0,
                shelfFallback = shelf,
                alreadySynced = alreadyCaptured.size,
                pendingCount = pendingColes,
                skipped = (watches.size - shelf - alreadyCaptured.size).coerceAtLeast(0),
                blocked = true,
                errorMessage = "blocked",
                deals = emptyList(),
            )
        }

        val totalCaptured = result.captured + result.shelfFallback
        if (dealLines.isNotEmpty()) {
            com.grocery.pricetracker.radar.RadarNotify.postDeals(this, dealLines)
        }

        val incomplete = result.pendingCount > 0 || result.blocked || result.errorMessage != null
        if (!incomplete) {
            com.grocery.pricetracker.radar.RadarScheduler.markCompleted(this, weekStart)
        } else {
            if (result.captured > 0) {
                com.grocery.pricetracker.radar.RadarScheduler.markPartialSuccess(this, weekStart)
            }
            val decision = com.grocery.pricetracker.domain.RadarRetryPolicy.nextRetry(
                currentWeekStart = weekStart,
                state = com.grocery.pricetracker.radar.RadarScheduler.retryState(this),
                pendingCount = result.pendingCount.coerceAtLeast(1),
            )
            if (decision.shouldSchedule) {
                com.grocery.pricetracker.radar.RadarScheduler.scheduleRetry(
                    context = this,
                    delayMillis = decision.delayMillis,
                    nextRetryCount = decision.nextRetryCount,
                    weekStart = weekStart,
                    error = result.errorMessage ?: "blocked",
                )
            } else {
                com.grocery.pricetracker.radar.RadarScheduler.recordAttempt(
                    context = this,
                    weekStart = weekStart,
                    error = result.errorMessage ?: "blocked",
                )
            }
        }

        val message = when {
            result.blocked && result.pendingCount > 0 ->
                str(R.string.radar_partial_retry, result.captured + result.alreadySynced, result.pendingCount)
            result.errorMessage != null && result.pendingCount > 0 ->
                str(R.string.radar_partial_retry, result.captured + result.alreadySynced, result.pendingCount)
            totalCaptured > 0 -> str(R.string.radar_done, result.captured, result.shelfFallback)
            result.alreadySynced > 0 -> str(R.string.radar_already_synced, result.alreadySynced)
            else -> str(R.string.radar_done_none)
        }
        return SyncStatus(
            Store.COLES,
            false,
            message,
            totalCaptured,
            failed = incomplete && totalCaptured == 0 && result.alreadySynced == 0,
        )
    }

    private suspend fun dealReason(
        repo: com.grocery.pricetracker.data.Repository,
        watch: com.grocery.pricetracker.data.WatchItem,
    ): String? {
        val product = repo.getProduct(watch.productId)
        val isKg = product?.unitType == com.grocery.pricetracker.model.UnitType.KG
        val snaps = repo.snapshotsForWatch(watch.id)
        val observations = snaps.map {
            val basis = if (isKg) com.grocery.pricetracker.domain.UnitBasis.PER_KG else com.grocery.pricetracker.domain.UnitBasis.EACH
            val trackedCents = if (isKg && it.unitBasis == com.grocery.pricetracker.domain.UnitBasis.PER_KG.name) {
                it.unitPriceCents
            } else {
                it.priceCents
            }
            com.grocery.pricetracker.domain.PriceObservation(
                weekStart = it.weekStart,
                priceCents = it.priceCents,
                wasPriceCents = it.wasPriceCents,
                unitPriceCents = trackedCents,
                unitBasis = basis,
                promoLabel = it.promoLabel,
            )
        }
        val verdict = com.grocery.pricetracker.domain.HalfPriceCycle.analyse(
            observations,
            targetUnitCents = watch.targetUnitPriceCents,
        )
        return when (verdict.state) {
            com.grocery.pricetracker.domain.DealState.RECORD_LOW -> str(R.string.radar_deal_record_low)
            com.grocery.pricetracker.domain.DealState.HALF_PRICE -> str(R.string.radar_deal_half_price)
            com.grocery.pricetracker.domain.DealState.BELOW_TARGET -> str(R.string.radar_deal_below_target)
            else -> null
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun openSite(store: Store, urlOverride: String? = null): WebSession {
        webView?.destroy()
        webView = null
        val view = WebView(this)
        webView = view
        val width = resources.displayMetrics.widthPixels.coerceAtLeast(1080)
        val height = resources.displayMetrics.heightPixels.coerceAtLeast(2000)
        view.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(width, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(height, android.view.View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        val session = WebSession(this, view, store.name.lowercase())
        session.install()
        val loaded = CompletableDeferred<Unit>()
        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView?, url: String?) {
                session.injectLate()
                loaded.complete(Unit)
            }
        }
        view.loadUrl(urlOverride ?: startUrl(store))
        withTimeout(60_000) { loaded.await() }
        delay(3000)
        // The site may first show a bot check instead of the real page; wait for it to pass.
        repeat(10) {
            val state = runCatching { session.eval(PAGE_STATE, 10_000) }.getOrDefault("error")
            if (state == "ok") {
                WebSession.flushCookies()
                return session
            }
            update(SyncStatus(store, true, str(R.string.sync_waiting, state)))
            delay(3000)
        }
        throw ChallengeException()
    }

    private fun update(status: SyncStatus) {
        val shown = status.copy(task = taskName)
        mutableStatus.value = shown
        if (status.running) {
            getSystemService(NotificationManager::class.java)
                .notify(NOTIFICATION_ID, notification(status.store, status.message, ongoing = true))
        }
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, str(R.string.sync_channel), NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun notification(store: Store, text: String, ongoing: Boolean): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(
                when {
                    taskName == TASK_PHOTOS && ongoing -> str(R.string.photo_notif_running)
                    taskName == TASK_PHOTOS -> str(R.string.photo_notif_done)
                    taskName == TASK_PRICES && ongoing -> str(R.string.radar_notif_running)
                    taskName == TASK_PRICES && (mutableStatus.value?.failed == true) -> str(R.string.radar_notif_partial)
                    taskName == TASK_PRICES -> str(R.string.radar_notif_done)
                    ongoing -> str(R.string.sync_notif_running, store.label)
                    else -> str(R.string.sync_notif_done, store.label)
                },
            )
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            .setSilent(true)
        if (ongoing) {
            val cancel = PendingIntent.getService(
                this, 1, Intent(this, SyncService::class.java).setAction(ACTION_CANCEL),
                PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, str(R.string.stop), cancel)
        }
        return builder.build()
    }

    override fun onDestroy() {
        scope.cancel()
        webView?.destroy()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "sync"
        private const val NOTIFICATION_ID = 42
        private const val EXTRA_STORE = "store"
        private const val EXTRA_TASK = "task"
        private const val EXTRA_FORCE_ALL = "force_all"
        private const val PUBLIC_COLES_URL = "https://www.coles.com.au/"
        private const val PUBLIC_WOOLWORTHS_URL = "https://www.woolworths.com.au/"
        private const val ACTION_CANCEL = "cancel"
        const val TASK_ORDERS = "orders"
        const val TASK_PHOTOS = "photos"
        const val TASK_PRICES = "prices"

        /** "ok" when the real store page is loaded, otherwise a short description of what is shown. */
        private val PAGE_STATE = """
            const text = (document.title || '') + ' ' + (document.body ? document.body.innerText.slice(0, 3000) : '');
            if (/Pardon Our Interruption|verify you are human|are you a robot/i.test(text)) return 'bot-check';
            const host = location.hostname;
            if (/coles\.com\.au""" + "$" + """/.test(host)) return (window.__NEXT_DATA__ || document.getElementById('__NEXT_DATA__')) ? 'ok' : 'loading';
            if (/woolworthsrewards\.com\.au""" + "$" + """/.test(host)) return document.readyState === 'complete' ? 'ok' : 'loading';
            if (/(^|\.)woolworths\.com\.au""" + "$" + """/.test(host)) return document.readyState === 'complete' ? 'ok' : 'loading';
            return 'other page: ' + host;
        """

        private val mutableStatus = MutableStateFlow<SyncStatus?>(null)
        val status: StateFlow<SyncStatus?> = mutableStatus

        fun startUrl(store: Store) = when (store) {
            Store.WOOLWORTHS -> "https://www.woolworthsrewards.com.au/"
            Store.COLES -> "https://www.coles.com.au/account/orders?status=instore"
        }

        fun start(context: Context, store: Store) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, SyncService::class.java)
                    .putExtra(EXTRA_STORE, store.name)
                    .putExtra(EXTRA_TASK, TASK_ORDERS),
            )
        }

        /** Fills missing product photos from Coles, slowly, using the login already stored in the app. */
        fun startPhotos(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, SyncService::class.java)
                    .putExtra(EXTRA_STORE, Store.COLES.name)
                    .putExtra(EXTRA_TASK, TASK_PHOTOS),
            )
        }

        /** Captures weekly catalogue prices for the half-price radar (no Coles login required). */
        fun startPrices(context: Context, forceRefreshAll: Boolean = false) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, SyncService::class.java)
                    .putExtra(EXTRA_STORE, Store.COLES.name)
                    .putExtra(EXTRA_TASK, TASK_PRICES)
                    .putExtra(EXTRA_FORCE_ALL, forceRefreshAll),
            )
        }

        fun stop(context: Context) {
            context.startService(Intent(context, SyncService::class.java).setAction(ACTION_CANCEL))
        }
    }
}


