package app.lectrice.core.work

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
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import app.lectrice.core.data.EngineHost
import app.lectrice.core.data.ExportVoice
import app.lectrice.core.data.Log
import app.lectrice.core.model.AudioExport
import app.lectrice.core.model.ExportStatus
import app.lectrice.core.model.ModelInstallState
import app.lectrice.core.model.Progress
import app.lectrice.core.model.SystemPauseCause
import app.lectrice.core.model.suspendRunCatching
import app.lectrice.core.model.whyWaiting
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the application gives the service. */
interface WorkHost {
    val workCenter: WorkCenter
    val engineHost: EngineHost

    /** Opens the app (notification taps). */
    fun launchIntent(): Intent
}

/**
 * Keeps the process in the foreground while a model downloads, a PDF is added or an export runs (spike S7: Samsung throttles
 * background work 4–8×). Type `dataSync` for downloads and imports, `mediaProcessing` (API 35+) for exports. The core does the work on its own
 * threads; this loop watches it, picks the engine an export needs when nobody listens, pauses exports for heat and
 * battery, updates the notification, and stops when there's nothing left.
 */
class BackgroundWorkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var loop: Job? = null
    private var lastStartId = 0
    private var holdingEngine = false
    private var lastListeningMs = 0L
    private var loadTries = Tries()
    /** What this run worked on: only those are announced, once each (an export finished yesterday is not news). */
    private val exportsThisRun = mutableSetOf<String>()
    private val toldThisRun = mutableSetOf<String>()
    private var downloadedThisRun = false
    private val host: WorkHost get() = application as WorkHost

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (!goForeground(notification(working = true))) {
            endForTimeLimit()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_PAUSE_DOWNLOAD -> host.workCenter.pauseDownload()
            ACTION_PAUSE_EXPORT -> intent.getStringExtra(EXTRA_EXPORT_ID)?.let { id -> scope.launch { suspendRunCatching { host.workCenter.exports.pause(id) } } }
            ACTION_CANCEL_EXPORT -> intent.getStringExtra(EXTRA_EXPORT_ID)?.let { id -> scope.launch { suspendRunCatching { host.workCenter.exports.cancel(id) } } }
        }
        if (loop?.isActive != true) loop = scope.launch { run() }
        return START_NOT_STICKY
    }

    private suspend fun run() {
        val center = host.workCenter
        exportsThisRun.clear()
        toldThisRun.clear()
        downloadedThisRun = false
        var ranBefore = emptyList<String>()
        var engineBefore = host.engineHost.assembled.value
        while (true) {
            // Others look at the exports, too, also while an engine is loaded: this look alone counts until the next one.
            val (exports, engineNow) = host.engineHost.betweenLoads {
                suspendRunCatching { center.exports.refresh() }
                center.exports.exports.value to host.engineHost.assembled.value
            }
            val isRebuilt = engineNow != engineBefore
            engineBefore = engineNow
            if (isRebuilt && resumeAfterEngineRebuild(ranBefore, exports)) continue
            val running = inTurn(exports)
            ranBefore = running.map { it.id }
            // What was told of it is over.
            ranBefore.filter(exportsThisRun::add).forEach { notifications.cancel(it, RESULT_NOTIFICATION_ID) }
            tellEnded(exports.filter { it.status == ExportStatus.Done || it.status == ExportStatus.Failed })
            if (center.isDownloading) downloadedThisRun = true
            if (center.prepare.hasWork()) {
                holdEngine()
                loadToPrepare(running)
            }
            center.prepare.tick(System.currentTimeMillis(), voiceToPrepare(running))
            if (running.isNotEmpty()) {
                holdEngine()
                val cause = center.systemPauseCause()
                if (cause != null) {
                    Log.i(SCOPE, "exports paused for the system ($cause)")
                    center.exports.pauseAllForSystem(cause)
                } else {
                    pickEngine(running.first())
                }
            } else if (!center.prepare.hasWork()) {
                releaseEngine()
            }
            if (running.isEmpty() && !center.hasWork()) break
            notify(notification(working = true))
            delay(POLL_MS)
        }
        releaseEngine()
        notifyResult()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        // With the number: a start that is on its way keeps the service. Android closes an app whose service ends before it.
        stopSelf(lastStartId)
    }

    /**
     * The core pauses a running export when its engine is rebuilt (another model, more threads, a paired computer); it goes on at once. True when
     * there were any: look again.
     */
    private suspend fun resumeAfterEngineRebuild(ranBefore: List<String>, exports: List<AudioExport>): Boolean {
        val center = host.workCenter.exports
        val ids = pausedByEngineRebuild(ranBefore, exports, center.systemPauseCause.value.keys)
        if (ids.isEmpty()) return false
        Log.i(SCOPE, "exports continued after an engine rebuild count=${ids.size}")
        ids.forEach { id -> suspendRunCatching { center.goOn(id) } }
        return true
    }

    /**
     * A chapter is prepared with the listener's own model: he would hear nothing of what another one makes. While nobody listens the exports go first,
     * all of them, so that the models don't take turns.
     */
    private suspend fun loadToPrepare(exports: List<AudioExport>) {
        if (voiceToPrepare(exports) == PrepareVoice.Own || exports.any { it.status == ExportStatus.Running }) return
        if (exports.isEmpty() || !listenerGone()) host.engineHost.ensureLoadedForExport()
    }

    private fun voiceToPrepare(exports: List<AudioExport>): PrepareVoice {
        val loaded = host.engineHost.loadedModel()
        return when {
            loaded != null && loaded == host.engineHost.activeModel() -> PrepareVoice.Own
            exports.isNotEmpty() -> PrepareVoice.AfterExports
            else -> PrepareVoice.Missing
        }
    }

    /**
     * File 10 §3.6: an export made with another model runs only while nobody listens. While nobody listens the engine
     * also runs on the export's thread count (a no-op when it already does). An export whose model is gone or doesn't load is
     * paused, and the next one has its turn; for memory it waits some [Tries] long.
     */
    private suspend fun pickEngine(export: AudioExport) {
        if (!listenerGone()) return
        if (host.engineHost.loadedModel()?.info?.engineId != export.engineId) Log.i(SCOPE, "loading the export's model engine=${export.engineId}")
        val voice = host.engineHost.loadForExport(export.engineId)
        if (voice == ExportVoice.Loaded || export.status == ExportStatus.Running) {
            loadTries = Tries()
        } else if (voice == ExportVoice.Gone || loadTries.isOver()) {
            loadTries = Tries()
            Log.w(SCOPE, "export paused, its model can't be loaded id=${export.id} voice=$voice")
            host.workCenter.exports.pauseForSystem(export.id, SystemPauseCause.NoVoice)
        }
    }

    /**
     * Nobody has listened for [LISTENER_GONE_MS]: a short pause doesn't count, so the player (which loads the engine on
     * the playback thread count while it buffers) and this loop never take turns reloading it.
     */
    private fun listenerGone(): Boolean {
        val now = System.currentTimeMillis()
        if (host.workCenter.listeningActive()) lastListeningMs = now
        return now - lastListeningMs >= LISTENER_GONE_MS
    }

    private fun holdEngine() {
        if (holdingEngine) return
        holdingEngine = true
        host.engineHost.acquire()
    }

    private fun releaseEngine() {
        if (!holdingEngine) return
        holdingEngine = false
        host.engineHost.release()
    }

    /** Android 15+: the foreground time limit for these types ran out (6 h a day). Exports pause until the app opens. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.i(SCOPE, "foreground time limit reached")
        endForTimeLimit()
    }

    private fun endForTimeLimit() = scope.launch {
        host.workCenter.exports.pauseAllForSystem(SystemPauseCause.TimeLimit)
        host.workCenter.pauseDownload()
        // Not left behind: it would show a progress that has ended.
        ServiceCompat.stopForeground(this@BackgroundWorkService, ServiceCompat.STOP_FOREGROUND_REMOVE)
        notifyResult()
        stopSelf()
    }

    override fun onDestroy() {
        releaseEngine()
        scope.cancel()
        super.onDestroy()
    }

    /** False: the time limit was reached before, and nobody has opened the app since. */
    private fun goForeground(notification: Notification): Boolean {
        val type = when {
            host.workCenter.isDownloading || host.workCenter.isImporting -> ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            else -> ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        }
        // Not ServiceCompat: its API 34 path masks out mediaProcessing (an API 35 type), which Android then refuses as "none".
        return try {
            startForeground(NOTIFICATION_ID, notification, type)
            true
        } catch (error: IllegalStateException) {
            Log.w(SCOPE, "not allowed in the foreground", error)
            false
        }
    }

    private val notifications get() = getSystemService(NotificationManager::class.java)

    private fun notify(notification: Notification) = notifications.notify(NOTIFICATION_ID, notification)

    /** File 10 §3.10 and file 01 (N3, N4). Shown on the device only; never logged. */
    private fun notification(working: Boolean): Notification {
        val center = host.workCenter
        val builder = NotificationCompat.Builder(this, CHANNEL_WORK)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(working)
            .setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, host.launchIntent(), PendingIntent.FLAG_IMMUTABLE))
        val download = center.download.value
        val export = inTurn(center.exports.exports.value).firstOrNull()
        when {
            download != null && center.isDownloading -> {
                val percent = Progress.percentDone(download.doneBytes, download.totalBytes)
                builder.setContentTitle(getString(R.string.work_downloading, percent))
                    .setContentText(download.spec.info.title)
                    .setProgress(PERCENT, percent, download.state is ModelInstallState.Installing)
                    .addAction(0, getString(R.string.work_pause), action(ACTION_PAUSE_DOWNLOAD, null))
            }
            export != null && export.whyWaiting(center.exports.exports.value) != null -> builder.setContentTitle(getString(R.string.work_export_waiting, export.title))
                .setContentText(getString(R.string.work_export_waiting_listening))
                .addAction(0, getString(R.string.work_cancel), action(ACTION_CANCEL_EXPORT, export.id))
            export != null -> builder.setContentTitle(getString(R.string.work_exporting, export.title, export.percent))
                .setContentText("${export.voiceId.substringAfter('_').replaceFirstChar(Char::uppercase)} · ${export.speed.label} · M4B")
                .setProgress(PERCENT, export.percent, false)
                .addAction(0, getString(R.string.work_pause), action(ACTION_PAUSE_EXPORT, export.id))
                .addAction(0, getString(R.string.work_cancel), action(ACTION_CANCEL_EXPORT, export.id))
            // Without the file's name: a notification can be read by others.
            center.isImporting -> builder.setContentTitle(getString(R.string.work_importing)).setProgress(0, 0, true)
            else -> builder.setContentTitle(getString(R.string.work_preparing))
        }
        return builder.build()
    }

    /** When the work ends: "The voice is ready", and what became of the exports that were not told of yet, also those that are paused. */
    private fun notifyResult() {
        val center = host.workCenter
        val installed = center.download.value?.takeIf { downloadedThisRun && it.state == ModelInstallState.Installed }?.spec
        if (installed != null) notifyResult(null, getString(R.string.work_voice_ready), installed.info.title, isSilent = false)
        tellEnded(center.exports.exports.value, isHeard = installed == null)
    }

    /** "Audiobook ready" or why it stands still, once for each export of this run. Those that come together make one sound. */
    private fun tellEnded(exports: List<AudioExport>, isHeard: Boolean = true) {
        var isFirst = isHeard
        for (export in exports) {
            if (export.id !in exportsThisRun || export.id in toldThisRun) continue
            val (title, text) = exportResult(resources, export, host.workCenter.exports.systemPauseCause.value[export.id]) ?: continue
            toldThisRun += export.id
            notifyResult(export.id, title, text, isSilent = !isFirst)
            isFirst = false
        }
    }

    /** On the results channel. Each export has its own. */
    private fun notifyResult(exportId: String?, title: String, text: String?, isSilent: Boolean) {
        val notification = NotificationCompat.Builder(this, CHANNEL_RESULTS)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setSilent(isSilent)
            .setContentIntent(PendingIntent.getActivity(this, 0, host.launchIntent(), PendingIntent.FLAG_IMMUTABLE))
            .build()
        notifications.notify(exportId, RESULT_NOTIFICATION_ID, notification)
    }

    private fun action(action: String, exportId: String?): PendingIntent {
        val intent = Intent(this, BackgroundWorkService::class.java).setAction(action).putExtra(EXTRA_EXPORT_ID, exportId)
        return PendingIntent.getService(this, action.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    companion object {
        private const val SCOPE = "WorkService"
        private const val POLL_MS = 1_000L
        private const val LISTENER_GONE_MS = 60_000L
        private const val PERCENT = 100
        private const val NOTIFICATION_ID = 41
        private const val RESULT_NOTIFICATION_ID = 42
        const val CHANNEL_WORK = "work"
        const val CHANNEL_RESULTS = "work-results"
        private const val ACTION_PAUSE_DOWNLOAD = "app.lectrice.work.PAUSE_DOWNLOAD"
        private const val ACTION_PAUSE_EXPORT = "app.lectrice.work.PAUSE_EXPORT"
        private const val ACTION_CANCEL_EXPORT = "app.lectrice.work.CANCEL_EXPORT"
        private const val EXTRA_EXPORT_ID = "exportId"

        fun createChannels(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL_WORK, context.getString(R.string.channel_work), NotificationManager.IMPORTANCE_LOW))
            manager.createNotificationChannel(NotificationChannel(CHANNEL_RESULTS, context.getString(R.string.channel_results), NotificationManager.IMPORTANCE_DEFAULT))
        }
    }
}
