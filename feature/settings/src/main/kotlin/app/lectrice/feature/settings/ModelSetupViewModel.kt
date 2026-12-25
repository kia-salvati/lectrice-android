package app.lectrice.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectrice.core.model.DownloadInfo
import app.lectrice.core.model.DownloadNetwork
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.ModelInstallState
import app.lectrice.core.model.ModelStatus
import app.lectrice.core.model.Progress
import app.lectrice.core.model.SettingsStore
import app.lectrice.core.model.Sizes
import app.lectrice.core.model.SpeechPace
import app.lectrice.core.model.VoiceModelInfo
import app.lectrice.core.model.VoiceModelRepository
import app.lectrice.core.model.VoiceSamplePlayer
import app.lectrice.core.model.VoiceSampleState
import app.lectrice.core.model.Voices
import app.lectrice.core.model.suspendRunCatching
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One card of S2 / T2 (file 01 §2, file 11 §3.2). */
data class ModelCard(
    val id: String,
    val name: String,
    /** "Fast · Kokoro 82M v1.0", for the dialogs that cover the card. */
    val title: String,
    /** "Kokoro 82M v1.0 · original, 32-bit" */
    val buildLine: String,
    val description: String,
    /** "Download 140 MB · 169 MB on the phone" */
    val sizeLine: String,
    /** "Fast enough for 1× on this phone" / "Not always fast enough for 1× on this phone: prepare chapters while charging" */
    val speedNote: String,
    /** "Recommended" on Fast. */
    val recommended: Boolean,
    val state: ModelInstallState,
    /** "142 MB of 370 MB · 38 %", also for a model whose download waits while another one's runs. */
    val progressLine: String?,
    val inUse: Boolean,
    val downloadBytes: Long,
    val installedBytes: Long,
)

/** S3 / S3a–S3d and the T2 card's progress. */
data class DownloadUi(
    val modelId: String,
    /** "Fast · Kokoro 82M v1.0" */
    val modelTitle: String,
    /** "142 MB of 370 MB · 38 %" */
    val progressLine: String,
    val percent: Int,
    /** "2.1 MB/s · about 2 min left"; null in the first seconds. */
    val speedLine: String?,
    val paused: Boolean,
    val waitingForNetwork: Boolean,
    val waitingForWifi: Boolean,
    val retryingSoon: Boolean,
    val installing: Boolean,
    val done: Boolean,
    val error: ErrorName?,
    /** S3d numbers, when the error is `StorageFull`. */
    val neededBytes: Long?,
)

sealed interface SetupDialog {
    /** S2b: "You're on mobile data". [bytes]: what is still to come; [resumes] a download that is there in part. */
    data class MobileData(val modelId: String, val modelTitle: String, val bytes: Long, val resumes: Boolean) : SetupDialog

    /** T2c: confirm deleting a model that isn't in use. */
    data class Delete(val modelId: String, val name: String, val bytes: Long) : SetupDialog

    /** The import picked a file that isn't one of our models (or couldn't be read / no space). */
    data class ImportFailed(val name: ErrorName, val neededBytes: Long?, val modelTitle: String? = null) : SetupDialog

    /** The imported file is a model that is already installed: nothing was changed. */
    data class AlreadyInstalled(val name: String, val modelName: String) : SetupDialog
}

data class ModelSetupUiState(
    val cards: List<ModelCard> = emptyList(),
    /** S2: the card the user picked (none at first). */
    val selectedId: String? = null,
    /** "Free space: 23.4 GB" */
    val freeLine: String = "",
    val download: DownloadUi? = null,
    val dialog: SetupDialog? = null,
    val importing: Boolean = false,
    /** "Fast · Kokoro 82M v1.0" once the picked file is recognised; null while it is being checked. */
    val importingModel: String? = null,
    /** S4: the voice is ready; the sample plays "Heart · American English". */
    val ready: Boolean = false,
    /** S4: which model was made ready, "Fast · Kokoro 82M v1.0". */
    val readyModel: String? = null,
    /** The S4 line for slow phones (file 14 §2). */
    val slowPhone: Boolean = false,
    /** S4's sample button: spinner while made, pause icon while playing. */
    val voiceSample: VoiceSampleState = VoiceSampleState(),
) {
    /** "Import from a file…" waits for a running download (file 01 §3.5). */
    val canImport: Boolean get() = !importing && (download == null || download.paused || download.error != null || download.done)
}

interface ModelSetupActions {
    /** S1 "Not now, just read". */
    fun skip()
    fun select(modelId: String)
    fun download(modelId: String)
    fun confirmMobileData(network: DownloadNetwork)
    fun pause()
    /** Also after a failed download, and after a restart of the app. */
    fun resume(modelId: String)
    fun cancel(modelId: String)
    fun importPicked(uri: String)

    /** Stops the import; nothing of it stays on the phone. */
    fun cancelImport()
    fun use(modelId: String)
    fun askDelete(modelId: String)
    fun confirmDelete()
    fun dismissDialog()
    fun playSample()
    fun stopSample()
}

interface ModelSetupNavigation {
    fun toLibrary()
    fun toDownload()

    /** A model was imported from a file. */
    fun imported()
    fun pickPdf()
}

/** S1–S4 (file 01) and the model page T2 (file 11 §3.2). */
class ModelSetupViewModel(
    private val models: VoiceModelRepository,
    private val settings: SettingsStore,
    private val samples: VoiceSamplePlayer,
    private val navigation: ModelSetupNavigation,
) : ViewModel(), ModelSetupActions {
    private val state = MutableStateFlow(ModelSetupUiState())
    val uiState: StateFlow<ModelSetupUiState> = state.asStateFlow()

    /** The model imported from a file, while no download was started since (a finished download says so itself). */
    private var imported: VoiceModelInfo? = null
    private var importJob: Job? = null

    init {
        viewModelScope.launch {
            combine(models.statuses, models.download) { statuses, download -> statuses to download }.collect { (statuses, download) ->
                val ui = download?.let { downloadUi(it, statuses) }
                state.update { it.copy(cards = statuses.map(::card), download = ui, ready = isReady(download), readyModel = imported?.title ?: ui?.modelTitle, slowPhone = models.isSlowPhone()) }
            }
        }
        viewModelScope.launch { samples.state.collect { sample -> state.update { it.copy(voiceSample = sample) } } }
        refreshFree()
    }

    private fun isReady(download: DownloadInfo?): Boolean = download?.state == ModelInstallState.Installed || imported != null

    private fun refreshFree() {
        viewModelScope.launch { state.update { it.copy(freeLine = "Free space: ${Sizes.format(models.freeBytes())}") } }
    }

    private fun card(status: ModelStatus): ModelCard {
        val info = status.model
        val speedNote = if (SpeechPace.keepsUp(models.rtf(info.id))) "Fast enough for 1× on this phone" else "Not always fast enough for 1× on this phone: prepare chapters while charging"
        return ModelCard(
            id = info.id,
            name = info.name,
            title = info.title,
            buildLine = info.buildLine,
            description = info.description,
            sizeLine = "Download ${Sizes.format(info.downloadBytes)} · ${Sizes.format(info.installedBytes)} on the phone",
            speedNote = speedNote,
            recommended = info.recommended,
            state = status.state,
            progressLine = (status.state as? ModelInstallState.Downloading)?.let { progressLine(it.doneBytes, it.totalBytes) },
            inUse = status.inUse,
            downloadBytes = info.downloadBytes,
            installedBytes = info.installedBytes,
        )
    }

    private fun downloadUi(info: DownloadInfo, statuses: List<ModelStatus>): DownloadUi {
        val downloading = info.state as? ModelInstallState.Downloading
        val failed = info.state as? ModelInstallState.Failed
        val speed = info.bytesPerSecond?.takeIf { it > 0 }?.let { perSecond ->
            val seconds = (info.totalBytes - info.doneBytes) / perSecond
            val left = if (seconds < SECONDS_PER_MINUTE) "under a minute left" else "about ${seconds / SECONDS_PER_MINUTE} min left"
            "${"%.1f".format(perSecond / BYTES_PER_MB)} MB/s · $left"
        }
        return DownloadUi(
            modelId = info.modelId,
            modelTitle = statuses.firstOrNull { it.model.id == info.modelId }?.model?.title.orEmpty(),
            progressLine = progressLine(info.doneBytes, info.totalBytes),
            percent = Progress.percentDone(info.doneBytes, info.totalBytes),
            speedLine = speed,
            paused = downloading?.paused == true,
            waitingForNetwork = downloading?.waitingForNetwork == true,
            waitingForWifi = downloading?.waitingForWifi == true,
            retryingSoon = downloading?.retryingSoon == true,
            installing = info.state == ModelInstallState.Installing,
            done = info.state == ModelInstallState.Installed,
            error = failed?.name,
            neededBytes = if (failed?.name == ErrorName.StorageFull) models.spaceNeeded(info.modelId) else null,
        )
    }

    /** "almost 140 MB of 140 MB" while the missing bytes are too few to show. */
    private fun progressLine(doneBytes: Long, totalBytes: Long): String {
        val (done, total) = Sizes.format(doneBytes) to Sizes.format(totalBytes)
        val almost = if (doneBytes < totalBytes && done == total) "almost " else ""
        return "$almost$done of $total · ${Progress.percentDone(doneBytes, totalBytes)} %"
    }

    override fun skip() {
        settings.update { it.copy(firstRunDone = true) }
        navigation.toLibrary()
    }

    override fun select(modelId: String) = state.update { it.copy(selectedId = modelId) }

    override fun download(modelId: String) {
        viewModelScope.launch {
            val card = state.value.cards.firstOrNull { it.id == modelId } ?: return@launch
            val needed = models.spaceNeeded(modelId)
            if (models.freeBytes() < needed) {
                state.update { it.copy(dialog = SetupDialog.ImportFailed(ErrorName.StorageFull, needed, card.title)) }
                return@launch
            }
            if (models.needsNetworkChoice(modelId)) askAboutMobileData(card, resumes = false) else start(modelId, network = null)
        }
    }

    private fun askAboutMobileData(card: ModelCard, resumes: Boolean) {
        val done = (card.state as? ModelInstallState.Downloading)?.doneBytes ?: 0
        state.update { it.copy(dialog = SetupDialog.MobileData(card.id, card.title, card.downloadBytes - done, resumes)) }
    }

    private fun start(modelId: String, network: DownloadNetwork?) {
        settings.update { it.copy(firstRunDone = true) }
        imported = null
        state.update { it.copy(ready = false) }
        models.startDownload(modelId, network)
        navigation.toDownload()
    }

    override fun confirmMobileData(network: DownloadNetwork) {
        val dialog = state.value.dialog as? SetupDialog.MobileData ?: return
        state.update { it.copy(dialog = null) }
        if (dialog.resumes) resumeWith(dialog.modelId, network) else start(dialog.modelId, network)
    }

    override fun pause() = models.pauseDownload()

    override fun resume(modelId: String) {
        val card = state.value.cards.firstOrNull { it.id == modelId }
        if (card != null && models.needsNetworkChoice(modelId)) askAboutMobileData(card, resumes = true) else resumeWith(modelId, network = null)
    }

    private fun resumeWith(modelId: String, network: DownloadNetwork?) {
        imported = null
        if (network == null) models.resumeDownload(modelId) else models.startDownload(modelId, network)
    }

    override fun cancel(modelId: String) = models.cancelDownload(modelId)

    override fun importPicked(uri: String) {
        if (!state.value.canImport) return
        state.update { it.copy(importing = true, importingModel = null) }
        importJob = viewModelScope.launch {
            try {
                val result = models.importArchive(uri) { model -> state.update { it.copy(importingModel = model.title) } }
                if (result.alreadyInstalled) {
                    state.update { it.copy(importing = false, dialog = SetupDialog.AlreadyInstalled(result.model.name, result.model.modelName)) }
                    return@launch
                }
                settings.update { it.copy(firstRunDone = true) }
                imported = result.model
                state.update { it.copy(importing = false, ready = true, readyModel = result.model.title) }
                refreshFree()
                navigation.imported()
            } catch (error: LectriceError) {
                state.update { it.copy(importing = false, dialog = SetupDialog.ImportFailed(error.name, error.bytes, it.importingModel)) }
            }
        }
    }

    override fun cancelImport() {
        importJob?.cancel()
        importJob = null
        state.update { it.copy(importing = false) }
    }

    override fun use(modelId: String) = models.use(modelId)

    override fun askDelete(modelId: String) {
        val card = state.value.cards.firstOrNull { it.id == modelId } ?: return
        state.update { it.copy(dialog = SetupDialog.Delete(modelId, card.name, card.installedBytes)) }
    }

    override fun confirmDelete() {
        val dialog = state.value.dialog as? SetupDialog.Delete ?: return
        state.update { it.copy(dialog = null) }
        viewModelScope.launch {
            suspendRunCatching { models.delete(dialog.modelId) }
            refreshFree()
        }
    }

    override fun dismissDialog() = state.update { it.copy(dialog = null) }

    override fun playSample() = samples.play(Voices.DEFAULT_VOICE_ID)

    override fun stopSample() = samples.stop()

    private companion object {
        const val SECONDS_PER_MINUTE = 60L
        const val BYTES_PER_MB = 1_000_000.0
    }
}
