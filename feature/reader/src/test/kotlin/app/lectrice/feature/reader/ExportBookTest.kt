package app.lectrice.feature.reader

import app.lectrice.core.model.Document
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.PlaybackController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** The book of an export page that no reader is around. */
@OptIn(ExperimentalCoroutinesApi::class)
class ExportBookTest {
    private val dispatcher = StandardTestDispatcher()
    private val document = inventedDocument()

    /** What the core and the player were asked for, in this order. */
    private val asked = mutableListOf<String>()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    /** Every state that the page could have drawn. */
    private fun TestScope.states(library: LibraryRepository): List<ExportBookState> {
        val recording = object : LibraryRepository by library {
            override suspend fun getDocument(documentId: String, markOpened: Boolean): Document {
                // It takes a while.
                yield()
                asked += "text, opened=$markOpened"
                return library.getDocument(documentId, markOpened)
            }
        }
        val playback = object : PlaybackController by FakePlayback() {
            override suspend fun readAgain(documentId: String) {
                asked += "read again $documentId"
            }
        }
        val model = ExportBook(document.id, recording, playback)
        val seen = mutableListOf<ExportBookState>()
        backgroundScope.launch { model.uiState.collect(seen::add) }
        runCurrent()
        return seen
    }

    @Test
    fun `the page has its book, which doesn't count as opened for that`() = runTest(dispatcher) {
        assertEquals(ExportBookState(document.title, document = document), states(FakeLibrary(document)).last())
        assertEquals(listOf("text, opened=false"), asked)
    }

    /** Its sentences can have other numbers then, and it can be the heard one. */
    @Test
    fun `a text that is made anew for it is told to the player before the page has it`() = runTest(dispatcher) {
        val seen = states(FakeLibrary(document, isOutdated = true))
        assertEquals(true, seen.any { it.isUpdating && it.document == null })
        assertEquals(ExportBookState(document.title, document = document), seen.last())
        assertEquals(listOf("text, opened=false", "read again ${document.id}"), asked)
    }

    @Test
    fun `a book that isn't there any more is said`() = runTest(dispatcher) {
        for (failure in listOf(ErrorName.DocumentNotFound, ErrorName.DocumentDamaged)) {
            val last = states(FakeLibrary(document, failure)).last()
            assertEquals(failure to null, last.failure to last.document)
        }
    }
}
