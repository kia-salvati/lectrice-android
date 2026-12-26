package app.lectrice.feature.reader

import androidx.lifecycle.ViewModelStore
import app.lectrice.core.model.Bookmark
import app.lectrice.core.model.Document
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.Sentence
import app.lectrice.core.model.TocEntry
import app.lectrice.core.model.UnsavedNotes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The PDF of the book on the screen was added again, and the core has made its text anew. */
@OptIn(ExperimentalCoroutinesApi::class)
class NewTextTest {
    private val dispatcher = StandardTestDispatcher()
    private val appScope = CoroutineScope(dispatcher)
    private val settings = FakeSettings()
    private val playback = BooksPlayback(appScope, settings)
    private val search = FakeSearch(total = 3)

    private val old = inventedDocument().copy(toc = listOf(TocEntry(0, "1. First", 1, 2, 2)), lastSentenceId = 1)

    /** Two sentences more at its beginning, so each one is two further on, and so is the place. */
    private val new = old.copy(
        blocks = listOf(old.blocks.first().copy(sentences = listOf(Sentence(0, "Found again.", 0), Sentence(1, "This, too.", 0)))) +
            old.blocks.map { block -> block.copy(id = block.id + 1, sentences = block.sentences.map { it.copy(id = it.id + 2) }) },
        toc = old.toc.map { it.copy(sentenceId = it.sentenceId + 2) },
        lastSentenceId = 3,
    )
    private val library = MendedLibrary(old)
    private val bookmarks = FakeBookmarks(Bookmark(1, MADE_AT, "invented"), Bookmark(4, MADE_AT + 5, null))
    private val heard = PlaybackState(documentId = old.id, currentSentenceId = 2, status = PlaybackStatus.Playing, wasPlayed = true)
    private val another = heard.copy(documentId = "another")

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.readerWhile(playing: PlaybackState): ReaderViewModel {
        playback.state.value = playing
        val helper = FakeHelper()
        val model = ReaderViewModel(
            old.id, library, playback, settings, FakeVoices(), NoSamples, FakeVoice(), FakeModels(slowPhone = false), RecordingNavigation(),
            PreparePresenter(old.id, FakePrepares(), FakeModels(slowPhone = false), helper) { 0L },
            AudiobookSourcePresenter(old.id, FakeAudiobooks(), playback, settings),
            helper, bookmarks, search, FakePages(), UnsavedNotes(bookmarks, FakeNotesFile(), appScope, dispatcher) {}, appScope,
            clockMs = { 0L },
            computation = dispatcher,
        )
        model.open(ReaderWish.Look)
        advanceUntilIdle()
        return model
    }

    /** What the core does before the import has ended: the place and the bookmarks go along with their sentences. */
    private fun textIsMadeAnew() {
        library.document = new
        val moved = bookmarks.stored.values.map { it.copy(sentenceId = it.sentenceId + 2) }
        bookmarks.stored.clear()
        bookmarks.stored += moved.associateBy { it.sentenceId }
    }

    private fun TestScope.isAddedAgain(model: ReaderViewModel) {
        appScope.launch { model.readTextAgain() }
        advanceUntilIdle()
    }

    private fun ReaderViewModel.sentences(): List<String> = (uiState.value.content as ReaderContent.Ready).blocks.flatMap { block -> block.sentences.map { it.text } }

    private val Document.texts get() = blocks.flatMap { block -> block.sentences.map { it.text } }

    private fun ReaderViewModel.markedAt(): List<Int> = uiState.value.bookmarks.map { it.sentenceId }

    @Test
    fun `a book that is only shown has the new text, at the place that the core has moved`() = runTest(dispatcher) {
        val model = readerWhile(another)
        model.lookAtPlace(5)
        textIsMadeAnew()
        isAddedAgain(model)

        val state = model.uiState.value
        assertEquals(new.texts to LookAt(blockIndex = 1, sentenceId = 3), model.sentences() to state.startAt)
        assertEquals(listOf(3, 6) to setOf(1, 3), model.markedAt() to state.marks.keys)
        assertNull("a place of the old text", state.lookAt)
        assertEquals("the reading isn't touched", another to listOf(old.id), playback.state.value to playback.readAgain)

        model.listen()
        advanceUntilIdle()
        assertEquals("it is listened to in the new text", old.id to 3, playback.opened)
    }

    @Test
    fun `the page of the heard book and the player change to the new text together`() = runTest(dispatcher) {
        val model = readerWhile(heard)
        textIsMadeAnew()
        playback.slow = CompletableDeferred()
        isAddedAgain(model)
        assertEquals("the player still has the old one", old.texts to 2, model.sentences() to model.uiState.value.currentSentenceId)

        playback.state.value = heard.copy(currentSentenceId = 4)
        advanceUntilIdle()
        assertEquals("a number of the new text says nothing on the old page", 2, model.uiState.value.currentSentenceId)
        playback.slow?.complete(Unit)
        advanceUntilIdle()
        val state = model.uiState.value
        assertEquals(new.texts to listOf(4, 2), model.sentences() to listOf(state.currentSentenceId, state.currentBlockIndex))
        assertEquals(LookAt(blockIndex = 2, sentenceId = 4), state.startAt)

        playback.state.value = heard.copy(currentSentenceId = 5)
        advanceUntilIdle()
        assertEquals("and it follows the voice again", 5, model.uiState.value.currentSentenceId)
    }

    /** Until it has the new text, each sentence that begins is kept as the place with a number of the old one. */
    @Test
    fun `the player doesn't wait for the page to be ready`() = runTest(dispatcher) {
        val model = readerWhile(heard)
        textIsMadeAnew()
        val answer = CompletableDeferred<Unit>().also { library.nextOrder = it }
        isAddedAgain(model)
        assertEquals(listOf(old.id) to old.texts, playback.readAgain to model.sentences())

        playback.state.value = heard.copy(currentSentenceId = 4)
        advanceUntilIdle()
        assertEquals("the page is still the old one", 2, model.uiState.value.currentSentenceId)
        answer.complete(Unit)
        advanceUntilIdle()
        assertEquals(new.texts to 4, model.sentences() to model.uiState.value.currentSentenceId)
    }

    @Test
    fun `an open note stays open with what is typed, and is saved at its sentence`() = runTest(dispatcher) {
        val model = readerWhile(another)
        model.openNote(1)
        model.editNote()
        model.writeNote("typed a moment ago")
        textIsMadeAnew()
        isAddedAgain(model)

        assertEquals(3 to "Invented sentence number 1.", model.uiState.value.note?.run { sentenceId to firstWords })
        assertEquals("typed a moment ago", model.keptNote()?.text)
        model.closeNote()
        advanceUntilIdle()
        assertEquals(mapOf(3 to "typed a moment ago", 6 to null), bookmarks.stored.mapValues { it.value.note })
        assertEquals(listOf(3, 6), model.markedAt())
    }

    /** Only the core knows where it is then. */
    @Test
    fun `an open note follows its bookmark to a sentence with other words`() = runTest(dispatcher) {
        val model = readerWhile(another)
        model.openNote(1)
        textIsMadeAnew()
        library.document = new.copy(blocks = new.blocks.map { block -> block.copy(sentences = block.sentences.map { if (it.id == 3) it.copy(text = "Sentence number one.") else it }) })
        isAddedAgain(model)
        assertEquals(3 to "Sentence number one.", model.uiState.value.note?.run { sentenceId to firstWords })
    }

    @Test
    fun `a note that was just begun goes along, too, at a sentence without a bookmark`() = runTest(dispatcher) {
        val model = readerWhile(another)
        model.openNote(5)
        textIsMadeAnew()
        isAddedAgain(model)
        assertEquals(7 to "Invented sentence number 5.", model.uiState.value.note?.run { sentenceId to firstWords })
    }

    @Test
    fun `a note whose sentence is gone says at which one it is now`() = runTest(dispatcher) {
        library.document = new
        val model = readerWhile(another)
        model.openNote(0)
        advanceUntilIdle()
        assertEquals("Found again.", model.uiState.value.note?.firstWords)
        library.document = old
        isAddedAgain(model)
        assertEquals(0 to "Invented sentence number 0.", model.uiState.value.note?.run { sentenceId to firstWords })
    }

    /** A book can say "Yes." on many pages, and more than once on one. */
    @Test
    fun `the same sentence has the same words on the same page, and of several it is the nearest`() {
        fun text(vararg sentences: Pair<String, Int>) = old.copy(blocks = listOf(old.blocks.first().copy(sentences = sentences.mapIndexed { id, (words, page) -> Sentence(id, words, page) })))
        val before = text("Yes." to 1, "No." to 1, "Yes." to 2, "No." to 2, "Yes." to 2)
        val now = text("New." to 1, "Yes." to 1, "Yes." to 2, "No." to 2, "Yes." to 2)
        assertEquals(listOf(1, null, 2, 3, 4), (0..4).map { ReaderModel.sameSentence(before, now, it) })
    }

    @Test
    fun `the same sentences in other paragraphs`() = runTest(dispatcher) {
        val model = readerWhile(another)
        library.document = old.copy(blocks = old.blocks.flatMap { block -> block.sentences.map { block.copy(id = it.id, sentences = listOf(it)) } })
        isAddedAgain(model)
        assertEquals(listOf(1, 4) to setOf(1, 4), model.markedAt() to model.uiState.value.marks.keys)
    }

    @Test
    fun `what could be undone at a sentence of the old text isn't offered any more`() = runTest(dispatcher) {
        val model = readerWhile(another)
        model.deleteBookmark(4)
        model.pressBookmark(5)
        appScope.launch { model.readTextAgain() }
        testScheduler.advanceTimeBy(1_000)
        assertEquals("the same text, so the same sentence", listOf(false, true, false) to true, model.uiState.value.run { bookmarks.map { it.isDeleted } to (bookmarkMessage != null) })

        textIsMadeAnew()
        appScope.launch { model.readTextAgain() }
        testScheduler.advanceTimeBy(1_000)
        assertEquals(listOf(3, 7), model.markedAt())
        assertNull(model.uiState.value.bookmarkMessage)
    }

    @Test
    fun `bookmarks that can't be read at that moment are read before the next one is made`() = runTest(dispatcher) {
        val model = readerWhile(another)
        textIsMadeAnew()
        bookmarks.failure = ErrorName.StorageFailed
        isAddedAgain(model)
        assertEquals(new.texts to ReaderMessage.BookmarksNotLoaded, model.sentences() to model.uiState.value.message)

        bookmarks.failure = null
        model.pressBookmark(5)
        testScheduler.advanceTimeBy(1_000)
        assertEquals(listOf(3, 5, 6), model.markedAt())
    }

    @Test
    fun `words that are looked for are found in the new text`() = runTest(dispatcher) {
        val model = readerWhile(another)
        model.find("first")
        advanceUntilIdle()
        assertEquals(1 to listOf(2), search.answered.size to model.uiState.value.find.chapters.map { it.sentenceId })
        textIsMadeAnew()
        isAddedAgain(model)
        assertEquals(2 to listOf(4), search.answered.size to model.uiState.value.find.chapters.map { it.sentenceId })
    }

    @Test
    fun `with the same text nothing on the page changes, but a bookmark that was lost with the damage is gone`() = runTest(dispatcher) {
        val model = readerWhile(heard)
        val before = model.uiState.value
        bookmarks.stored.remove(4)
        isAddedAgain(model)

        val state = model.uiState.value
        assertTrue("the text isn't built anew", before.content === state.content)
        assertEquals(before.copy(bookmarks = state.bookmarks, marks = state.marks), state)
        assertEquals(listOf(1), model.markedAt())
        assertEquals("the player looks for itself", listOf(old.id), playback.readAgain)
    }

    @Test
    fun `a book that couldn't be read is there now`() = runTest(dispatcher) {
        library.failure = ErrorName.Internal
        val model = readerWhile(another)
        assertTrue(model.uiState.value.content is ReaderContent.Failed)
        library.failure = null
        library.document = new
        isAddedAgain(model)

        assertEquals("the player may have an old text of it", new.texts to listOf(old.id), model.sentences() to playback.readAgain)
        model.listen()
        advanceUntilIdle()
        assertEquals(old.id to 3, playback.opened)
    }

    @Test
    fun `Try again opens a book that couldn't be read, and the player gets it as at every opening`() = runTest(dispatcher) {
        for ((playing, stand) in listOf(PlaybackState() to Stand.Heard, another to Stand.OnlyShown)) {
            library.failure = ErrorName.Internal
            val model = readerWhile(playing)
            model.tryAgain()
            advanceUntilIdle()
            assertTrue("it fails once more", model.uiState.value.content is ReaderContent.Failed)

            library.failure = null
            val openings = library.openings
            model.tryAgain()
            // A finger can be quicker than the page.
            model.tryAgain()
            assertEquals(ReaderContent.Loading, model.uiState.value.content)
            advanceUntilIdle()
            assertEquals(old.texts to stand, model.sentences() to model.uiState.value.stand)
            assertEquals("read once", openings + 1, library.openings)
            assertEquals("no voice starts by that", 0, playback.plays)

            model.tryAgain()
            advanceUntilIdle()
            assertEquals("there is nothing to try again", openings + 1, library.openings)
        }
    }

    /** The import has repaired the book, and the player is just told. */
    @Test
    fun `Try again while an import of the same book ends reads it once`() = runTest(dispatcher) {
        library.failure = ErrorName.Internal
        val model = readerWhile(another)
        library.failure = null
        val openings = library.openings
        playback.slow = CompletableDeferred()
        appScope.launch { model.readTextAgain() }
        runCurrent()
        model.tryAgain()
        playback.slow?.complete(Unit)
        advanceUntilIdle()
        assertEquals(old.texts to openings + 1, model.sentences() to library.openings)
    }

    @Test
    fun `an import that ends while the book is still opened`() = runTest(dispatcher) {
        library.isReady = CompletableDeferred()
        val model = readerWhile(another)
        isAddedAgain(model)
        assertEquals(ReaderContent.Loading, model.uiState.value.content)
        library.document = new
        library.isReady.complete(Unit)
        advanceUntilIdle()
        assertEquals(new.texts to 1, model.sentences() to playback.readAgain.size)
        assertEquals("nobody else opened it", 1, library.openings)
    }

    @Test
    fun `what is read aloud can be chosen meanwhile`() = runTest(dispatcher) {
        val model = readerWhile(another)
        textIsMadeAnew()
        playback.slow = CompletableDeferred()
        isAddedAgain(model)
        val withCode = ReadAloud(skippedBlocks = true)
        val answer = CompletableDeferred<Unit>().also { library.nextOrder = it }
        settings.update { it.copy(readAloud = withCode) }
        advanceUntilIdle()
        playback.slow?.complete(Unit)
        advanceUntilIdle()
        assertEquals(new.texts to withCode, model.sentences() to model.uiState.value.readAloud)

        answer.complete(Unit)
        advanceUntilIdle()
        model.lookAtPlace(7)
        assertEquals("a late answer for the old text", LookAt(blockIndex = 3, sentenceId = 7), model.uiState.value.lookAt)
    }

    @Test
    fun `the player is told also when the reader is left meanwhile`() = runTest(dispatcher) {
        val model = readerWhile(heard)
        textIsMadeAnew()
        library.isReady = CompletableDeferred()
        isAddedAgain(model)
        ViewModelStore().apply { put("reader", model) }.clear()
        library.isReady.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(old.id), playback.readAgain)
    }

    private class MendedLibrary(var document: Document) : LibraryRepository by FakeLibrary(document) {
        var failure: ErrorName? = null
        var isReady = CompletableDeferred(Unit)

        var openings = 0

        override suspend fun getDocument(documentId: String, markOpened: Boolean): Document {
            if (markOpened) openings++
            isReady.await()
            failure?.let { throw LectriceError(it) }
            return document
        }

        /** The next question about the order is answered only then. */
        var nextOrder: CompletableDeferred<Unit>? = null

        override suspend fun playbackOrder(documentId: String, readAloud: ReadAloud): List<Int> {
            nextOrder.also { nextOrder = null }?.await()
            return document.blocks.flatMap { block -> block.sentences.map { it.id } }
        }
    }

    private companion object {
        const val MADE_AT = 1_700_000_100L
    }
}
