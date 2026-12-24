package app.lectrice.core.model

import kotlinx.coroutines.flow.StateFlow

/** One downloadable voice model (file 01; user 2026-10-25: Fast, Full quality, Small). */
data class VoiceModelInfo(
    val id: String,
    /** The core's engine id: cached clips and exports are keyed by it, so models never mix. */
    val engineId: String,
    val name: String,
    /** The model itself: "Kokoro 82M v1.0". */
    val modelName: String,
    /** Which build of that model it is: "original, 32-bit". */
    val buildName: String,
    val description: String,
    val downloadBytes: Long,
    val installedBytes: Long,
    /** The one the setup screens suggest. */
    val recommended: Boolean = false,
) {
    /** "Fast · Kokoro 82M v1.0": where no card says which model it is. */
    val title: String get() = "$name · $modelName"

    /** "Kokoro 82M v1.0 · original, 32-bit": the quiet line under [name]. */
    val buildLine: String get() = "$modelName · $buildName"
}

sealed interface ModelInstallState {
    data object NotInstalled : ModelInstallState

    data class Downloading(
        val doneBytes: Long,
        val totalBytes: Long,
        val paused: Boolean,
        val waitingForNetwork: Boolean,
        val waitingForWifi: Boolean,
        /** The connection was cut or the server had a problem: the next try comes by itself. */
        val retryingSoon: Boolean = false,
    ) : ModelInstallState

    /** Checking the archive's SHA-256, then unpacking. */
    data object Installing : ModelInstallState

    data object Installed : ModelInstallState

    data class Failed(val name: ErrorName) : ModelInstallState
}

data class ModelImport(val model: VoiceModelInfo, val alreadyInstalled: Boolean)

data class ModelStatus(val model: VoiceModelInfo, val state: ModelInstallState, val inUse: Boolean)

/** S3's numbers (file 01 §3.3). */
data class DownloadInfo(
    val modelId: String,
    val doneBytes: Long,
    val totalBytes: Long,
    val bytesPerSecond: Long?,
    val state: ModelInstallState,
)

/** Whether speech is made fast enough to listen without pauses. One answer for the player, the voice cards and Prepare. */
object SpeechPace {
    /** Some room is left for everything else the phone does. */
    private const val MAX_LOAD = 0.95f

    /** [rtf]: seconds of work for a second of speech. */
    fun keepsUp(rtf: Float, speed: PlaybackSpeed = PlaybackSpeed.X1): Boolean = rtf * speed.rate <= MAX_LOAD
}

/** The answer to "You're on mobile data". Without one a download uses Wi-Fi only. */
enum class DownloadNetwork { WifiOnly, Any }

/** The voice models: what's installed and in use, downloads, switching and deleting (files 01, 11 §3.2). */
interface VoiceModelRepository {
    val statuses: StateFlow<List<ModelStatus>>
    val download: StateFlow<DownloadInfo?>

    fun refresh()

    /** Mobile data is in use now and nobody was asked about it for this model's download: ask before it starts or goes on. */
    fun needsNetworkChoice(modelId: String): Boolean

    /** One download at a time: another one that runs is paused. [network] null: nobody was asked; an answer given before holds. */
    fun startDownload(modelId: String, network: DownloadNetwork?)

    /** Goes on with what is there of the model, also after a restart of the app, and keeps to the answer about mobile data. */
    fun resumeDownload(modelId: String)

    fun pauseDownload()

    /** Nothing of the model's download stays. */
    fun cancelDownload(modelId: String)

    /**
     * "Import from a file…": the model the file is. One already installed is left as it is (it may be in use).
     * Cancelling stops the import and leaves nothing behind. [onRecognized]: the file is this model, and is unpacked
     * now (called on a background thread).
     */
    suspend fun importArchive(uri: String, onRecognized: (VoiceModelInfo) -> Unit): ModelImport

    /** "Use this": the next play loads it (playback reloads at the same sentence if it is playing). */
    fun use(modelId: String)

    suspend fun delete(modelId: String)

    suspend fun freeBytes(): Long

    /** Free space a download of the model needs now (file 01 §3.2). */
    fun spaceNeeded(modelId: String): Long

    /** Real-time factor to plan with: measured on this phone if known, else the spike's number for this phone class. */
    fun rtf(modelId: String): Float

    /** Whether this phone makes speech slower than real time with the default model (S10+ class, file 14). */
    fun isSlowPhone(): Boolean
}
