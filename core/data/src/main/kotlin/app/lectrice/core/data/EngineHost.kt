package app.lectrice.core.data

import app.lectrice.core.model.ModelInstallState
import app.lectrice.core.model.Progress
import app.lectrice.core.model.SettingsStore
import app.lectrice.core.model.VoiceAvailability
import app.lectrice.core.model.VoiceState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import uniffi.lectrice_ffi.EngineStatus
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/** [wanted] was chosen and can't be loaded, so the listener goes on with [used]. [lowMemory]: there wasn't enough free memory for it. */
data class ModelGivenUp(val wanted: ModelSpec, val used: ModelSpec, val lowMemory: Boolean)

/** Whether an export has its voice now. [ShortOfMemory] passes by itself, often within seconds. [Gone]: not installed, or it doesn't load. */
enum class ExportVoice { Loaded, ShortOfMemory, Gone }

/**
 * Owns the speech engine's lifetime (spec §5.4): loaded lazily on the first play, prepare or export, kept while anything
 * needs it, unloaded after 5 idle minutes (one, once the app is left) or when Android asks for memory. One engine at a time.
 */
class EngineHost(
    private val core: CoreEngine,
    private val models: ModelStore,
    private val factory: EngineFactory,
    private val settings: SettingsStore,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** What Android says is free; null when unknown. */
    private val availableMemory: () -> Long?,
) : VoiceAvailability {
    /** Held while the engine loads or unloads; the loaded model is also read without it ([loadedModel]), hence volatile. */
    private val mutex = Mutex()
    /** Shared by all who speak with the engine ([speak]); who loads another one has it alone. */
    private val speaking = ReentrantReadWriteLock()
    /** What [followDownload] saw last; the voice's state goes back to it whenever no voice is installed. */
    @Volatile private var download: VoiceState.Downloading? = null
    private val voiceState = MutableStateFlow(stateWithoutEngine())
    @Volatile private var loadedModelId: String? = null
    @Volatile private var loadedThreads: Int? = null
    /** The model the core still holds, also while [loadedModelId] is cleared to make the next [ensureLoaded] load again. */
    private var inMemory: ModelSpec? = null
    /** A computer helps: [CoreEngine.reload] loads nothing, and the core loads the model when the phone has to speak itself, if it [sparesMemory]. */
    @Volatile private var isLoadedLater = false
    /** [users] and [idleTimer] are guarded by `synchronized(this)`. */
    private var idleTimer: Job? = null
    private var users = 0
    private var isSomebodyThere = true
    private var loads = 0L
    private val assembledLoad = MutableStateFlow<Long?>(null)

    override val state: StateFlow<VoiceState> = voiceState.asStateFlow()

    /**
     * A new number each time the core's speech services are built around a fresh engine, `null` while there is none.
     * Settings the core keeps per engine (the read-ahead minutes) are applied again on each new number.
     */
    val assembled: StateFlow<Long?> = assembledLoad.asStateFlow()

    /** What was loaded last for a listener. While another model that he has chosen can't be loaded, there is a way back to it. */
    private var lastUsed: ModelSpec? = null
    private val mutableGivenUp = MutableSharedFlow<ModelGivenUp>(extraBufferCapacity = 1)

    /** Each time that a chosen model couldn't be loaded and the one before is used again. */
    val givenUp: SharedFlow<ModelGivenUp> = mutableGivenUp.asSharedFlow()

    private val voiceChanged = MutableStateFlow(0L)

    /** Goes up when loading may work that didn't before: a voice was installed, chosen or made new, or one loaded after a failure. */
    val voiceChanges: StateFlow<Long> = voiceChanged.asStateFlow()

    /**
     * Shows a download as the voice's state while no voice is installed (file 01; the library banner reads it). Paused, it
     * is still under way; failed, finished or cancelled, it isn't.
     */
    suspend fun followDownload(progress: Flow<DownloadProgress?>) {
        progress.map(::asVoiceState).distinctUntilChanged().collect { seen ->
            download = seen
            voiceState.update { current ->
                if (current is VoiceState.Downloading || (seen != null && models.installed().isEmpty())) stateWithoutEngine() else current
            }
        }
    }

    private fun asVoiceState(progress: DownloadProgress?): VoiceState.Downloading? = when (progress?.state) {
        is ModelInstallState.Downloading, ModelInstallState.Installing -> {
            val paused = (progress.state as? ModelInstallState.Downloading)?.paused == true
            VoiceState.Downloading(Progress.percentDone(progress.doneBytes, progress.totalBytes), progress.spec.info.title, paused)
        }
        else -> null
    }

    /** The model the user listens with: the setting if installed, else the first installed one. */
    fun activeModel(): ModelSpec? {
        val chosen = ModelSpec.byId(settings.settings.value.activeModelId)
        return chosen?.takeIf(models::isInstalled) ?: models.installed().firstOrNull()
    }

    fun threads(): Int = settings.settings.value.threadsOverride ?: DeviceProfile.defaultThreads()

    /** Exports run on at most 4 threads (user 2026-11-13: cooler); playback reloads with [threads] when it starts. */
    fun exportThreads(): Int = minOf(threads(), EXPORT_THREADS)

    /**
     * Makes sure the active model is loaded; returns its engine id, or null (missing or failed: [state] says which). One that was just chosen
     * and can't be loaded gives way to the one before ([givenUp]). Who asks the core for speech uses [speak].
     */
    suspend fun ensureLoaded(): String? = withContext(io) { mutex.withLock { loadActiveLocked() } }

    private fun loadActiveLocked(): String? {
        val wanted = activeModel()
        val engineId = loadLocked(wanted)
        if (engineId != null) lastUsed = wanted
        return when {
            engineId != null || wanted == null -> engineId
            // Another one was chosen while this one was tried.
            wanted != activeModel() -> loadActiveLocked()
            else -> goBackLocked(wanted)
        }
    }

    private fun goBackLocked(wanted: ModelSpec): String? {
        val before = lastUsed?.takeIf { it != wanted && models.isInstalled(it) } ?: return null
        val isLowMemory = voiceState.value == VoiceState.Failed(lowMemory = true)
        // Nothing has failed for the listener yet.
        voiceState.value = VoiceState.Installed
        val engineId = (if (inMemory == before) useInMemory(before) else loadLocked(before)) ?: return null
        Log.w(SCOPE, "model given up id=${wanted.info.id} lowMemory=$isLowMemory back to=${before.info.id}")
        settings.update { if (activeModel() == wanted) it.copy(activeModelId = before.info.id) else it }
        mutableGivenUp.tryEmit(ModelGivenUp(wanted, before, isLowMemory))
        return engineId
    }

    /** The core still has it: a refusal leaves the loaded engine in place. */
    private fun useInMemory(spec: ModelSpec): String {
        loadedModelId = spec.info.id
        voiceState.value = VoiceState.Installed
        return spec.info.engineId
    }

    /** The active model for work that nobody listens to, on [exportThreads]; null as for [ensureLoaded]. */
    suspend fun ensureLoadedForExport(): String? = withContext(io) { mutex.withLock { loadLocked(activeModel(), exportThreads()) } }

    /** The model that an export is made with, while nobody listens (file 10 §3.6), on [exportThreads]. Never two engines at once. */
    suspend fun loadForExport(engineId: String): ExportVoice = withContext(io) {
        mutex.withLock {
            val spec = installedModel(engineId) ?: return@withLock ExportVoice.Gone
            val stateBefore = voiceState.value
            if (loadLocked(spec, exportThreads()) != null) return@withLock ExportVoice.Loaded
            val isShortOfMemory = voiceState.value == VoiceState.Failed(lowMemory = true)
            // It says nothing about the voice of the listener.
            if (spec != activeModel()) voiceState.value = stateBefore
            if (isShortOfMemory) ExportVoice.ShortOfMemory else ExportVoice.Gone
        }
    }

    /**
     * Some engine, whichever: the core plans and makes exports only while it has one. The active model goes first, as a listener may want it in a moment;
     * [engineId], the export's own, when that one can't be loaded.
     */
    suspend fun ensureAnyForExport(engineId: String?): Boolean =
        loadedModel() != null || ensureLoadedForExport() != null ||
            (engineId != null && engineId != activeModel()?.info?.engineId && loadForExport(engineId) == ExportVoice.Loaded)

    /** The model that exports with this engine id are made with; null when it isn't installed. */
    fun installedModel(engineId: String): ModelSpec? = models.installed().firstOrNull { it.info.engineId == engineId }

    /**
     * Whether it makes sense to load a voice now. Not without one, and not after one failed, until [voiceChanges] or [retry]: a
     * try costs seconds of full load. Too little memory costs nothing to ask for and passes by itself.
     */
    fun canLoad(): Boolean = loadedModelId != null || when (val now = voiceState.value) {
        VoiceState.Installed -> true
        is VoiceState.Failed -> now.lowMemory
        is VoiceState.Downloading, VoiceState.NotInstalled -> false
    }

    /**
     * What [look] sees while no engine is being loaded or let go. In between the core has nothing that speaks, and says of every export that the
     * system has paused it.
     */
    suspend fun <T> betweenLoads(look: suspend () -> T): T = mutex.withLock { look() }

    /** The model whose engine is loaded now, if any. */
    fun loadedModel(): ModelSpec? = ModelSpec.byId(loadedModelId)

    /**
     * What the core answers to [request], with the active model loaded for it; null without one ([state] says why). The core keeps an engine
     * in memory until the last sentence that it makes with it, and a phone has no room for two, so another one is loaded only after that.
     * Blocks, on ExoPlayer's loader thread for instance.
     */
    fun <T : Any> speak(request: () -> T): T? {
        while (true) {
            runBlocking { ensureLoaded() } ?: return null
            // Another model can have been chosen since.
            speaking.read { if (isActiveLoaded()) return request() }
        }
    }

    private fun isActiveLoaded(): Boolean = loadedModel().let { it != null && it == activeModel() }

    private fun loadLocked(model: ModelSpec?, threads: Int = threads()): String? {
        val spec = model ?: return null.also { voiceState.value = stateWithoutEngine() }
        if (loadedModelId == spec.info.id && loadedThreads == threads) return spec.info.engineId.also { unloadWhenIdle() }
        // The core lets the loaded engine go before it loads the new one. A refusal leaves the loaded one in place.
        val available = availableMemory()
        Log.i(SCOPE, "memory before loading id=${spec.info.id} available=$available held=${inMemory?.info?.id} later=$isLoadedLater")
        if (!isLoadedLater && !EngineMemory.fits(available, spec, inMemory)) {
            Log.w(SCOPE, "not enough memory for the engine")
            if (inMemory == spec) return useInMemory(spec)
            voiceState.value = VoiceState.Failed(lowMemory = true)
            return null
        }
        val started = System.nanoTime()
        val status = speaking.write {
            loadedModelId = null
            core.reload(factory.config(spec, threads))
        }
        return when (status) {
            is EngineStatus.Ready -> {
                loadedModelId = spec.info.id
                inMemory = spec
                loadedThreads = threads
                val isBack = voiceState.value != VoiceState.Installed
                voiceState.value = VoiceState.Installed
                assembledLoad.value = ++loads
                if (isBack) voiceChanged.update { it + 1 }
                Log.i(SCOPE, "engine loaded id=${status.engineId} threads=$threads ms=${(System.nanoTime() - started) / NANOS_PER_MS}")
                unloadWhenIdle()
                status.engineId
            }
            is EngineStatus.Failed -> {
                loadedModelId = null
                inMemory = null
                assembledLoad.value = null
                voiceState.value = VoiceState.Failed()
                Log.w(SCOPE, "engine failed ${status.error.name}")
                null
            }
            EngineStatus.Missing, EngineStatus.Unloaded -> {
                loadedModelId = null
                inMemory = null
                assembledLoad.value = null
                voiceState.value = VoiceState.NotInstalled
                null
            }
        }
    }

    /** Something needs the engine (playback, an export, a prepare job); the idle timer stops while any user holds it. */
    fun acquire() {
        synchronized(this) {
            users++
            idleTimer?.cancel()
        }
    }

    fun release() {
        synchronized(this) {
            users = (users - 1).coerceAtLeast(0)
        }
        unloadWhenIdle()
    }

    /** Somebody listens or has the app open, or nobody any more: a Play is less likely then, and the memory is worth more to other apps. */
    @Synchronized
    fun onSomebodyThere(isThere: Boolean) {
        if (isThere == isSomebodyThere) return
        isSomebodyThere = isThere
        unloadWhenIdle()
    }

    /** Also after a use that nobody holds it for: a voice sample, the computer helper, a sentence that is asked for while paused. */
    @Synchronized
    private fun unloadWhenIdle() = if (isSomebodyThere) unloadUnusedAfter(IDLE_UNLOAD_MS, "idle") else unloadUnusedAfter(LEFT_UNLOAD_MS, "app left")

    /** The app was closed. Not at once: an export that was asked for with the last touch holds it only a moment later. */
    fun unloadSoon() = unloadUnusedAfter(CLOSED_UNLOAD_MS, "app closed")

    @Synchronized
    private fun unloadUnusedAfter(waitMs: Long, reason: String) {
        if (users > 0) return
        idleTimer?.cancel()
        idleTimer = scope.launch {
            delay(waitMs)
            unload(reason)
        }
    }

    /** `onTrimMemory` (background or worse) with nothing playing, or 5 idle minutes. */
    suspend fun unload(reason: String) = withContext(io) { unloadLocked(reason) }

    private suspend fun unloadLocked(reason: String) = mutex.withLock {
        // Not [loadedModelId]: after another choice the core still holds the old engine, until a load that may never come.
        if (assembledLoad.value == null || synchronized(this) { users > 0 }) return@withLock
        core.unload()
        loadedModelId = null
        inMemory = null
        assembledLoad.value = null
        Log.i(SCOPE, "engine unloaded ($reason)")
    }

    /**
     * The user picked another model: the next [ensureLoaded] loads it, unless somebody has asked for speech and had it loaded since the setting
     * says so. Waits for a load that is under way.
     */
    suspend fun modelChosen() = mutex.withLock { onChangeLocked(isLoadedStill = isActiveLoaded()) }

    /** Another computer helps ([withComputer]), or none any more: the engine is built anew by the next [ensureLoaded]. */
    suspend fun computerChanged(withComputer: Boolean) = mutex.withLock {
        if (isLoadedLater) {
            // Whether the core has loaded it isn't known here.
            core.unload()
            inMemory = null
        }
        isLoadedLater = withComputer
        onChangeLocked(isLoadedStill = false)
    }

    /**
     * Whether the core may load the phone's own voice now, while a computer helps. Not for a sentence that was waited for when the reading was paused
     * and the app closed: hundreds of MB for nobody. Play asks for it again.
     */
    fun sparesMemory(): Boolean = isNeeded() && hasRoom()

    @Synchronized
    private fun isNeeded(): Boolean = isSomebodyThere || users > 0

    private fun hasRoom(): Boolean {
        val spec = loadedModel() ?: activeModel() ?: return true
        val available = availableMemory()
        return EngineMemory.fits(available, spec, loaded = null).also { if (!it) Log.w(SCOPE, "not enough memory for the phone's own voice available=$available") }
    }

    /** The computer is away, and the phone's own voice, loaded only now, doesn't load. The next [ensureLoaded] tries it again. */
    fun ownVoiceFailed() {
        if (!isLoadedLater || !isNeeded()) return
        voiceState.value = VoiceState.Failed(lowMemory = !hasRoom())
        loadedModelId = null
    }

    /** [spec] was downloaded or imported, for the first time or anew. Another one that is in use stays loaded: a reader would hear the gap. */
    suspend fun modelInstalled(spec: ModelSpec) = mutex.withLock { onChangeLocked(isLoadedStill = spec != activeModel()) }

    private fun onChangeLocked(isLoadedStill: Boolean) {
        if (!isLoadedStill) loadedModelId = null
        voiceState.value = stateWithoutEngine()
        voiceChanged.update { it + 1 }
    }

    override fun retry() {
        // At once: who asks for a sentence right after this gets a new engine, not the one that has failed.
        loadedModelId = null
        scope.launch { ensureLoaded() }
    }

    private fun stateWithoutEngine(): VoiceState = if (models.installed().isNotEmpty()) VoiceState.Installed else download ?: VoiceState.NotInstalled

    private companion object {
        const val SCOPE = "Engine"
        const val EXPORT_THREADS = 4
        const val IDLE_UNLOAD_MS = 5 * 60_000L
        const val LEFT_UNLOAD_MS = 60_000L
        const val CLOSED_UNLOAD_MS = 3_000L
        const val NANOS_PER_MS = 1_000_000
    }
}
