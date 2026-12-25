package app.lectrice.feature.reader

import androidx.lifecycle.ViewModelStore
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.Bookmark
import app.lectrice.core.model.BookmarkState
import app.lectrice.core.model.ComputerHelperRepository
import app.lectrice.core.model.Document
import app.lectrice.core.model.DamagedBook
import app.lectrice.core.model.DocumentOverview
import app.lectrice.core.model.DocumentSummary
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.FoundComputer
import app.lectrice.core.model.HelperLink
import app.lectrice.core.model.HelperNotice
import app.lectrice.core.model.HelperState
import app.lectrice.core.model.ImportResult
import app.lectrice.core.model.JumpHistory
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.PairResult
import app.lectrice.core.model.PageSize
import app.lectrice.core.model.PdfInfo
import app.lectrice.core.model.PdfSource
import app.lectrice.core.model.PlaybackSpeed
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.PrepareController
import app.lectrice.core.model.PrepareRequest
import app.lectrice.core.model.PrepareScope
import app.lectrice.core.model.PrepareState
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.SearchMatch
import app.lectrice.core.model.StorageUsage
import app.lectrice.core.model.SummaryPage
import app.lectrice.core.model.TocEntry
import app.lectrice.core.model.UnsavedNotes
import app.lectrice.core.model.VoiceAvailability
import app.lectrice.core.model.VoiceSamplePlayer
import app.lectrice.core.model.VoiceSampleState
import app.lectrice.core.model.VoiceState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.coroutines.CoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    /** Invented: chapter 1 holds sentences 0–3, chapter 2 sentences 4–5. */
    private val document = inventedDocument().copy(toc = listOf(TocEntry(0, "1. First", 1, 0, 1), TocEntry(1, "2. Second", 1, 4, 3)))
    private val playback = OpeningPlayback()
    private val navigation = RecordingNavigation()
    private val prepares = FakePrepares()
    private var left = 0

    /** Outlives every reader. */
    private val appScope = CoroutineScope(dispatcher)
    private val placeProblem = MutableStateFlow<ErrorName?>(null)

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.viewModel(library: LibraryRepository = FakeLibrary(document), slowPhone: Boolean = true, helper: FakeHelper = FakeHelper(), bookmarks: FakeBookmarks = FakeBookmarks(), search: FakeSearch = FakeSearch(), pages: FakePages = FakePages(), notesFile: FakeNotesFile = FakeNotesFile(), computation: CoroutineDispatcher = dispatcher, playOnOpen: Boolean = false): ReaderViewModel {
        val model = ReaderViewModel(
            document.id, playOnOpen, library, playback, FakeSettings(), FakeVoices(), NoSamples, ReadyVoice, FakeModels(slowPhone), navigation,
            PreparePresenter(document.id, prepares, FakeModels(slowPhone), helper) { 0L },
            AudiobookSourcePresenter(document.id, FakeAudiobooks(), playback),
            helper,
            bookmarks,
            search,
            pages,
            UnsavedNotes(bookmarks, notesFile, appScope, dispatcher) { left++ },
            appScope,
            placeProblem,
            clockMs = { 0L },
            computation = computation,
        )
        advanceUntilIdle()
        return model
    }

    @Test
    fun `opening shows the book and hands it to the player at its start`() = runTest(dispatcher) {
        val model = viewModel()

        assertTrue(model.uiState.value.content is ReaderContent.Ready)
        assertEquals(document.id to 0, playback.opened)
    }

    /** The player holds the book before until this one is loaded, for a minute when it is updated first. */
    @Test
    fun `Play while the book loads is for this book, as soon as it is there`() = runTest(dispatcher) {
        playback.state.value = PlaybackState(documentId = "before", currentSentenceId = 2)
        val library = WaitingLibrary(document)
        val model = viewModel(library)

        model.playPause()
        advanceUntilIdle()
        assertEquals(0 to 0, playback.toggles to playback.plays)

        library.isReady.complete(Unit)
        advanceUntilIdle()
        assertEquals(document.id to 0, playback.opened)
        assertEquals(1, playback.plays)
        model.playPause()
        assertEquals("from then on it is the usual button", 1, playback.toggles)
    }

    @Test
    fun `a second press while the book loads takes it back`() = runTest(dispatcher) {
        val library = WaitingLibrary(document)
        val model = viewModel(library)

        model.playPause()
        assertTrue("the button shows that it waits", model.uiState.value.playsWhenLoaded)
        model.playPause()
        assertFalse(model.uiState.value.playsWhenLoaded)
        library.isReady.complete(Unit)
        advanceUntilIdle()

        assertEquals(document.id to 0, playback.opened)
        assertEquals(0 to 0, playback.toggles to playback.plays)
    }

    @Test
    fun `a book opened with Play plays once it is there, also when the player has it already`() = runTest(dispatcher) {
        assertFalse(viewModel(playOnOpen = true).uiState.value.playsWhenLoaded)
        assertEquals(document.id to 1, playback.opened?.first to playback.plays)

        viewModel(playOnOpen = true)
        assertEquals(2, playback.plays)
    }

    @Test
    fun `the button takes back that a book was opened with Play`() = runTest(dispatcher) {
        for (held in listOf("before", document.id)) {
            playback.state.value = PlaybackState(documentId = held, currentSentenceId = 0)
            val library = WaitingLibrary(document)
            val model = viewModel(library, playOnOpen = true)
            assertTrue(model.uiState.value.playsWhenLoaded)

            model.playPause()
            library.isReady.complete(Unit)
            advanceUntilIdle()

            assertEquals("the player had: $held", 0 to 0, playback.toggles to playback.plays)
        }
    }

    @Test
    fun `a book that was left while it loads doesn't start`() = runTest(dispatcher) {
        val library = WaitingLibrary(document)
        val model = viewModel(library)

        model.playPause()
        ViewModelStore().apply { put("reader", model) }.clear()
        library.isReady.complete(Unit)
        advanceUntilIdle()

        assertEquals(null to 0, playback.opened to playback.plays)
    }

    /** The text is there, and the player still loads the book it was given. */
    @Test
    fun `a book that was left just before the player has it doesn't start`() = runTest(dispatcher) {
        playback.isSlow = true
        val model = viewModel()

        model.playPause()
        ViewModelStore().apply { put("reader", model) }.clear()
        playback.state.value = PlaybackState(documentId = document.id, currentSentenceId = 0)
        advanceUntilIdle()

        assertEquals(0 to 0, playback.toggles to playback.plays)
    }

    @Test
    fun `a book that can't be opened doesn't start the one before`() = runTest(dispatcher) {
        playback.state.value = PlaybackState(documentId = "before", currentSentenceId = 2)
        val model = viewModel(FakeLibrary(document, failure = ErrorName.Internal))

        model.playPause()
        advanceUntilIdle()

        assertEquals(0 to 0, playback.toggles to playback.plays)
    }

    @Test
    fun `moving in the text doesn't move the book before`() = runTest(dispatcher) {
        playback.state.value = PlaybackState(documentId = "before", currentSentenceId = 2)
        playback.isSlow = true
        val model = viewModel()
        assertTrue(model.uiState.value.content is ReaderContent.Ready)

        model.playFrom(3)
        model.next()
        model.previous()
        model.goBack()

        assertEquals(listOf(null, 0, 0, 0), listOf(playback.jumpedTo, playback.steps, playback.backs, playback.plays))
    }

    @Test
    fun `the voice list names the model in use`() = runTest(dispatcher) {
        assertEquals("Fast · Test Model v1", viewModel().uiState.value.voiceModel)
    }

    @Test
    fun `a book that is gone sends the reader back to the library with the reason`() = runTest(dispatcher) {
        viewModel(library = FakeLibrary(document, failure = ErrorName.DocumentNotFound))

        assertEquals(listOf<ReaderMessage?>(ReaderMessage.BookGone), navigation.backs)
    }

    @Test
    fun `a book with damaged data says so in the library, where its PDF is added again`() = runTest(dispatcher) {
        viewModel(library = FakeLibrary(document, failure = ErrorName.DocumentDamaged))

        assertEquals(listOf<ReaderMessage?>(ReaderMessage.BookDamaged), navigation.backs)
    }

    @Test
    fun `this chapter is prepared up to the next chapter on a slow phone`() = runTest(dispatcher) {
        val model = viewModel()
        assertEquals(PrepareSummary.Off, model.uiState.value.prepare?.summary)

        model.prepare(PrepareScope.ThisChapter)
        advanceUntilIdle()

        val request = prepares.requests.single()
        assertEquals(0 to 3, request.fromSentence to request.toSentence)
        assertEquals("Ch. 1", request.upToLabel)
        assertEquals(ReaderMessage.PrepareQueued, model.uiState.value.message)
    }

    @Test
    fun `a fast phone without a computer has no Prepare row`() = runTest(dispatcher) {
        assertNull(viewModel(slowPhone = false).uiState.value.prepare)
    }

    /** The tip about a slow phone offers it by what the phone does right now, whatever it was measured at before. */
    @Test
    fun `what was asked for is shown on every phone`() = runTest(dispatcher) {
        val model = viewModel(slowPhone = false)
        prepares.states.value = mapOf(document.id to PrepareState.WaitingForCharger)
        advanceUntilIdle()
        assertEquals(PrepareSummary.WaitsForCharger, model.uiState.value.prepare?.summary)
    }

    @Test
    fun `a chapter that waits for the voice, or was stopped, says so`() = runTest(dispatcher) {
        val model = viewModel()
        for ((state, summary) in listOf(PrepareState.WaitingForVoice to PrepareSummary.WaitsForVoice, PrepareState.Stopped to PrepareSummary.Stopped)) {
            prepares.states.value = mapOf(document.id to state)
            advanceUntilIdle()
            assertEquals(summary, model.uiState.value.prepare?.summary)
        }
    }

    @Test
    fun `listening from a file that isn't linked sentence by sentence is refused with a message`() = runTest(dispatcher) {
        val model = viewModel()

        model.setAudioSource(AudioSource.Audiobook)

        assertEquals(ReaderMessage.AudiobookFailed(ErrorName.AudiobookNotLectrice), model.uiState.value.message)
        assertNull(playback.source)
    }

    @Test
    fun `a figure's file comes from the library and a missing one gives nothing`() = runTest(dispatcher) {
        val model = viewModel()

        assertEquals(listOf<Byte>(7), model.figureBytes("fig-1")?.toList())
        assertNull(model.figureBytes(GONE_IMAGE))
    }

    @Test
    fun `the footnote switch keeps the view on the current sentence`() = runTest(dispatcher) {
        val model = viewModel()
        val before = model.uiState.value.followRequest

        model.setReadFootnotes(true)

        assertEquals(before + 1, model.uiState.value.followRequest)
    }

    @Test
    fun `after a jump the way back shows its page for ten seconds and stays reachable`() = runTest(dispatcher) {
        val model = viewModel()
        assertNull(model.uiState.value.back)

        val jumped = PlaybackState(documentId = document.id, currentSentenceId = 0, jumps = JumpHistory(backTo = 4, arrival = 1))
        playback.state.value = jumped
        advanceTimeBy(1)
        assertEquals("sentence 4 is on page 3", BackUi("3", isOffered = true), model.uiState.value.back)

        advanceTimeBy(10_001)
        assertEquals(BackUi("3", isOffered = false), model.uiState.value.back)

        val follows = model.uiState.value.followRequest
        model.goBack()
        assertEquals(1 to follows + 1, playback.backs to model.uiState.value.followRequest)
        playback.state.value = jumped.copy(jumps = JumpHistory(arrival = 1))
        advanceTimeBy(1)
        assertNull("settled", model.uiState.value.back)
    }

    @Test
    fun `the button marks the current sentence, and holding one marks that`() = runTest(dispatcher) {
        val bookmarks = FakeBookmarks()
        val model = viewModel(bookmarks = bookmarks)
        assertEquals(BookmarkState.Empty, model.uiState.value.bookmark)

        model.pressBookmark()
        model.pressBookmark(3)
        advanceTimeBy(500)
        assertEquals(setOf(0, 3), bookmarks.stored.keys)
        assertEquals(BookmarkState.Saved to mapOf(0 to mapOf(0 to BookmarkState.Saved), 1 to mapOf(3 to BookmarkState.Saved)), model.uiState.value.bookmark to model.uiState.value.marks)
        assertEquals(listOf("1", "2"), model.uiState.value.bookmarks.map { it.pageLabel })
    }

    @Test
    fun `reading waits for a note and is told when it is written, and the book's search finds it`() = runTest(dispatcher) {
        val search = FakeSearch(total = 1)
        val bookmarks = FakeBookmarks(Bookmark(3, 1, null))
        val model = viewModel(bookmarks = bookmarks, search = search)
        model.find("lamp")
        advanceUntilIdle()
        model.pressBookmark(3)
        model.writingNote()
        advanceTimeBy(1)
        assertEquals(NoteUi(3, "2", model.uiState.value.note!!.firstWords, null, isWriting = true, maxChars = 1_000, problem = null, opening = 1), model.uiState.value.note)
        assertEquals(listOf("wait"), playback.noted)

        search.notes = listOf(SearchMatch(3, 2, "Ask about the ", "lamp", ""))
        model.writeNote("Ask about the lamp")
        model.closeNote()
        advanceTimeBy(500)
        assertNull(model.uiState.value.note)
        assertEquals(listOf("wait", "go on"), playback.noted)
        assertEquals(BookmarkState.Noted, model.uiState.value.marks[1]?.get(3))
        assertEquals("found without typing again", listOf(3), model.uiState.value.find.notes.map { it.sentenceId })
    }

    @Test
    fun `an app out of sight saves what is typed and tells the player, only while a note is open`() = runTest(dispatcher) {
        val bookmarks = FakeBookmarks(Bookmark(3, 1, null))
        val model = viewModel(bookmarks = bookmarks)
        model.noteOutOfSight()
        assertEquals(emptyList<String>(), playback.noted)
        model.openNote(3)
        model.writeNote("Ask")
        model.noteOutOfSight()
        advanceTimeBy(500)
        assertEquals("Ask" to listOf("out of sight"), bookmarks.stored[3]?.note to playback.noted)
        assertEquals("it is still open", "Ask", model.keptNote()?.text)
        model.noteInSight()
        assertEquals(listOf("out of sight", "in sight"), playback.noted)
    }

    @Test
    fun `a reader that goes away with an open note hands it on, and the book stays paused`() = runTest(dispatcher) {
        val bookmarks = FakeBookmarks(Bookmark(3, 1, null))
        val model = viewModel(bookmarks = bookmarks)
        model.openNote(3)
        model.writeNote("Ask")
        ViewModelStore().apply { put("reader", model) }.clear()
        advanceUntilIdle()
        assertEquals("Ask" to listOf("forget"), bookmarks.stored[3]?.note to playback.noted)
    }

    @Test
    fun `a note that was left unsaved opens again with its book`() = runTest(dispatcher) {
        val bookmarks = FakeBookmarks(Bookmark(3, 1, null)).apply { writeFailure = ErrorName.StorageFull }
        val file = FakeNotesFile()
        val first = viewModel(bookmarks = bookmarks, notesFile = file)
        first.openNote(3)
        first.writeNote("Ask")
        ViewModelStore().apply { put("reader", first) }.clear()
        advanceUntilIdle()
        assertEquals("the library is told", 1, left)

        val model = viewModel(bookmarks = bookmarks, notesFile = file)
        assertEquals(3 to ErrorName.StorageFull, model.uiState.value.note?.run { sentenceId to problem })
        assertEquals("Ask", model.keptNote()?.text)
    }

    @Test
    fun `words are found in chapters and text, and the search outlives the sheet`() = runTest(dispatcher) {
        val model = viewModel(search = FakeSearch(total = 2))
        model.find("second")
        advanceUntilIdle()
        val find = model.uiState.value.find
        assertEquals(listOf("Second"), find.chapters.map { it.matched })
        assertEquals(2 to 2, find.total to find.places.size)
        assertEquals("second", find.foldedQuery)
    }

    @Test
    fun `chapter titles are searched off the main thread, once for each query`() = runTest(dispatcher) {
        var searches = 0
        val elsewhere = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                searches++
                dispatcher.dispatch(context, block)
            }
        }
        val model = viewModel(search = FakeSearch(total = 2), computation = elsewhere)
        val before = searches
        model.find("second")
        advanceUntilIdle()
        assertEquals(1, searches - before)
        assertEquals(1 to 2, model.uiState.value.find.chapters.size to model.uiState.value.find.total)
        model.find("")
        advanceUntilIdle()
        assertEquals(FindUi(), model.uiState.value.find)
    }

    @Test
    fun `a place that isn't read aloud is shown itself, and the reading goes to the next that is`() = runTest(dispatcher) {
        val model = viewModel(library = FakeLibrary(document, silent = setOf(2)))
        val follows = model.uiState.value.followRequest

        model.goToPlace(2)
        assertEquals(3 to LookAt(1, 2), playback.jumpedTo to model.uiState.value.lookAt)
        assertEquals("the view doesn't follow the reading place", follows, model.uiState.value.followRequest)

        model.looked()
        model.goToPlace(4)
        assertEquals(4 to null, playback.jumpedTo to model.uiState.value.lookAt)
        assertEquals(follows + 1, model.uiState.value.followRequest)
    }

    @Test
    fun `a page is drawn while it is looked at, and nothing of it stays`() = runTest(dispatcher) {
        val pages = FakePages()
        val model = viewModel(pages = pages)
        assertEquals("the sentence's page", 1, model.uiState.value.currentPage)

        model.showPage(2)
        advanceUntilIdle()
        assertEquals(2, model.uiState.value.page?.imageIndex)
        model.sharpenPage()
        advanceUntilIdle()
        model.closePage()
        advanceUntilIdle()
        assertNull(model.uiState.value.page)
        assertEquals(listOf(2 to PageSize.Fit, 2 to PageSize.Zoom), pages.drawn)
        assertNull("nothing moves in the book", playback.jumpedTo)
    }

    @Test
    fun `play from here jumps and plays`() = runTest(dispatcher) {
        val model = viewModel()
        model.playFrom(5)
        assertEquals(5 to 1, playback.jumpedTo to playback.plays)
    }

    @Test
    fun `a place that can't be saved is said once, and again only after it worked`() = runTest(dispatcher) {
        val model = viewModel()
        val said = { advanceUntilIdle(); model.uiState.value.message.also { model.messageShown() } }
        placeProblem.value = ErrorName.StorageFull
        assertEquals(ReaderMessage.PlaceNotSaved(ErrorName.StorageFull), said())
        placeProblem.value = ErrorName.StorageFull
        assertNull(said())
        placeProblem.value = null
        assertNull(said())
        placeProblem.value = ErrorName.StorageFull
        assertEquals(ReaderMessage.PlaceNotSaved(ErrorName.StorageFull), said())
    }

    @Test
    fun `an audiobook file that is gone is said, also at Play, and the phone's own voice takes over at the same place`() = runTest(dispatcher) {
        val model = viewModel()
        playback.state.value = PlaybackState(documentId = document.id, currentSentenceId = 3, source = AudioSource.Audiobook, audiobookMissing = true)
        advanceUntilIdle()
        assertEquals(ReaderBanner.AudiobookMissing, model.uiState.value.banner)

        for (play in listOf({ model.playPause() }, { model.playFrom(5) })) {
            model.messageShown()
            play()
            assertEquals(ReaderMessage.AudiobookMissing, model.uiState.value.message)
        }

        model.bannerAction()
        assertEquals(AudioSource.Generated, playback.source)
        playback.state.value = playback.state.value.copy(source = AudioSource.Generated, audiobookMissing = false)
        advanceUntilIdle()
        assertNull(model.uiState.value.banner)
        assertEquals(3, model.uiState.value.currentSentenceId)
        model.messageShown()
        model.playPause()
        assertNull(model.uiState.value.message)
    }

    @Test
    fun `the slow phone tip shows when the phone catches up, never while a computer makes the audio`() = runTest(dispatcher) {
        val slow = PlaybackState(documentId = document.id, currentSentenceId = 0, status = PlaybackStatus.CatchingUp, speed = PlaybackSpeed.fromPercent(150), rtf = SLOW_RTF)
        val helper = FakeHelper().apply { state.value = HelperState(enabled = true, link = HelperLink.Connected) }
        val connected = viewModel(helper = helper)
        playback.state.value = slow
        advanceUntilIdle()
        assertNull(connected.uiState.value.banner)

        helper.state.value = HelperState()
        playback.state.value = slow.copy(currentSentenceId = 1)
        advanceUntilIdle()
        val banner = connected.uiState.value.banner as ReaderBanner.SlowPhone
        assertEquals("0.8 of real time leaves room for 1.125×: the step below", 110, banner.best?.percent)
    }
}

class ScrubberSpeedsTest {
    @Test
    fun `holding play offers the known speeds, and your own between them`() {
        assertEquals(PlaybackSpeed.SHORTCUTS, scrubberSpeeds(PlaybackSpeed.fromPercent(125)))
        assertEquals(listOf(75, 100, 110, 125, 150, 175, 200), scrubberSpeeds(PlaybackSpeed.fromPercent(110)).map { it.percent })
    }
}

private const val GONE_IMAGE = "fig-gone"
private const val SLOW_RTF = 0.8f

/** Records [open]; the state follows it like the real player (paused at the start sentence). */
private class OpeningPlayback : PlaybackControllerFake() {
    var opened: Pair<String, Int?>? = null
    var source: AudioSource? = null
    var backs = 0
    var jumpedTo: Int? = null
    var plays = 0
    var toggles = 0
    var steps = 0
    /** It still loads the book it was given. */
    var isSlow = false
    /** What it was told about a note. */
    val noted = mutableListOf<String>()

    override fun waitForNote() {
        noted += "wait"
    }

    override fun goOnAfterNote() {
        noted += "go on"
    }

    override fun forgetNote() {
        noted += "forget"
    }

    override fun noteOutOfSight() {
        noted += "out of sight"
    }

    override fun noteInSight() {
        noted += "in sight"
    }

    override fun jumpTo(sentenceId: Int) {
        jumpedTo = sentenceId
    }

    override fun play() {
        plays++
    }

    override fun togglePlayPause() {
        toggles++
    }

    override fun next() {
        steps++
    }

    override fun previous() {
        steps++
    }

    override fun goBack() {
        backs++
    }

    override fun open(document: Document, sentenceId: Int?, play: Boolean) {
        opened = document.id to sentenceId
        if (isSlow) return
        state.value = PlaybackState(documentId = document.id, currentSentenceId = sentenceId)
    }

    override fun setAudioSource(source: AudioSource) {
        this.source = source
    }
}

private open class PlaybackControllerFake : app.lectrice.core.model.PlaybackController by FakePlayback() {
    override val state = MutableStateFlow(PlaybackState())
}

private class RecordingNavigation : ReaderNavigation {
    val backs = mutableListOf<ReaderMessage?>()
    override fun backToLibrary(message: ReaderMessage?) {
        backs += message
    }
    override fun openModelSetup() = Unit
    override fun openComputerHelper() = Unit
}

private class FakeLibrary(private val document: Document, private val failure: ErrorName? = null, private val silent: Set<Int> = emptySet()) : LibraryRepository {
    private val summary = DocumentSummary(document.id, document.title, "invented.pdf", document.pageCount, 6, 0, 0, null)
    override suspend fun listRecent(limit: Int, offset: Int) = SummaryPage(listOf(summary), 1, limit, offset)
    override suspend fun describe(source: PdfSource) = PdfInfo("invented.pdf", null)
    override suspend fun importPdf(source: PdfSource, info: PdfInfo) = ImportResult(summary, alreadyInLibrary = false)
    override suspend fun figureImage(documentId: String, imageId: String): ByteArray = if (imageId == GONE_IMAGE) throw LectriceError(ErrorName.ImageNotFound) else byteArrayOf(7)
    override suspend fun getDocument(documentId: String, markOpened: Boolean): Document = failure?.let { throw LectriceError(it) } ?: document
    override suspend fun overview(documentId: String) = DocumentOverview(summary, isOutdated = false)
    override suspend fun listDamaged() = emptyList<DamagedBook>()
    override suspend fun countWaiting() = 0
    override suspend fun forgetWaiting() = Unit
    override suspend fun playbackOrder(documentId: String, readAloud: ReadAloud) = (0 until 6) - silent
    override suspend fun savePosition(documentId: String, sentenceId: Int, listened: Boolean) = Unit
    override suspend fun rename(documentId: String, title: String?) = summary
    override suspend fun removeDocument(documentId: String) = Unit
    override suspend fun restoreDocument(documentId: String) = summary
    override suspend fun purgeRemoved(deleteExportsFor: List<String>) = Unit
    override suspend fun clearDocumentAudio(documentId: String) = 0L
    override suspend fun storageUsage() = StorageUsage(1, 0, 0, 0, 0, 0, 0, emptyList())
    override suspend fun clearAudioCache() = 0L
}

private class WaitingLibrary(private val document: Document) : LibraryRepository by FakeLibrary(document) {
    val isReady = CompletableDeferred<Unit>()

    override suspend fun getDocument(documentId: String, markOpened: Boolean): Document {
        isReady.await()
        return document
    }
}

private class FakePrepares : PrepareController {
    val requests = mutableListOf<PrepareRequest>()
    override val states = MutableStateFlow<Map<String, PrepareState>>(emptyMap())
    override fun prepare(request: PrepareRequest) {
        requests += request
    }
    override fun cancel(documentId: String) = Unit
}

private class FakeHelper : ComputerHelperRepository {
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

private object ReadyVoice : VoiceAvailability {
    override val state = MutableStateFlow(VoiceState.Installed)
    override fun retry() = Unit
}

private object NoSamples : VoiceSamplePlayer {
    override val state = MutableStateFlow(VoiceSampleState())
    override fun play(voiceId: String) = Unit
    override fun stop() = Unit
}
