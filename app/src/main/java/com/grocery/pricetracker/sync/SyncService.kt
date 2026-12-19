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
    /** "orders" while importing receipts, "photos" while filling product pictures. */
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

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            job?.cancel()
            return START_NOT_STICKY
        }
        val store = runCatching { Store.valueOf(intent?.getStringExtra(EXTRA_STORE) ?: "") }.getOrNull()
        if (store == null || job?.isActive == true) return START_NOT_STICKY
        taskName = intent?.getStringExtra(EXTRA_TASK) ?: TASK_ORDERS
        ensureChannel()
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification(store, str(R.string.sync_preparing), ongoing = true),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        val opening = if (taskName == TASK_PHOTOS) str(R.string.photo_opening) else str(R.string.sync_opening, store.label)
        update(SyncStatus(store, true, opening))
        job = scope.launch { run(store) }
        return START_NOT_STICKY
    }

    private suspend fun run(store: Store) {
        val repo = (application as GroceryApp).repository
        var imported = 0
        var final: SyncStatus
        try {
            val session = openSite(if (taskName == TASK_PHOTOS) Store.COLES else store)
            if (taskName == TASK_PHOTOS) {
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
            } else {
            val known = repo.externalIds()
            val needStore = if (store == Store.COLES) repo.externalIdsMissingStore(Store.COLES) else emptySet()
            val onReceipt: suspend (SyncedReceipt) -> Unit = { r ->
                val lines = r.items.map {
                    SavedLine(it.name, null, it.quantity, it.unitType, it.unitPriceCents, it.lineTotalCents)
                }
                if (repo.importSynced(store, r.externalId, r.date ?: LocalDate.now(), lines, r.storeName)) imported++
                if (store == Store.COLES) ColesPhotoSync(session).attachFromOrder(this, repo, r)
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
            final = SyncStatus(store, false, if (imported > 0) str(R.string.sync_done_imported, imported) else str(R.string.sync_done_none), imported)
            }
        } catch (e: CancellationException) {
            final = SyncStatus(store, false, if (taskName == TASK_PHOTOS) str(R.string.photo_stopped, imported) else str(R.string.sync_stopped, imported), imported)
        } catch (e: BlockedException) {
            final = SyncStatus(
                store,
                false,
                if (taskName == TASK_PHOTOS) str(R.string.photo_blocked, imported) else str(R.string.sync_blocked, store.label, imported),
                imported,
                failed = true,
            )
        } catch (e: ChallengeException) {
            final = SyncStatus(store, false, str(R.string.sync_challenge, store.label), imported, failed = true)
        } catch (e: NotLoggedInException) {
            final = SyncStatus(store, false, str(R.string.sync_not_logged_in, store.label), imported, failed = true)
        } catch (e: Exception) {
            final = SyncStatus(
                store,
                false,
                if (taskName == TASK_PHOTOS) str(R.string.photo_error, e.message ?: "", imported) else str(R.string.sync_error, e.message ?: "", imported),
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

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun openSite(store: Store): WebSession {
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
        view.loadUrl(startUrl(store))
        withTimeout(60_000) { loaded.await() }
        delay(3000)
        // The site may first show a bot check instead of the real page; wait for it to pass.
        repeat(10) {
            val state = runCatching { session.eval(PAGE_STATE, 10_000) }.getOrDefault("error")
            if (state == "ok") return session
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
        private const val ACTION_CANCEL = "cancel"
        const val TASK_ORDERS = "orders"
        const val TASK_PHOTOS = "photos"

        /** "ok" when the real store page is loaded, otherwise a short description of what is shown. */
        private val PAGE_STATE = """
            const text = (document.title || '') + ' ' + (document.body ? document.body.innerText.slice(0, 3000) : '');
            if (/Pardon Our Interruption|verify you are human|are you a robot/i.test(text)) return 'bot-check';
            const host = location.hostname;
            if (/coles\.com\.au""" + "$" + """/.test(host)) return (window.__NEXT_DATA__ || document.getElementById('__NEXT_DATA__')) ? 'ok' : 'loading';
            if (/woolworthsrewards\.com\.au""" + "$" + """/.test(host)) return document.readyState === 'complete' ? 'ok' : 'loading';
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

        fun stop(context: Context) {
            context.startService(Intent(context, SyncService::class.java).setAction(ACTION_CANCEL))
        }
    }
}
