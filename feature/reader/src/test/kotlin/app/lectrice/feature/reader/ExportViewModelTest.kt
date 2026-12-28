package app.lectrice.feature.reader

import app.lectrice.core.model.DownloadNetwork
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.CopyNotSaved
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.ExportSpace
import app.lectrice.core.model.ExportStatus
import app.lectrice.core.model.PauseReason
import app.lectrice.core.model.PauseStyle
import app.lectrice.core.model.SystemPauseCause
import app.lectrice.core.model.PlaybackSpeed
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.TocEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExportViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private var document = inventedDocument()
    private val platform = FakeExportPlatform()
    private val settings = FakeSettings()
    private val playback = FakePlayback(settings)
    private val audiobooks = FakeAudiobooks()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.viewModel(exports: FakeExports, settings: FakeSettings = this@ExportViewModelTest.settings, models: FakeModels = FakeModels()): ExportViewModel {
        val model = ExportViewModel(document, exports, models, FakeVoices(), playback, settings, platform, audiobooks)
        advanceUntilIdle()
        return model
    }

    @Test
    fun `start runs the export in the work service and the page follows its progress`() = runTest(dispatcher) {
        val exports = FakeExports()
        val model = viewModel(exports)
        assertTrue(model.uiState.value.page is ExportPage.Choose)
        assertTrue(model.uiState.value.footer!!.fits)

        model.start()
        advanceUntilIdle()

        assertEquals(1, exports.started.size)
        assertEquals(1, platform.workStarts)
        assertEquals(0, (model.uiState.value.page as ExportPage.Progress).export.percent)

        exports.list.value = listOf(export(document.id, ExportStatus.Running, done = 40))
        advanceUntilIdle()
        assertEquals(40, (model.uiState.value.page as ExportPage.Progress).export.percent)

        exports.list.value = listOf(export(document.id, ExportStatus.Done, done = 100))
        advanceUntilIdle()
        assertTrue(model.uiState.value.page is ExportPage.Done)
    }

    @Test
    fun `an export behind other speech says that it waits, and goes on by itself`() = runTest(dispatcher) {
        val exports = FakeExports()
        val running = export(document.id, ExportStatus.Running, done = 40)
        exports.list.value = listOf(running.copy(waitingForOtherSpeech = true))
        val model = viewModel(exports)
        assertEquals(ProgressKind.WaitingEngine, (model.uiState.value.page as ExportPage.Progress).kind)
        exports.list.value = listOf(running)
        advanceUntilIdle()
        assertEquals(ProgressKind.Running, (model.uiState.value.page as ExportPage.Progress).kind)
    }

    /** Nobody listens, but its model isn't loaded: the other one is made with another. */
    @Test
    fun `an export behind another one says that, whatever their models are`() = runTest(dispatcher) {
        val exports = FakeExports()
        val queued = export(document.id, ExportStatus.Queued, done = 0).copy(waitingForEngine = true)
        val other = export("another book", ExportStatus.Running, done = 40).copy(id = "e0")
        exports.list.value = listOf(queued, other)
        val model = viewModel(exports)
        assertEquals(ProgressKind.WaitingOtherExport, (model.uiState.value.page as ExportPage.Progress).kind)
        exports.list.value = listOf(queued, other.copy(status = ExportStatus.Done))
        advanceUntilIdle()
        assertEquals(ProgressKind.WaitingEngine, (model.uiState.value.page as ExportPage.Progress).kind)
    }

    @Test
    fun `a copy that failed says what became of the file`() = runTest(dispatcher) {
        val exports = FakeExports()
        exports.list.value = listOf(export(document.id, ExportStatus.Done, done = 100))
        val model = viewModel(exports)
        platform.copyFailure = CopyNotSaved(ErrorName.StorageFull, isFileDamaged = true)
        model.saveAs("content://drive/1")
        advanceUntilIdle()
        assertEquals(ExportMessage.CopyNotSaved(ErrorName.StorageFull, isFileDamaged = true), model.uiState.value.message)
    }

    @Test
    fun `an export starts from the listening voice, and its own choice stays with the export`() = runTest(dispatcher) {
        val settings = FakeSettings()
        settings.update { it.copy(voiceId = "bf_emma") }
        val model = viewModel(FakeExports(), settings)
        assertEquals("bf_emma", model.uiState.value.voiceId)

        model.setVoice("af_heart")

        assertEquals("af_heart", model.uiState.value.voiceId)
        assertEquals("bf_emma", settings.settings.value.voiceId)
    }

    @Test
    fun `an export starts at 1x whatever the listening speed, and takes every step`() = runTest(dispatcher) {
        val settings = FakeSettings()
        settings.update { it.copy(speed = PlaybackSpeed.fromPercent(150)) }
        val exports = FakeExports()
        val model = viewModel(exports, settings)
        assertEquals(PlaybackSpeed.X1, model.uiState.value.speed)

        model.setSpeed(PlaybackSpeed.fromPercent(110))
        advanceUntilIdle()
        model.start()
        advanceUntilIdle()

        assertEquals(110, exports.started.single().speed.percent)
        assertEquals(150, settings.settings.value.speed.percent)
    }

    @Test
    fun `a finished export says what it was made with, not what the page has picked`() = runTest(dispatcher) {
        val exports = FakeExports()
        exports.list.value = listOf(export(document.id, ExportStatus.Done, done = 100).copy(voiceId = "bf_emma", speed = PlaybackSpeed.fromPercent(110)))

        val model = viewModel(exports)

        assertEquals("af_heart" to PlaybackSpeed.X1, model.uiState.value.run { voiceId to speed })
        val made = (model.uiState.value.page as ExportPage.Done).made
        assertTrue(made, made.startsWith("Emma") && made.endsWith("1.1×"))
    }

    @Test
    fun `a listening voice the model lacks exports in Heart and stays saved`() = runTest(dispatcher) {
        val settings = FakeSettings()
        settings.update { it.copy(voiceId = "af_gone") }
        assertEquals("af_heart", viewModel(FakeExports(), settings).uiState.value.voiceId)
        assertEquals("af_gone", settings.settings.value.voiceId)
    }

    @Test
    fun `an export that doesn't fit is not started`() = runTest(dispatcher) {
        val exports = FakeExports(free = 1_000_000)
        val model = viewModel(exports)
        assertFalse(model.uiState.value.footer!!.fits)

        model.start()
        advanceUntilIdle()

        assertTrue(exports.started.isEmpty())
        assertEquals(0, platform.workStarts)
    }

    @Test
    fun `listening from the file closes the open page once, not the one opened next`() = runTest(dispatcher) {
        val exports = FakeExports()
        exports.list.value = listOf(export(document.id, ExportStatus.Done, done = 100))
        val model = viewModel(exports)
        val closed = mutableListOf<ExportClose>()
        val page = launch { model.closeRequests.collect(closed::add) }
        advanceUntilIdle()

        model.listenFromFile()
        advanceUntilIdle()
        assertEquals(listOf(ExportClose.ListensToFile), closed)
        page.cancel()

        val nextPage = launch { model.closeRequests.collect(closed::add) }
        advanceUntilIdle()
        assertEquals("the page opened next stays", 1, closed.size)
        nextPage.cancel()
    }

    private val savedExport = export(document.id, ExportStatus.Done, done = 100).copy(filePath = null, sharedUri = SHARED_URI)

    @Test
    fun `a saved audiobook that was deleted is not called saved, when the page opens and when it is opened again`() = runTest(dispatcher) {
        val exports = FakeExports()
        exports.list.value = listOf(savedExport)
        val model = viewModel(exports)
        val done = { model.uiState.value.page as ExportPage.Done }
        assertEquals(true to false, done().saved to done().isFileGone)

        audiobooks.gone += SHARED_URI
        model.pageOpened()
        advanceUntilIdle()
        assertTrue(done().isFileGone)
        assertTrue("another page of the same book", (viewModel(exports).uiState.value.page as ExportPage.Done).isFileGone)
    }

    @Test
    fun `listening from a file that was deleted just now says so and leaves the source as it is`() = runTest(dispatcher) {
        val exports = FakeExports()
        exports.list.value = listOf(savedExport)
        val model = viewModel(exports)
        audiobooks.gone += SHARED_URI

        model.listenFromFile()
        advanceUntilIdle()

        assertTrue((model.uiState.value.page as ExportPage.Done).isFileGone)
        assertEquals(null to AudioSource.Generated, model.uiState.value.message to playback.state.value.source)
    }

    @Test
    fun `a book that plays from the deleted file can go on in the phone's own voice`() = runTest(dispatcher) {
        val exports = FakeExports()
        exports.list.value = listOf(savedExport)
        playback.state.value = PlaybackState(documentId = document.id, currentSentenceId = 3, source = AudioSource.Audiobook, audiobookMissing = true)
        audiobooks.gone += SHARED_URI
        val model = viewModel(exports)
        val closed = mutableListOf<ExportClose>()
        val page = launch { model.closeRequests.collect(closed::add) }
        advanceUntilIdle()

        model.usePhoneVoice()
        advanceUntilIdle()

        assertEquals(listOf(AudioSource.Generated, 3, listOf(ExportClose.UsesPhoneVoice)), listOf(playback.state.value.source, playback.state.value.currentSentenceId, closed))
        page.cancel()
    }

    /** Another book, heard from its audiobook or not, near its end. */
    private fun another(source: AudioSource) = PlaybackState(documentId = "another", currentSentenceId = 5, status = PlaybackStatus.Playing, wasPlayed = true, source = source)

    @Test
    fun `the page speaks of the sound of its own book and changes only that, whichever book is heard`() = runTest(dispatcher) {
        val exports = FakeExports()
        exports.list.value = listOf(savedExport)
        playback.state.value = another(AudioSource.Audiobook)
        val model = viewModel(exports)
        assertFalse(model.uiState.value.isListeningFromFile)

        playback.state.value = another(AudioSource.Generated)
        model.listenFromFile()
        advanceUntilIdle()
        assertEquals(AudioSource.Audiobook to another(AudioSource.Generated), settings.audioSource(document.id) to playback.state.value)
        assertTrue(model.uiState.value.isListeningFromFile)

        playback.state.value = another(AudioSource.Audiobook)
        model.usePhoneVoice()
        advanceUntilIdle()
        assertEquals(AudioSource.Generated to another(AudioSource.Audiobook), settings.audioSource(document.id) to playback.state.value)
        assertFalse(model.uiState.value.isListeningFromFile)

        settings.setAudioSource(document.id, AudioSource.Audiobook)
        model.pageOpened()
        assertTrue("it was chosen elsewhere since", model.uiState.value.isListeningFromFile)
    }

    @Test
    fun `a part begins at the book's own place, not at the sentence of another book`() = runTest(dispatcher) {
        document = document.copy(toc = listOf(TocEntry(0, "1. First", 1, 0, 1), TocEntry(1, "2. Second", 1, 2, 2), TocEntry(2, "3. Third", 1, 4, 3)), lastSentenceId = 2)
        playback.state.value = another(AudioSource.Generated)
        val model = viewModel(FakeExports())
        model.openPart()
        assertEquals(1, model.uiState.value.rangeFrom)

        playback.state.value = another(AudioSource.Generated).copy(documentId = document.id)
        model.openPart()
        assertEquals("the heard one goes from where it is read", 2, model.uiState.value.rangeFrom)
    }

    @Test
    fun `resuming a paused export runs the work service again`() = runTest(dispatcher) {
        val exports = FakeExports()
        exports.list.value = listOf(export(document.id, ExportStatus.Paused, done = 30).copy(pausedBy = PauseReason.User))
        val model = viewModel(exports)
        assertEquals(ProgressKind.PausedByUser, (model.uiState.value.page as ExportPage.Progress).kind)

        model.resume()
        advanceUntilIdle()

        assertEquals(listOf("e1"), exports.resumed)
        assertEquals(1, platform.workStarts)
    }

    @Test
    fun `a voice model is downloaded over mobile data only after a yes`() = runTest(dispatcher) {
        val models = FakeModels()
        val model = viewModel(FakeExports(), models = models)
        model.downloadModel("fast")
        assertEquals(listOf<Pair<String, DownloadNetwork?>>("fast" to null), models.started)

        models.started.clear()
        models.asks = true
        model.downloadModel("fast")
        model.dismissMobileData()
        model.downloadModel("fast")
        assertEquals(MobileDataQuestion("fast", "Fast · Test Model v1", 100_000_000), model.uiState.value.askMobileData)
        assertEquals(0, models.started.size)

        model.confirmMobileData(DownloadNetwork.WifiOnly)
        assertEquals(listOf<Pair<String, DownloadNetwork?>>("fast" to DownloadNetwork.WifiOnly), models.started)
        assertNull(model.uiState.value.askMobileData)
    }

    @Test
    fun `an export and its size take the pauses of the settings, also when they change while the page is open`() = runTest(dispatcher) {
        settings.update { it.copy(pauses = PauseStyle.Short) }
        val exports = FakeExports(free = 2 * ExportSpace.finalBytes(3_700.0) + ExportSpace.MIN_MARGIN_BYTES)
        val model = viewModel(exports)
        val shown = { model.uiState.value.run { listOf(pauses, footer!!.summary, footer.fits) } }
        assertEquals(listOf(PauseStyle.Short, "about 1 h · about 30 MB", true), shown())

        settings.update { it.copy(pauses = PauseStyle.Long) }
        advanceUntilIdle()
        assertEquals("the longer one has no room", listOf(PauseStyle.Long, "about 1 h 12 min · about 36 MB", false), shown())

        settings.update { it.copy(pauses = PauseStyle.Short) }
        advanceUntilIdle()
        model.start()
        advanceUntilIdle()
        assertEquals(PauseStyle.Short, exports.started.single().pauses)
    }

    @Test
    fun `other pauses ask nothing of the voice while an export runs`() = runTest(dispatcher) {
        val exports = FakeExports()
        exports.list.value = listOf(export(document.id, ExportStatus.Running, done = 40))
        val model = viewModel(exports)
        exports.estimated.clear()

        settings.update { it.copy(pauses = PauseStyle.Long) }
        advanceUntilIdle()

        assertTrue(exports.estimated.isEmpty())
        assertTrue(model.uiState.value.page is ExportPage.Progress)
    }

    @Test
    fun `a file that was begun already goes on with its own pauses, so none are promised`() = runTest(dispatcher) {
        val exports = FakeExports()
        val begun = export(document.id, ExportStatus.Paused, done = 30).copy(id = "e0", pausedBy = PauseReason.User)
        exports.list.value = listOf(export(document.id, ExportStatus.Done, done = 100).copy(voiceId = "bf_emma"), begun)
        val model = viewModel(exports)
        val isBegun = { model.uiState.value.goesOnWithFile }
        model.makeAnother()
        advanceUntilIdle()
        assertTrue(isBegun())

        model.setSpeed(PlaybackSpeed.fromPercent(150))
        advanceUntilIdle()
        assertFalse("another speed is another file", isBegun())

        model.setSpeed(PlaybackSpeed.X1)
        exports.list.value = listOf(exports.list.value.first(), begun.copy(range = 0..3))
        advanceUntilIdle()
        assertFalse("a part of the book is, too", isBegun())
    }

    @Test
    fun `a pause says why`() = runTest(dispatcher) {
        fun kind(pausedBy: PauseReason, error: ErrorName? = null, cause: SystemPauseCause? = null, assembling: Boolean = false): ProgressKind {
            val exports = FakeExports()
            exports.list.value = listOf(export(document.id, ExportStatus.Paused, done = 30).copy(pausedBy = pausedBy, error = error, assembling = assembling))
            exports.systemPauseCause.value = listOfNotNull(cause?.let { "e1" to it }).toMap()
            return (viewModel(exports).uiState.value.page as ExportPage.Progress).kind
        }
        assertEquals(ProgressKind.PausedByUser, kind(PauseReason.User))
        assertEquals("he paused it while it waited for the voice", ProgressKind.PausedByUser, kind(PauseReason.User, ErrorName.SpeechEngineUnavailable))
        assertEquals(ProgressKind.PausedUnreadable, kind(PauseReason.User, ErrorName.SpeechSynthesisFailed))
        assertEquals(ProgressKind.PausedNoVoice, kind(PauseReason.EngineSwitch, ErrorName.SpeechEngineUnavailable))
        assertEquals(ProgressKind.PausedNoVoice, kind(PauseReason.System, cause = SystemPauseCause.NoVoice))
        assertEquals(ProgressKind.PausedHeat, kind(PauseReason.System, cause = SystemPauseCause.Heat))
        assertEquals(ProgressKind.PausedBattery, kind(PauseReason.System, cause = SystemPauseCause.Battery))
        assertEquals(ProgressKind.PausedTimeLimit, kind(PauseReason.System, cause = SystemPauseCause.TimeLimit))
        assertEquals("the app was closed", ProgressKind.PausedTimeLimit, kind(PauseReason.System))
        assertEquals(ProgressKind.OutOfSpaceParts, kind(PauseReason.StorageFull, ErrorName.StorageFull))
        assertEquals(ProgressKind.OutOfSpaceAssemble, kind(PauseReason.StorageFull, ErrorName.StorageFull, assembling = true))
    }

    @Test
    fun `an export whose voice can't be loaded says so`() = runTest(dispatcher) {
        val exports = FakeExports()
        exports.list.value = listOf(export(document.id, ExportStatus.Paused, done = 30).copy(pausedBy = PauseReason.System))
        exports.systemPauseCause.value = mapOf("e1" to SystemPauseCause.NoVoice)

        assertEquals(ProgressKind.PausedNoVoice, (viewModel(exports).uiState.value.page as ExportPage.Progress).kind)
    }
}

private const val SHARED_URI = "content://media/external/audio/media/7"
