package app.lectrice.feature.reader

import app.lectrice.core.model.ComputerHelperRepository
import app.lectrice.core.model.DamagedBook
import app.lectrice.core.model.Document
import app.lectrice.core.model.DocumentOverview
import app.lectrice.core.model.DocumentSummary
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.FoundComputer
import app.lectrice.core.model.HelperNotice
import app.lectrice.core.model.HelperState
import app.lectrice.core.model.ImportResult
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.PairResult
import app.lectrice.core.model.PauseStyle
import app.lectrice.core.model.PdfInfo
import app.lectrice.core.model.PdfSource
import app.lectrice.core.model.PrepareController
import app.lectrice.core.model.PrepareRequest
import app.lectrice.core.model.PrepareState
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.StorageUsage
import app.lectrice.core.model.SummaryPage
import app.lectrice.core.model.VoiceAvailability
import app.lectrice.core.model.VoiceSamplePlayer
import app.lectrice.core.model.VoiceSampleState
import app.lectrice.core.model.VoiceState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

internal const val GONE_IMAGE = "fig-gone"

internal class RecordingNavigation : ReaderNavigation {
    val backs = mutableListOf<ReaderMessage?>()
    override fun backToLibrary(message: ReaderMessage?) {
        backs += message
    }
    override fun openModelSetup() = Unit
    override fun openComputerHelper() = Unit
}

internal class FakeLibrary(
    private val document: Document,
    private val failure: ErrorName? = null,
    private val silent: Set<Int> = emptySet(),
    /** Its text is made anew when it is opened. */
    private val isOutdated: Boolean = false,
) : LibraryRepository {
    private val summary = DocumentSummary(document.id, document.title, "invented.pdf", document.pageCount, 6, 0, 0, null)

    /** What the order was asked for with. */
    val orders = mutableListOf<ReadAloud>()

    override suspend fun listRecent(limit: Int, offset: Int) = SummaryPage(listOf(summary), 1, limit, offset)
    override suspend fun describe(source: PdfSource) = PdfInfo("invented.pdf", null)
    override suspend fun importPdf(source: PdfSource, info: PdfInfo) = ImportResult(summary, alreadyInLibrary = false)
    override suspend fun figureImage(documentId: String, imageId: String): ByteArray = if (imageId == GONE_IMAGE) throw LectriceError(ErrorName.ImageNotFound) else byteArrayOf(7)
    override suspend fun getDocument(documentId: String, markOpened: Boolean): Document = failure?.let { throw LectriceError(it) } ?: document
    override suspend fun overview(documentId: String) = DocumentOverview(summary, isOutdated)
    override suspend fun listDamaged() = emptyList<DamagedBook>()
    override suspend fun countWaiting() = 0
    override suspend fun forgetWaiting() = Unit
    override suspend fun playbackOrder(documentId: String, readAloud: ReadAloud): List<Int> {
        orders += readAloud
        return (0 until 6) - silent
    }
    override suspend fun savePosition(documentId: String, sentenceId: Int, listened: Boolean) = Unit
    override suspend fun rename(documentId: String, title: String?) = summary
    override suspend fun removeDocument(documentId: String) = Unit
    override suspend fun restoreDocument(documentId: String) = summary
    override suspend fun purgeRemoved(deleteExportsFor: List<String>) = Unit
    override suspend fun clearDocumentAudio(documentId: String) = 0L
    override suspend fun storageUsage() = StorageUsage(1, 0, 0, 0, 0, 0, 0, emptyList())
    override suspend fun clearAudioCache() = 0L
}

internal class WaitingLibrary(private val document: Document) : LibraryRepository by FakeLibrary(document) {
    val isReady = CompletableDeferred<Unit>()

    override suspend fun getDocument(documentId: String, markOpened: Boolean): Document {
        isReady.await()
        return document
    }
}

internal class FakePrepares : PrepareController {
    val requests = mutableListOf<PrepareRequest>()
    override val states = MutableStateFlow<Map<String, PrepareState>>(emptyMap())
    override fun prepare(request: PrepareRequest) {
        requests += request
    }
    override fun cancel(documentId: String) = Unit
}

internal class FakeHelper : ComputerHelperRepository {
    override val state = MutableStateFlow(HelperState())
    override val notices = MutableSharedFlow<HelperNotice>()
    override val found = MutableStateFlow<List<FoundComputer>>(emptyList())
    override fun startDiscovery() = Unit
    override fun stopDiscovery() = Unit
    override suspend fun pair(address: String, code: String) = PairResult.Unreachable
    override suspend fun setEnabled(enabled: Boolean) = Unit
    override suspend fun forget(peerId: String) = Unit
    override suspend fun rename(peerId: String, label: String?) = Unit
    override fun retry() = Unit
    override fun permissionChanged() = Unit
}

internal class FakeVoice(now: VoiceState = VoiceState.Installed) : VoiceAvailability {
    var retries = 0
    override val state = MutableStateFlow(now)
    override fun retry() {
        retries++
    }
}

internal object NoSamples : VoiceSamplePlayer {
    override val state = MutableStateFlow(VoiceSampleState())
    override fun play(voiceId: String, pauses: PauseStyle?) = Unit
    override fun stop() = Unit
}
