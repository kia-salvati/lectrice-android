package app.lectrice.core.work

import android.content.Context
import android.net.Uri
import app.lectrice.core.data.DeviceProfile
import app.lectrice.core.data.DownloadProgress
import app.lectrice.core.data.EngineHost
import app.lectrice.core.data.ForeignInput
import app.lectrice.core.data.ForeignLimits
import app.lectrice.core.data.ModelInstaller
import app.lectrice.core.data.ModelSpec
import app.lectrice.core.data.ModelStore
import app.lectrice.core.model.DownloadInfo
import app.lectrice.core.model.DownloadNetwork
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.ModelImport
import app.lectrice.core.model.ModelInstallState
import app.lectrice.core.model.ModelStatus
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.SettingsStore
import app.lectrice.core.model.SpeechPace
import app.lectrice.core.model.VoiceModelInfo
import app.lectrice.core.model.VoiceModelRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.concurrent.CancellationException

/**
 * The three voice models on this phone (files 01, 11 §3.2). Measured real-time factors are remembered per model;
 * before any is measured the numbers measured on a phone of this class are used (S10+ class: 4 big cores; S26 class: 8),
 * so the first run and Settings say the same thing.
 */
class AndroidVoiceModels(
    private val context: Context,
    private val models: ModelStore,
    private val installer: ModelInstaller,
    private val work: WorkCenter,
    private val engine: EngineHost,
    private val settings: SettingsStore,
    private val playback: PlaybackController,
    private val onModelChanged: () -> Unit,
    private val scope: CoroutineScope,
) : VoiceModelRepository {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val mutableStatuses = MutableStateFlow(compute())
    override val statuses: StateFlow<List<ModelStatus>> = mutableStatuses.asStateFlow()

    override val download: StateFlow<DownloadInfo?> = installer.progress
        .map(::info)
        // Not null at first: the download page takes that for a cancelled download.
        .stateIn(scope, SharingStarted.Eagerly, info(installer.progress.value))

    init {
        scope.launch {
            installer.progress.collect { refresh() }
        }
        // One that can't be loaded gives way to the one before by itself.
        scope.launch {
            engine.givenUp.collect { refresh() }
        }
        scope.launch {
            // Only when it is told: at the next sentence another model can be loaded, and this isn't its speed.
            playback.state.map { it.rtf }.distinctUntilChanged().filterNotNull().collect { rtf ->
                engine.loadedModel()?.let { prefs.edit().putFloat(RTF_PREFIX + it.info.id, rtf).apply() }
            }
        }
    }

    private fun info(progress: DownloadProgress?): DownloadInfo? =
        progress?.let { DownloadInfo(it.spec.info.id, it.doneBytes, it.totalBytes, it.bytesPerSecond, it.state) }

    override fun refresh() {
        mutableStatuses.value = compute()
    }

    private fun compute(): List<ModelStatus> {
        val active = engine.activeModel()
        val progress = installer.progress.value
        return ModelSpec.entries.map { spec ->
            val state = when {
                models.isInstalled(spec) -> ModelInstallState.Installed
                progress != null && progress.spec == spec -> progress.state
                installer.downloadedBytes(spec) > 0 -> ModelInstallState.Downloading(installer.downloadedBytes(spec), spec.info.downloadBytes, paused = true, waitingForNetwork = false, waitingForWifi = false)
                else -> ModelInstallState.NotInstalled
            }
            ModelStatus(spec.info, state, inUse = spec == active)
        }
    }

    override fun needsNetworkChoice(modelId: String): Boolean = installer.isMetered() && installer.networkChoice(spec(modelId)) == null

    override fun startDownload(modelId: String, network: DownloadNetwork?) {
        work.startDownload(spec(modelId), network)
        refresh()
    }

    override fun pauseDownload() {
        work.pauseDownload()
        refresh()
    }

    override fun resumeDownload(modelId: String) = startDownload(modelId, network = null)

    override fun cancelDownload(modelId: String) {
        cancelDownload(spec(modelId))
        refresh()
    }

    /** What the screens show is one download; another model can have a part file of its own. */
    private fun cancelDownload(spec: ModelSpec) {
        if (installer.progress.value?.spec == spec) work.cancelDownload() else installer.discard(spec)
    }

    override suspend fun importArchive(uri: String, onRecognized: (VoiceModelInfo) -> Unit): ModelImport = withContext(Dispatchers.IO) {
        val job = coroutineContext.job
        try {
            val imported = installer.importArchive({ open(Uri.parse(uri), stopped = { !job.isActive }) }, { spec -> onRecognized(spec.info) }, cancelled = { !job.isActive })
            val spec = imported.spec
            if (imported.alreadyInstalled) return@withContext ModelImport(spec.info, alreadyInstalled = true)
            // A paused or failed download of the same model has nothing left to do.
            cancelDownload(spec)
            if (settings.settings.value.activeModelId == null || engine.activeModel() == null) settings.update { it.copy(activeModelId = spec.info.id) }
            engine.modelInstalled(spec)
            ModelImport(spec.info, alreadyInstalled = false)
        } finally {
            // A cancel that comes after the unpacked model got its name is too late, at whatever step it is noticed: the
            // model is there, so the list says so.
            refresh()
        }
    }

    /** Another app's provider can refuse with any exception, not only an [java.io.IOException], or never answer. */
    private fun open(uri: Uri, stopped: () -> Boolean): InputStream = try {
        ForeignInput.open(ForeignLimits.LARGE_FILE, stopped) { context.contentResolver.openInputStream(uri) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: RuntimeException) {
        throw LectriceError(ErrorName.FileUnreadable, error)
    } ?: throw LectriceError(ErrorName.FileUnreadable)

    override fun use(modelId: String) {
        settings.update { it.copy(activeModelId = modelId) }
        onModelChanged()
        refresh()
    }

    override suspend fun delete(modelId: String) = withContext(Dispatchers.IO) {
        val spec = spec(modelId)
        if (engine.activeModel() == spec) throw LectriceError(ErrorName.RequestInvalid)
        models.delete(spec)
        refresh()
    }

    override suspend fun freeBytes(): Long = withContext(Dispatchers.IO) { installer.freeBytes() }

    override fun spaceNeeded(modelId: String): Long = installer.spaceNeeded(spec(modelId))

    override fun rtf(modelId: String): Float {
        val measured = prefs.getFloat(RTF_PREFIX + modelId, 0f)
        if (measured > 0f) return measured
        val slowClass = DeviceProfile.defaultThreads() <= SLOW_CLASS_THREADS
        return when (spec(modelId)) {
            ModelSpec.Fast -> if (slowClass) SLOW_CLASS_FAST_RTF else 0.38f
            ModelSpec.Full, ModelSpec.Small -> if (slowClass) 1.76f else 0.58f
        }
    }

    override fun isSlowPhone(): Boolean = !SpeechPace.keepsUp(rtf((engine.activeModel() ?: ModelSpec.DEFAULT).info.id))

    private fun spec(modelId: String): ModelSpec = ModelSpec.byId(modelId) ?: throw LectriceError(ErrorName.RequestInvalid)

    private companion object {
        const val FILE = "models"
        const val RTF_PREFIX = "rtf."
        /** Phones with 4 or fewer big cores are the S10+ class in the spike (variants-cores). */
        const val SLOW_CLASS_THREADS = 4
        /** Fast on the S10+ with the current engine (QA round 5: 0.7–0.8; the spike measured 1.11 with an older one). */
        const val SLOW_CLASS_FAST_RTF = 0.8f
    }
}
