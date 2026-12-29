package app.lectrice.feature.settings

import app.lectrice.core.model.AppSettings
import app.lectrice.core.model.AudioExport
import app.lectrice.core.model.DocumentSummary
import app.lectrice.core.model.DocumentUsage
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.ExportRepository
import app.lectrice.core.model.ExportStatus
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.ModelStatus
import app.lectrice.core.model.PauseReason
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.PlaybackSpeed
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.RemovalController
import app.lectrice.core.model.SettingsStore
import app.lectrice.core.model.StorageUsage
import app.lectrice.core.model.SummaryPage
import app.lectrice.core.model.SystemPauseCause
import app.lectrice.core.model.VoiceModelRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.lang.reflect.Proxy

@OptIn(ExperimentalCoroutinesApi::class)
class StorageViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val player = MutableStateFlow(PlaybackState())
    private val playback = object : PlaybackController by unused() {
        override val state = player
        override suspend fun stopFor(documentId: String) = Unit
    }

    /** As in the core: a removed book isn't listed any more, and a purge deletes all that are removed. */
    private val library = object : LibraryRepository by unused() {
        val books = mutableListOf("kite", "lamp")
        val removed = mutableSetOf<String>()

        private fun listed() = books.filter { it !in removed }
        override suspend fun listRecent(limit: Int, offset: Int) = SummaryPage(listed().map(::summary), listed().size, limit, offset)
        override suspend fun storageUsage() = StorageUsage(listed().size, 0, 0, 0, 0, 0, 0, listed().map { DocumentUsage(it, 1_000, 1_000) })
        override suspend fun removeDocument(documentId: String) {
            removed += documentId
        }
        override suspend fun restoreDocument(documentId: String): DocumentSummary {
            removed -= documentId
            return summary(documentId)
        }
        override suspend fun purgeRemoved(deleteExportsFor: List<String>) {
            books -= removed
            removed.clear()
        }
    }
    private val exports = object : ExportRepository by unused() {
        override val exports = MutableStateFlow<List<AudioExport>>(emptyList())
        override val systemPauseCause = MutableStateFlow<Map<String, SystemPauseCause>>(emptyMap())
        override suspend fun refresh() = Unit
        override fun partsBytes(exportId: String) = 0L
    }
    private val models = object : VoiceModelRepository by unused() {
        override val statuses = MutableStateFlow<List<ModelStatus>>(emptyList())
    }
    private val settings = object : SettingsStore by unused() {
        override val settings = MutableStateFlow(AppSettings())
        override fun update(change: (AppSettings) -> AppSettings) = Unit
        override fun forgetBook(documentId: String) = Unit
    }

    private fun TestScope.removal() = RemovalController(library, playback, settings, backgroundScope)

    private fun storage(removal: RemovalController) = StorageViewModel(library, exports, unused(), models, removal, playback, unused(), unused(), requestedBytes = null)

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `the question knows whose voice a removal stops`() = runTest(dispatcher) {
        val model = storage(removal())
        val plays = PlaybackState(documentId = "a", status = PlaybackStatus.Playing, wasPlayed = true)
        val rests = plays.copy(status = PlaybackStatus.Paused)
        for ((state, listenedTo) in listOf(plays to "a", rests to null, rests.copy(isWaiting = true) to "a", plays.copy(documentId = "b") to "b", PlaybackState() to null)) {
            player.value = state
            advanceUntilIdle()
            assertEquals("$state", listenedTo, model.uiState.value.listenedToId)
        }
    }

    @Test
    fun `the row of an export says how it stands, as its page does`() = runTest(dispatcher) {
        val running = export("kite", ExportStatus.Running).copy(sentencesDone = 42, sentencesTotal = 100)
        fun paused(by: PauseReason, error: ErrorName? = null) = running.copy(status = ExportStatus.Paused, pausedBy = by, error = error)
        val states = listOf(
            "Exporting" to running,
            "Waiting" to running.copy(waitingForOtherSpeech = true),
            "Waiting" to running.copy(status = ExportStatus.Queued, waitingForEngine = true),
            "Paused" to paused(PauseReason.User),
            "Paused" to paused(PauseReason.System),
            "Paused" to paused(PauseReason.StorageFull, ErrorName.StorageFull),
            "Waiting for the voice" to paused(PauseReason.EngineSwitch, ErrorName.SpeechEngineUnavailable),
        )
        for ((words, export) in states) {
            exports.exports.value = listOf(export)
            val model = storage(removal())
            runCurrent()
            assertEquals("$words · 42\u00A0% · 0 B so far", model.uiState.value.exports.single().meta)
        }
        exports.exports.value = listOf(paused(PauseReason.System))
        exports.systemPauseCause.value = mapOf(running.id to SystemPauseCause.NoVoice)
        val model = storage(removal())
        runCurrent()
        assertEquals("Waiting for the voice · 42\u00A0% · 0 B so far", model.uiState.value.exports.single().meta)
    }

    @Test
    fun `a book that is removed here is deleted at once`() = runTest(dispatcher) {
        val model = storage(removal())
        runCurrent()
        model.removeBook("lamp")
        runCurrent()
        assertEquals(listOf("kite") to listOf("kite"), library.books to model.uiState.value.books.map { it.documentId })
    }

    @Test
    fun `a book that was removed in the library a moment ago keeps its way back`() = runTest(dispatcher) {
        val removal = removal()
        removal.remove("kite", "The Kite", deleteExports = false)
        val model = storage(removal)
        advanceTimeBy(RemovalController.UNDO_WINDOW_MS - 1_000)
        model.removeBook("lamp")
        runCurrent()
        assertEquals("gone from the page", emptyList<String>(), model.uiState.value.books.map { it.documentId })
        removal.undo()
        runCurrent()
        assertEquals("the one is back, the other deleted", listOf("kite") to emptySet<String>(), library.books to library.removed)
    }

    @Test
    fun `the question knows of an export that ends with its book`() = runTest(dispatcher) {
        exports.exports.value = listOf(export("kite", ExportStatus.Done), export("lamp", ExportStatus.Paused))
        val model = storage(removal())
        runCurrent()
        assertEquals(mapOf("kite" to false, "lamp" to true), model.uiState.value.books.associate { it.documentId to it.hasRunningExport })
    }
}

private fun summary(id: String) = DocumentSummary(id, "The $id", "$id.pdf", 1, 1, 0, 0, null)

private fun export(documentId: String, status: ExportStatus) = AudioExport(
    id = "of $documentId", documentId, voiceId = "af_heart", PlaybackSpeed.X1, engineId = "fast", range = null, rangeLabel = null, title = documentId, status, pausedBy = null, assembling = false, error = null,
    sentencesDone = 1, sentencesTotal = 2, partsDone = 0, partsTotal = 1, secondsLeft = null, fileBytes = null, filePath = null, sharedUri = null, waitingForEngine = false, waitingForOtherSpeech = false,
)

/** Every call fails: the fakes override only what the test uses. */
private inline fun <reified T : Any> unused(): T =
    T::class.java.cast(Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> error("not used: ${method.name}") })!!
