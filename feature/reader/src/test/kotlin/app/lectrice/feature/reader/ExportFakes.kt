package app.lectrice.feature.reader

import app.lectrice.core.model.AppSettings
import app.lectrice.core.model.AudioExport
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.AudiobookFileInfo
import app.lectrice.core.model.AudiobookImport
import app.lectrice.core.model.AudiobookKind
import app.lectrice.core.model.AudiobookLink
import app.lectrice.core.model.AudiobookMode
import app.lectrice.core.model.AudiobookRepository
import app.lectrice.core.model.AudiobookTimeline
import app.lectrice.core.model.Block
import app.lectrice.core.model.BlockKind
import app.lectrice.core.model.BookThatWaits
import app.lectrice.core.model.CopyNotSaved
import app.lectrice.core.model.Document
import app.lectrice.core.model.DownloadInfo
import app.lectrice.core.model.DownloadNetwork
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.ExportEstimate
import app.lectrice.core.model.ExportRepository
import app.lectrice.core.model.ExportRequest
import app.lectrice.core.model.ExportStatus
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.ModelImport
import app.lectrice.core.model.ModelInstallState
import app.lectrice.core.model.ModelStatus
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.PlaybackNotice
import app.lectrice.core.model.PlaybackSpeed
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.Sentence
import app.lectrice.core.model.SettingsStore
import app.lectrice.core.model.SleepTimer
import app.lectrice.core.model.SystemPauseCause
import app.lectrice.core.model.Voice
import app.lectrice.core.model.VoiceGender
import app.lectrice.core.model.VoiceLanguage
import app.lectrice.core.model.VoiceModelInfo
import app.lectrice.core.model.VoiceModelRepository
import app.lectrice.core.model.VoiceRepository
import app.lectrice.core.model.VoiceSampleState
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** An invented two-paragraph book. */
internal fun inventedDocument(id: String = "d".repeat(64)): Document {
    val sentences = (0 until SENTENCES).map { Sentence(it, "Invented sentence number $it.", pageIndex = 1 + it / 2) }
    val blocks = sentences.chunked(2).mapIndexed { index, chunk -> Block(index, BlockKind.Paragraph, null, chunk.first().pageIndex, true, null, chunk, null) }
    return Document(id, "The Invented Book", pageCount = 3, cleanerVersion = 2, pages = emptyList(), toc = emptyList(), blocks = blocks, lastSentenceId = null)
}

private const val SENTENCES = 6

internal fun export(documentId: String, status: ExportStatus, done: Int, total: Int = 100) = AudioExport(
    id = "e1", documentId = documentId, voiceId = "af_heart", speed = PlaybackSpeed.X1, engineId = "engine-a", range = null, rangeLabel = null,
    title = "The Invented Book", status = status, pausedBy = null, assembling = false, error = null, sentencesDone = done, sentencesTotal = total,
    partsDone = 0, partsTotal = 2, secondsLeft = null, fileBytes = if (status == ExportStatus.Done) 8_000_000 else null,
    filePath = if (status == ExportStatus.Done) "/exports/e1.m4b" else null, sharedUri = null, waitingForEngine = false, waitingForOtherSpeech = false,
)

internal class FakeExports(private val free: Long = 10_000_000_000) : ExportRepository {
    val list = MutableStateFlow<List<AudioExport>>(emptyList())
    override val exports: StateFlow<List<AudioExport>> = list
    override val systemPauseCause = MutableStateFlow<Map<String, SystemPauseCause>>(emptyMap())
    val started = mutableListOf<ExportRequest>()
    val resumed = mutableListOf<String>()

    override suspend fun refresh() = Unit
    val estimated = mutableListOf<ExportRequest>()

    /** An hour with short pauses, an hour and six minutes with natural ones. */
    override suspend fun estimate(request: ExportRequest): ExportEstimate {
        estimated += request
        val ms = 3_600_000L + 360_000 * request.pauses.ordinal
        return ExportEstimate(ms, ms, 0, ms, emptyMap(), emptyList())
    }
    override suspend fun start(request: ExportRequest): AudioExport {
        started += request
        return export(request.documentId, ExportStatus.Running, done = 0).also { list.value = listOf(it) }
    }
    override suspend fun pause(exportId: String) = Unit
    override suspend fun resume(exportId: String) {
        resumed += exportId
    }
    override suspend fun cancel(exportId: String) = Unit
    override suspend fun delete(exportId: String) = Unit
    override suspend fun saveToAudiobooks(exportId: String) = Unit
    override suspend fun freeBytes() = free
    override fun partsBytes(exportId: String) = 0L
}

internal class FakeModels(private val slowPhone: Boolean = false) : VoiceModelRepository {
    private val model = VoiceModelInfo("fast", "engine-a", "Fast", "Test Model v1", "our build", "Invented model", 100_000_000, 110_000_000)
    override val statuses = MutableStateFlow(listOf(ModelStatus(model, ModelInstallState.Installed, inUse = true)))
    override val download = MutableStateFlow<DownloadInfo?>(null)
    override fun refresh() = Unit
    var asks = false
    val started = mutableListOf<Pair<String, DownloadNetwork?>>()
    override fun needsNetworkChoice(modelId: String) = asks
    override fun startDownload(modelId: String, network: DownloadNetwork?) {
        started += modelId to network
    }
    override fun pauseDownload() = Unit
    override fun resumeDownload(modelId: String) = Unit
    override fun cancelDownload(modelId: String) = Unit
    override suspend fun importArchive(uri: String, onRecognized: (VoiceModelInfo) -> Unit) = ModelImport(model, alreadyInstalled = false)
    override fun use(modelId: String) = Unit
    override suspend fun delete(modelId: String) = Unit
    override suspend fun freeBytes() = 10_000_000_000
    override fun spaceNeeded(modelId: String) = 0L
    override fun rtf(modelId: String) = 0.5f
    override fun isSlowPhone() = slowPhone
}

internal class FakeVoices : VoiceRepository {
    override suspend fun listVoices() = listOf(Voice("af_heart", "Heart", VoiceLanguage.EnUs, VoiceGender.Female), Voice("bf_emma", "Emma", VoiceLanguage.EnGb, VoiceGender.Female))
}

internal class FakePlayback(private val settings: FakeSettings = FakeSettings()) : PlaybackController {
    override val state = MutableStateFlow(PlaybackState())
    override val waiting = MutableStateFlow<BookThatWaits?>(null)
    override val notices = MutableSharedFlow<PlaybackNotice>()
    override suspend fun look(documentId: String, document: suspend () -> Document) = false
    override fun listenTo(documentId: String, sentenceId: Int?, document: suspend () -> Document) = Unit
    override fun goBackToWaiting() = Unit
    override fun forgetWaiting() = Unit
    override fun closed() = Unit
    override suspend fun bringBack() = false
    override suspend fun stopFor(documentId: String) = Unit
    override suspend fun readAgain(documentId: String) = Unit
    override fun play() = Unit
    override fun pause() = Unit
    override fun waitForNote() = Unit
    override fun goOnAfterNote() = Unit
    override fun noteOutOfSight() = Unit
    override fun noteInSight() = Unit
    override fun forgetNote() = Unit
    override fun next() = Unit
    override fun previous() = Unit
    override fun goBack() = Unit
    override fun jumpTo(sentenceId: Int) = Unit
    override fun setSpeed(speed: PlaybackSpeed) = Unit
    override fun setVoice(voiceId: String) = Unit
    override fun setReadAloud(readAloud: ReadAloud) = Unit
    override fun setSleepTimer(timer: SleepTimer) = Unit
    override fun setAudioSource(documentId: String, source: AudioSource) {
        settings.setAudioSource(documentId, source)
        state.update { if (it.documentId == documentId) it.copy(source = source) else it }
    }
    override fun retitle(documentId: String, title: String) = Unit
}

internal class FakeSettings : SettingsStore {
    override val settings = MutableStateFlow(AppSettings())
    override fun update(change: (AppSettings) -> AppSettings) {
        settings.value = change(settings.value)
    }
    private val sources = mutableMapOf<String, AudioSource>()
    override fun audioSource(documentId: String) = sources[documentId] ?: AudioSource.Generated
    override fun setAudioSource(documentId: String, source: AudioSource) {
        sources[documentId] = source
    }
    override fun isSlowTipShown(documentId: String) = false
    override fun setSlowTipShown(documentId: String) = Unit
    override fun forgetBook(documentId: String) = Unit
}

internal class FakeExportPlatform : ExportPlatform {
    var workStarts = 0
    var copyFailure: CopyNotSaved? = null
    override fun share(export: AudioExport) = Unit
    override suspend fun copyTo(export: AudioExport, uri: String) = copyFailure?.let { throw it } ?: Unit
    override fun openStorage(requestedBytes: Long?) = Unit
    override fun playSample(voiceId: String) = Unit
    override fun stopSample() = Unit
    override val sampleState = MutableStateFlow(VoiceSampleState())
    override fun runExports() {
        workStarts++
    }
}

internal class FakeAudiobooks : AudiobookRepository {
    /** Files that were deleted behind the app's back. */
    val gone = mutableSetOf<String>()
    override val links = MutableStateFlow<Map<String, AudiobookLink>>(emptyMap())
    override suspend fun inspect(uri: String) = AudiobookFileInfo(null, 0, 0, null, null)
    override suspend fun link(documentId: String, uri: String, kind: AudiobookKind) =
        if (uri in gone) throw LectriceError(ErrorName.FileUnreadable) else AudiobookLink(documentId, uri, kind, AudiobookMode.Sentences, remapped = false, matchedPercent = 100, fileSpeedPercent = 100, durationMs = 1, voiceId = null, displayName = "e1.m4b", sizeBytes = 1, lastModified = 0, linkedAt = 0)
    override suspend fun import(uri: String, fromAnotherApp: Boolean): AudiobookImport = AudiobookImport.Foreign
    override suspend fun unlink(documentId: String) = Unit
    override suspend fun timeline(documentId: String, cleanerVersion: Int): AudiobookTimeline? = null
    override suspend fun canRead(uri: String) = uri !in gone
}
