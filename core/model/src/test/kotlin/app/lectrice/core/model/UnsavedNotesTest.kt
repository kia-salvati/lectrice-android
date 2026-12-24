package app.lectrice.core.model

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class UnsavedNotesTest {
    private val core = Core()
    private val file = NotesFile()
    private var told = 0

    private fun TestScope.unsaved() = UnsavedNotes(core, file, backgroundScope, StandardTestDispatcher(testScheduler)) { told++ }

    private fun note(text: String, base: String? = null, book: String = "d", sentenceId: Int = 4) = UnsavedNote(book, sentenceId, text, base)

    private val written get() = file.notes.map { it.text }

    @Test
    fun `a note outlives the app and is saved as soon as that works`() = runTest {
        core.failure = ErrorName.StorageFull
        unsaved().keep(note("Ask"))
        runCurrent()
        assertEquals(listOf("Ask"), written)

        val later = unsaved()
        later.retry()
        runCurrent()
        assertEquals("still full", listOf("Ask"), written)
        core.failure = null
        later.retry()
        runCurrent()
        assertEquals("Ask" to emptyList<String>(), core.notes["d" to 4] to written)
    }

    @Test
    fun `an open book saves its own, also until its last changes have arrived`() = runTest {
        val unsaved = unsaved()
        unsaved.keep(note("Ask"))
        unsaved.openBook("d")
        unsaved.retry()
        runCurrent()
        assertEquals(null, core.notes["d" to 4])
        val changes = Job()
        unsaved.closeBook("d", changes)
        unsaved.retry()
        runCurrent()
        assertEquals(null, core.notes["d" to 4])
        changes.complete()
        unsaved.retry()
        runCurrent()
        assertEquals("Ask", core.notes["d" to 4])
    }

    @Test
    fun `a note that another one has replaced meanwhile is left for the reader`() = runTest {
        core.notes["d" to 4] = "From a backup"
        val unsaved = unsaved()
        unsaved.keep(note("Ask", base = "Older"))
        unsaved.keep(note("Lamp", base = null, book = "e"))
        unsaved.retry()
        runCurrent()
        assertEquals("From a backup" to "Lamp", core.notes["d" to 4] to core.notes["e" to 4])
        assertEquals(listOf("Ask"), written)
    }

    @Test
    fun `the note of a removed book goes with it, and a settled one is no longer there`() = runTest {
        val unsaved = unsaved()
        unsaved.keep(note("Ask"))
        unsaved.keep(note("Lamp", sentenceId = 5))
        unsaved.settled("d", 5)
        runCurrent()
        assertEquals(listOf("Ask"), written)
        core.failure = ErrorName.DocumentNotFound
        unsaved.retry()
        runCurrent()
        assertEquals(emptyList<String>(), written)
    }

    @Test
    fun `a file that can't be written keeps the note in memory`() = runTest {
        val unsaved = unsaved()
        file.isBroken = true
        unsaved.keep(note("Ask"))
        runCurrent()
        assertEquals("Ask", unsaved.at("d", 4)?.text)
        file.isBroken = false
        unsaved.keep(note("Lamp", sentenceId = 5))
        runCurrent()
        assertEquals(listOf("Ask", "Lamp"), written)
    }

    @Test
    fun `the library is told only of a note that was refused`() = runTest {
        val unsaved = unsaved()
        unsaved.watch(CompletableDeferred(null as ErrorName?))
        runCurrent()
        assertEquals(0, told)
        unsaved.watch(CompletableDeferred(ErrorName.StorageFull))
        runCurrent()
        assertEquals(1, told)
    }

    private class NotesFile : UnsavedNotesFile {
        var notes = emptyList<UnsavedNote>()
        var isBroken = false
        override fun read() = notes
        override fun write(notes: List<UnsavedNote>) {
            if (isBroken) throw IOException()
            this.notes = notes
        }
    }

    private class Core : BookmarkRepository {
        val notes = mutableMapOf<Pair<String, Int>, String?>()
        var failure: ErrorName? = null
        override val maxNoteChars = 1_000

        private fun <T> answer(work: () -> T): T = failure?.let { throw LectriceError(it) } ?: work()

        override suspend fun bookmarks(documentId: String) = answer { notes.filterKeys { it.first == documentId }.map { (key, note) -> Bookmark(key.second, 0, note) } }
        override suspend fun addBookmark(documentId: String, sentenceId: Int): Bookmark = error("not asked for")
        override suspend fun setNote(documentId: String, sentenceId: Int, note: String?) = answer { Bookmark(sentenceId, 0, note).also { notes[documentId to sentenceId] = note } }
        override suspend fun deleteBookmark(documentId: String, sentenceId: Int): Unit = error("not asked for")
    }
}
