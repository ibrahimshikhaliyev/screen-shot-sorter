package app.screensort.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import android.text.format.DateFormat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.screensort.L
import app.screensort.R
import app.screensort.container
import app.screensort.data.db.ProcessedEntity
import app.screensort.platform.Permissions
import app.screensort.prompt.AlbumPromptController
import app.screensort.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Foreground service that watches MediaStore for new screenshots.
 *
 * ContentObserver on Images → debounce → [app.screensort.sorting.ScreenshotSorter.sortNew].
 * The observer fires for every image change, including our own moves. The processed-ID table and
 * the "already in an app folder" check make those passes no-ops.
 *
 * Type `specialUse`: none of the standard FGS types fit "watch a ContentObserver". `dataSync` is
 * capped at 6 h/day on Android 15 and can't start from BOOT_COMPLETED. specialUse has neither
 * limit, and Play review of the subtype doesn't apply to a sideloaded app.
 */
class SortingService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val triggers = Channel<Unit>(Channel.CONFLATED)
    private var observer: ContentObserver? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel(this)
        if (!enterForeground()) return

        observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean, uris: Collection<Uri>, flags: Int) {
                // A pure deletion can't produce a new screenshot, but it can empty an album or remove its cover.
                val insertOrUpdate = ContentResolver.NOTIFY_INSERT or ContentResolver.NOTIFY_UPDATE
                if (flags and ContentResolver.NOTIFY_DELETE != 0 && flags and insertOrUpdate == 0) {
                    container.albumCache.refresh()
                    return
                }
                triggers.trySend(Unit)
            }

            override fun onChange(selfChange: Boolean) {
                triggers.trySend(Unit)
            }
        }.also {
            contentResolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, it)
        }

        _running.value = true
        L.i("Service started, watching ${MediaStore.Images.Media.EXTERNAL_CONTENT_URI}")
        scope.launch { container.appDirectory.installedApps() } // warm up: the first screenshot shouldn't wait for it
        scope.launch { container.albumCache.run() }
        container.albumCache.refresh() // same for the album list
        scope.launch { runPasses() }
        scope.launch { container.sorter.sorted.collect { updateNotification(it) } }
        scope.launch { AlbumPromptController(this@SortingService, container.sorter, container.albumCache, container.settings).run() }
        triggers.trySend(Unit) // catch up on anything taken while we weren't running
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        observer?.let { contentResolver.unregisterContentObserver(it) }
        scope.cancel()
        _running.value = false
        L.i("Service stopped")
        super.onDestroy()
    }

    private suspend fun runPasses() {
        var pendingRetries = 0
        for (trigger in triggers) {
            // Debounce: wait until MediaStore has been quiet for DEBOUNCE_MS, so a burst of changes
            // becomes one pass. Short on purpose: Samsung touches a new screenshot several times in
            // its first ~0.3 s (thumbnail, its own media DB, classifier), and with a 2 s window each
            // touch restarted the wait, showing the album list ~4 s late. Capped so a long burst
            // (e.g. a gallery sync) can't postpone sorting forever.
            var extensions = 0
            do {
                delay(DEBOUNCE_MS)
            } while (triggers.tryReceive().isSuccess && ++extensions < MAX_DEBOUNCE_EXTENSIONS)

            val result = try {
                container.sorter.sortNew(canPrompt = Permissions.canDrawOverlays(this))
            } catch (e: Exception) {
                L.e("Sorting pass failed", e)
                continue
            } finally {
                container.albumCache.refresh() // images changed (maybe our own moves): keep the album list current
            }

            // A screenshot still being written (IS_PENDING = 1) isn't returned yet. Usually its
            // "pending → done" update fires the observer again; retry anyway in case it doesn't.
            if (result.pending > 0 && pendingRetries < MAX_PENDING_RETRIES) {
                pendingRetries++
                L.d("${result.pending} screenshot(s) still being written, checking again in ${PENDING_RETRY_MS} ms")
                scope.launch {
                    delay(PENDING_RETRY_MS)
                    triggers.trySend(Unit)
                }
            } else {
                pendingRetries = 0
            }
        }
    }

    /** Returns false (and stops) if Android refuses to let us become a foreground service. */
    private fun enterForeground(): Boolean {
        val text = if (Permissions.hasAllFilesAccess()) "Watching for new screenshots" else "All files access is off. Tap to fix"
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, buildNotification(text), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, buildNotification(text))
            }
            true
        } catch (e: Exception) {
            // e.g. ForegroundServiceStartNotAllowedException when restarted from the background.
            L.e("Couldn't enter the foreground", e)
            stopSelf()
            false
        }
    }

    private fun updateNotification(last: ProcessedEntity) {
        val time = DateFormat.getTimeFormat(this).format(last.processedAtMs)
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification("Last: ${last.album ?: last.appName} at $time"))
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_screensort)
            .setContentTitle("Sorting screenshots")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "sorting"
        private const val NOTIFICATION_ID = 1
        private const val DEBOUNCE_MS = 300L
        private const val MAX_DEBOUNCE_EXTENSIONS = 6 // at most ~2 s in total
        private const val PENDING_RETRY_MS = 2_000L
        private const val MAX_PENDING_RETRIES = 10

        private val _running = MutableStateFlow(false)

        /** Whether the service is alive in this process (for the UI). */
        val running: StateFlow<Boolean> = _running

        fun start(context: Context, reason: String) {
            L.i("Starting service ($reason)")
            try {
                ContextCompat.startForegroundService(context, Intent(context, SortingService::class.java))
            } catch (e: Exception) {
                L.e("Couldn't start the service ($reason)", e)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SortingService::class.java))
        }

        private fun createChannel(context: Context) {
            val channel = NotificationChannel(CHANNEL_ID, "Screenshot sorting", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while ScreenSort watches for new screenshots"
                setShowBadge(false)
            }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }
}
