package app.lectrice.core.work

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import app.lectrice.core.data.BackgroundExports
import app.lectrice.core.data.DownloadProgress
import app.lectrice.core.data.EngineHost
import app.lectrice.core.data.Log
import app.lectrice.core.data.ModelInstaller
import app.lectrice.core.data.ModelSpec
import app.lectrice.core.model.DownloadNetwork
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.ExportStatus
import app.lectrice.core.model.ImportOutcome
import app.lectrice.core.model.ImportQueue
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.ModelInstallState
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.SettingsStore
import app.lectrice.core.model.SystemPauseCause
import app.lectrice.core.model.VoiceState
import app.lectrice.core.model.suspendRunCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The app-wide owner of long work (model download, exports, imports): what the screens start, pause and watch, and what keeps
 * [BackgroundWorkService] in the foreground while it runs (Samsung throttles background work 4–8×, spike S7).
 */
class WorkCenter(
    private val context: Context,
    val installer: ModelInstaller,
    val exports: BackgroundExports,
    val prepare: PrepareCenter,
    private val imports: ImportQueue,
    private val engine: EngineHost,
    private val playback: PlaybackController,
    private val settings: SettingsStore,
    /** Heat or battery reasons to pause exports now, heat first (file 10 §3.7), else null. */
    val systemPauseCause: () -> SystemPauseCause?,
    private val scope: CoroutineScope,
) {
    private var downloadJob: Job? = null
    @Volatile private var isAppInFront = false
    private val pausedExports = PausedExports(exports, mayRun = { pauseCauseOf(it) == null }, isServiceThere = ::startService, hasModel = { engine.installedModel(it.engineId) != null }, exports::goOn)
    private val importFailure = ImportFailureNotice(context)
    internal val exportNotices = ExportNotices(context)

    init {
        prepare.onWork = {
            val runnable = prepare.hasWork()
            Log.i(SCOPE, "prepare requested runnable=$runnable")
            if (runnable) startService()
        }
        scope.launch { engine.followDownload(installer.progress) }
        scope.launch { engine.state.collect { prepare.showWhatIsMissing() } }
        scope.launch {
            engine.voiceChanges.drop(1).collect {
                prepare.tryAgain()
                goOnAfter(Chance.Voice)
            }
        }
        // Loaded for whatever reason. Preparing loads it, too, so this is no reason to try that again.
        scope.launch { engine.assembled.drop(1).filterNotNull().collect { goOnAfter(Chance.Voice) } }
        // The app is in front when a file is picked, so the service may start. It outlives a swipe; the app alone doesn't.
        scope.launch { imports.jobs.map { it.isNotEmpty() }.distinctUntilChanged().filter { it }.collect { startService() } }
        scope.launch { imports.results.filterIsInstance<ImportOutcome.Failed>().collect(::onImportFailed) }
    }

    val download: StateFlow<DownloadProgress?> get() = installer.progress

    /**
     * Starts or resumes a model download (file 01 §3.4); another model's is paused for it, unless that is being installed already.
     * [network] null: nobody was asked about mobile data now.
     */
    fun startDownload(spec: ModelSpec, network: DownloadNetwork?) {
        val wifiOnly = (network ?: installer.networkChoice(spec)) != DownloadNetwork.Any
        val running = installer.progress.value?.takeIf { isDownloading }
        if (running != null && (running.spec == spec || running.state == ModelInstallState.Installing)) return
        downloadJob?.cancel()
        installer.publish(DownloadProgress(spec, installer.downloadedBytes(spec), spec.info.downloadBytes, null, ModelInstallState.Downloading(installer.downloadedBytes(spec), spec.info.downloadBytes, false, false, false), wifiOnly))
        downloadJob = scope.launch {
            try {
                installer.install(spec, network)
                installer.publish(DownloadProgress(spec, spec.info.downloadBytes, spec.info.downloadBytes, null, ModelInstallState.Installed, wifiOnly))
                if (engine.activeModel() == spec || settings.settings.value.activeModelId == null) settings.update { it.copy(activeModelId = spec.info.id) }
                engine.modelInstalled(spec)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // Anything unforeseen is shown too: uncaught here, it would close the app.
                val name = (error as? LectriceError)?.name ?: ErrorName.Internal
                installer.publish(DownloadProgress(spec, installer.downloadedBytes(spec), spec.info.downloadBytes, null, ModelInstallState.Failed(name), wifiOnly))
                Log.w(SCOPE, "download failed", error)
            }
        }
        startService()
    }

    /** Pause keeps the part file; [cancelDownload] deletes it. */
    fun pauseDownload() {
        downloadJob?.cancel()
        val current = installer.progress.value ?: return
        installer.publish(current.copy(bytesPerSecond = null, state = ModelInstallState.Downloading(current.doneBytes, current.totalBytes, paused = true, waitingForNetwork = false, waitingForWifi = false)))
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        installer.progress.value?.spec?.let(installer::discard)
        installer.publish(null)
    }

    val isDownloading: Boolean get() = downloadJob?.isActive == true

    val isImporting: Boolean get() = imports.jobs.value.isNotEmpty()

    /** Exports that still have work the service should run now. */
    fun hasRunnableExport(): Boolean = exports.exports.value.any { it.status == ExportStatus.Queued || it.status == ExportStatus.Running }

    fun hasWork(): Boolean = isDownloading || isImporting || hasRunnableExport() || pausedExports.isUnderWay || prepare.hasWork()

    /** While the app is on screen the library says it, with the reason. A swipe ends the library, but not the import. */
    private fun onImportFailed(failure: ImportOutcome.Failed) {
        Log.w(SCOPE, "import failed ${failure.error.name} inFront=$isAppInFront")
        if (!isAppInFront) importFailure.show()
    }

    /** The library shows what went wrong: the notification has nothing left to say. */
    fun onImportFailureShown() = importFailure.withdraw()

    /** The work goes on. The reading's own service may not hear of it: minutes after a pause it doesn't count as started any more. */
    fun onSwipedAway() = playback.swipedAway()

    fun onAppInFront(isInFront: Boolean) {
        isAppInFront = isInFront
    }

    /** After a start, a resume, or when the app comes to the foreground (the 6-hour budget resets then). */
    fun onExportsChanged() {
        scope.launch {
            suspendRunCatching { exports.refresh() }
            if (hasRunnableExport()) startService()
        }
    }

    /** App in front again: continue what nobody paused by hand (file 10 §3.7.5). */
    fun onAppForeground() {
        scope.launch {
            goOnAfter(Chance.AppInFront)
            // The charger may have been plugged in while the app was closed.
            goOnPreparing()
        }
    }

    /** The app came to the front, or the charger or the computer is there: what waited is tried again, also a voice that failed. */
    fun goOnPreparing() {
        prepare.tryAgain()
        if (prepare.needsVoice() && engine.state.value is VoiceState.Failed) engine.retry()
        if (prepare.hasWork()) startService()
    }

    /** [systemPauseCause] for this export: to save battery is no reason any more once its user has continued it all the same. Heat always is. */
    fun pauseCauseOf(exportId: String): SystemPauseCause? =
        systemPauseCause().takeIf { it != SystemPauseCause.Battery || !exports.mayUseBattery(exportId) }

    /** [systemPauseCause] is another one. */
    fun onPhoneChanged() {
        exports.onPhoneChanged(::pauseCauseOf)
        exportNotices.renew(exports.exports.value, exports.systemPauseCause.value)
    }

    /** The phone has cooled down, or has power again (file 10 §3.7). */
    fun onPhoneCalm() {
        scope.launch { goOnAfter(Chance.PhoneIsCalm) }
    }

    private suspend fun goOnAfter(chance: Chance) {
        pausedExports.goOnAfter(chance)
        if (hasRunnableExport() || prepare.hasWork()) startService()
    }

    /** Whether a book is read now. Who counts a short pause as listening (file 10 §3.6) does that himself. */
    fun listeningActive(): Boolean = playback.state.value.isPlaying

    /**
     * False: Android 12+ refuses to start it from the background (e.g. the charger plugged in while the app is closed); the work then waits for the
     * next app start.
     */
    fun startService(): Boolean = try {
        ContextCompat.startForegroundService(context, Intent(context, BackgroundWorkService::class.java))
        true
    } catch (error: IllegalStateException) {
        Log.w(SCOPE, "work service not started from the background", error)
        false
    }

    private companion object {
        const val SCOPE = "WorkCenter"
    }
}
