package app.lectrice.feature.reader

import app.lectrice.core.model.Document
import app.lectrice.core.model.DocumentOverview
import app.lectrice.core.model.DocumentSummary
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.ReadAloud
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
import org.junit.Before
import org.junit.Test

/** A backup was restored while the book is on the screen, and gave it another name. */
@OptIn(ExperimentalCoroutinesApi::class)
class NewNameTest {
    private val dispatcher = StandardTestDispatcher()
    private val appScope = CoroutineScope(dispatcher)
    private val settings = FakeSettings()
    private val library = NamedLibrary(inventedDocument().copy(title = "Harbour notes"))
    private val bookId = library.document.id
    private val books = BooksPlayback(appScope, settings)

    /** The names that the player was told, and those of the texts that it was given. */
    private val told = mutableListOf<String>()
    private val given = mutableListOf<String>()
    private val playback = object : PlaybackController by books {
        override fun retitle(documentId: String, title: String) {
            told += title
        }

        override fun listenTo(documentId: String, sentenceId: Int?, document: suspend () -> Document) {
            appScope.launch { given += document().title }
            books.listenTo(documentId, sentenceId, document)
        }
    }

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun reader(): ReaderViewModel {
        val helper = FakeHelper()
        val bookmarks = FakeBookmarks()
        return ReaderViewModel(
            bookId, library, playback, settings, FakeVoices(), NoSamples, FakeVoice(), FakeModels(slowPhone = false), RecordingNavigation(),
            PreparePresenter(bookId, FakePrepares(), FakeModels(slowPhone = false), helper) { 0L },
            AudiobookSourcePresenter(bookId, FakeAudiobooks(), playback, settings),
            helper, bookmarks, FakeSearch(total = 0), FakePages(), UnsavedNotes(bookmarks, FakeNotesFile(), appScope, dispatcher) {}, appScope,
            clockMs = { 0L },
            computation = dispatcher,
        ).also { it.open(ReaderWish.Look) }
    }

    private fun TestScope.openReader(): ReaderViewModel = reader().also { advanceUntilIdle() }

    private val ReaderViewModel.title get() = (uiState.value.content as? ReaderContent.Ready)?.title

    @Test
    fun `a book that is only shown has it on its button, and is listened to under it`() = runTest(dispatcher) {
        books.state.value = PlaybackState(documentId = "another", currentSentenceId = 2, status = PlaybackStatus.Playing, wasPlayed = true)
        val model = openReader()
        assertEquals("Harbour notes", model.title)
        library.name = "The Quay"
        model.readNameAgain()
        advanceUntilIdle()
        assertEquals("The Quay", model.title)
        model.listen()
        advanceUntilIdle()
        assertEquals(listOf("The Quay"), given)
    }

    @Test
    fun `the heard book has it in the Listen view, and in the player`() = runTest(dispatcher) {
        books.state.value = PlaybackState(documentId = bookId, currentSentenceId = 2, status = PlaybackStatus.Playing, wasPlayed = true)
        val model = openReader()
        assertEquals("Harbour notes", model.uiState.value.listen?.bookTitle)
        library.name = "The Quay"
        model.readNameAgain()
        advanceUntilIdle()
        assertEquals("The Quay" to listOf("The Quay"), model.uiState.value.listen?.bookTitle to told)
        books.state.value = books.state.value.copy(currentSentenceId = 3)
        advanceUntilIdle()
        assertEquals("also at the next sentence", "The Quay", model.uiState.value.listen?.bookTitle)
    }

    @Test
    fun `a text that is still on its way gets it, too`() = runTest(dispatcher) {
        library.answers = CompletableDeferred()
        val model = openReader()
        library.name = "The Quay"
        model.readNameAgain()
        advanceUntilIdle()
        library.answers?.complete(Unit)
        advanceUntilIdle()
        assertEquals("The Quay", model.title)
    }

    /** A backup that is restored with its settings brings both at once, and the order of a thick book takes a moment. */
    @Test
    fun `a new name doesn't hold up what is read aloud from now on`() = runTest(dispatcher) {
        books.state.value = PlaybackState(documentId = bookId, currentSentenceId = 2, status = PlaybackStatus.Playing, wasPlayed = true)
        val model = openReader()
        val readsAll = ReadAloud(skippedBlocks = true, footnotes = true)
        library.orders = CompletableDeferred()
        books.state.value = books.state.value.copy(readAloud = readsAll)
        runCurrent()
        library.name = "The Quay"
        model.readNameAgain()
        runCurrent()
        library.orders?.complete(Unit)
        advanceUntilIdle()
        assertEquals("The Quay" to readsAll, model.title to model.uiState.value.readAloud)
    }

    /** The name is in the overview at once; a text that was asked for before has the old one. */
    private class NamedLibrary(val document: Document) : LibraryRepository by FakeLibrary(document) {
        var name = document.title
        var answers: CompletableDeferred<Unit>? = null
        var orders: CompletableDeferred<Unit>? = null

        override suspend fun playbackOrder(documentId: String, readAloud: ReadAloud): List<Int> {
            orders?.await()
            return document.blocks.flatMap { block -> block.sentences.map { it.id } }
        }

        override suspend fun overview(documentId: String) = DocumentOverview(DocumentSummary(documentId, name, "harbour.pdf", 1, 1, 0, 0, null), isOutdated = false)

        override suspend fun getDocument(documentId: String, markOpened: Boolean): Document {
            val asked = document.copy(title = name)
            answers?.await()
            return asked
        }
    }
}
