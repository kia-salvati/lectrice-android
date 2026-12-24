package app.lectrice.feature.reader

import app.lectrice.core.model.Bookmark
import app.lectrice.core.model.BookmarkState
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.UnsavedNote
import app.lectrice.core.model.UnsavedNotes
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sentence 4 has a bookmark, sentence 9 one with a note. */
@OptIn(ExperimentalCoroutinesApi::class)
class NoteWriterTest {
    private val core = FakeBookmarks(Bookmark(4, 1, null), Bookmark(9, 1, "Rule"))
    private val notices = mutableListOf<BookmarkNotice>()
    private val problems = mutableListOf<ReaderMessage>()
    private var closings = 0

    private inner class Book(val writer: NoteWriter, val keeper: BookmarkKeeper) {
        val sheet get() = writer.shown.value.sheet
        val message get() = writer.shown.value.message
        val text get() = writer.kept()?.text

        fun type(text: String) = writer.write(text)
    }

    private val file = FakeNotesFile()

    private fun TestScope.unsaved() = UnsavedNotes(core, file, backgroundScope, StandardTestDispatcher(testScheduler)) {}

    private fun TestScope.book(unsaved: UnsavedNotes = unsaved()): Book {
        val keeper = BookmarkKeeper("d", core, unsaved, backgroundScope, { notices += it }, { problems += it })
        val writer = NoteWriter(keeper, backgroundScope, { notices += it }, { problems += it }, { closings++ }, elapsedMs = { testScheduler.currentTime })
        return Book(writer, keeper).also { settle() }
    }

    /** Long enough for every answer, shorter than any message. */
    private fun TestScope.settle() {
        advanceTimeBy(500)
        runCurrent()
    }

    @Test
    fun `the first press saves and offers a note for six seconds, the second opens its sheet`() = runTest {
        val book = book()
        book.writer.press(2)
        settle()
        assertTrue(book.message is BookmarkMessage.Added)
        assertNull("reading goes on", book.sheet)
        assertEquals(setOf(2, 4, 9), core.stored.keys)
        advanceTimeBy(5_400)
        assertNotNull(book.message)
        advanceTimeBy(200)
        assertNull(book.message)

        book.writer.press(2)
        assertEquals(2 to true, book.sheet?.sentenceId to book.sheet?.isWriting)
        book.writer.press(2)
        settle()
        assertNull("closed", book.sheet)
        assertEquals("nothing is ever deleted by it", setOf(2, 4, 9), core.stored.keys)
        assertNull("and nothing was changed", book.message)
    }

    @Test
    fun `one with a note opens to be read, and Edit starts from what is kept`() = runTest {
        val book = book()
        book.writer.press(9)
        assertEquals(false, book.sheet?.isWriting)
        core.stored[9] = Bookmark(9, 1, "Restored")
        book.keeper.setNote(9, "Restored")
        book.writer.edit()
        assertEquals(true to "Restored", book.sheet?.isWriting to book.text)
        book.writer.close()
        settle()
        assertNull(book.message)
    }

    @Test
    fun `the message's note belongs to the sentence that was saved`() = runTest {
        val book = book()
        book.writer.press(2)
        book.writer.addNote()
        assertEquals(2 to true, book.sheet?.run { sentenceId to isWriting })
        assertNull("it is done with", book.message)
        book.type("Ask")
        book.writer.close()
        settle()
        assertEquals("Ask", core.stored[2]?.note)
    }

    @Test
    fun `closing saves, says so, lets the reading go on, and can be undone for eight seconds`() = runTest {
        val book = book()
        book.writer.press(9)
        book.writer.edit()
        book.type("Rule for errors")
        book.writer.close()
        settle()
        assertNull(book.sheet)
        assertEquals("Rule for errors" to 1, core.stored[9]?.note to closings)
        assertEquals(listOf(BookmarkNotice.NoteSaved), notices)
        advanceTimeBy(7_400)
        assertNotNull(book.message)
        book.writer.undo()
        settle()
        assertEquals("Rule", core.stored[9]?.note)
        assertNull(book.message)
        assertEquals(BookmarkNotice.NoteRestored, notices.last())
    }

    @Test
    fun `after eight seconds nothing is offered`() = runTest {
        val book = book()
        book.writer.remove(9)
        advanceTimeBy(BookmarkMessage.UNDO_MS + 1)
        book.writer.undo()
        settle()
        assertEquals(setOf(4), core.stored.keys)
    }

    @Test
    fun `an emptied note leaves the bookmark`() = runTest {
        val book = book()
        book.writer.press(9)
        book.writer.edit()
        book.type(" \n")
        book.writer.close()
        settle()
        assertEquals(true to null, (9 in core.stored) to core.stored[9]?.note)
        book.writer.undo()
        settle()
        assertEquals("Rule", core.stored[9]?.note)
    }

    @Test
    fun `it is saved every two seconds, also while somebody types on, without a word`() = runTest {
        val book = book()
        book.writer.press(4)
        val text = "Ask them about the tides at the pier".also { all ->
            all.indices.forEach { last ->
                book.type(all.take(last + 1))
                advanceTimeBy(150)
                val isLost = (last + 1) - core.stored[4]?.note.orEmpty().length
                assertTrue("$isLost letters aren't saved", isLost * 150 <= NoteWriter.SAVE_AFTER_MS)
            }
        }
        advanceTimeBy(NoteWriter.SAVE_AFTER_MS)
        assertEquals("the last letter, too", text, core.stored[4]?.note)
        assertNotNull(book.sheet)
        assertEquals(emptyList<BookmarkNotice>() to null, notices to book.message)

        book.type("Ask")
        book.writer.saveNow()
        settle()
        assertEquals("the app went away", "Ask", core.stored[4]?.note)
        book.writer.close()
        settle()
        book.writer.undo()
        settle()
        assertNull("back to what it was when the sheet was opened", core.stored[4]?.note)
    }

    @Test
    fun `a full phone keeps the sheet open with the text and the reason, until it is saved`() = runTest {
        val book = book()
        book.writer.press(4)
        book.type("Ask")
        core.writeFailure = ErrorName.StorageFull
        val opening = book.sheet?.opening
        repeat(2) {
            book.writer.close()
            settle()
            assertEquals("Ask" to ErrorName.StorageFull, book.text to book.sheet?.problem)
        }
        assertTrue("the sheet had slid down, so it comes up again", book.sheet!!.opening > opening!!)
        assertEquals("reading still waits", 0, closings)

        core.writeFailure = null
        book.type("Ask them")
        book.writer.close()
        settle()
        assertNull(book.sheet)
        assertEquals("Ask them" to 1, core.stored[4]?.note to closings)
    }

    @Test
    fun `a problem while typing is told without touching the field, and goes when it is over`() = runTest {
        val book = book()
        book.writer.press(4)
        core.writeFailure = ErrorName.StorageFull
        book.type("Ask")
        advanceTimeBy(2_500)
        val opening = book.sheet?.opening
        assertEquals(ErrorName.StorageFull, book.sheet?.problem)
        core.writeFailure = null
        book.type("Ask them")
        advanceTimeBy(2_500)
        assertNull(book.sheet?.problem)
        assertEquals(opening, book.sheet?.opening)
    }

    @Test
    fun `a letter that comes while the core is writing is saved, too`() = runTest {
        val book = book()
        book.writer.press(4)
        book.type("As")
        book.writer.close()
        advanceTimeBy(FakeBookmarks.ANSWER_MS / 2)
        book.type("Ask")
        settle()
        assertEquals("Ask" to null, core.stored[4]?.note to book.sheet)
    }

    @Test
    fun `a removed bookmark comes back with what was typed`() = runTest {
        val book = book()
        book.writer.press(9)
        book.writer.edit()
        book.type("Rule for errors")
        book.writer.removeOpen()
        settle()
        assertEquals(setOf(4) to 1, core.stored.keys to closings)
        assertTrue(book.message is BookmarkMessage.Deleted)
        book.writer.press(9)
        settle()
        assertEquals("pressed again soon, it is back as well", "Rule for errors", core.stored[9]?.note)
        assertNull(book.sheet)
    }

    @Test
    fun `a bookmark that was refused is not offered, and its sheet can be closed`() = runTest {
        val book = book()
        core.writeFailure = ErrorName.TooManyBookmarks
        book.writer.press(2)
        book.writer.addNote()
        settle()
        assertEquals(listOf(ReaderMessage.BookmarkFailed(ErrorName.TooManyBookmarks)), problems)
        book.writer.removeOpen()
        settle()
        assertEquals(null to null, book.sheet to book.message)
        assertEquals(setOf(4, 9), core.stored.keys)
    }

    @Test
    fun `an open note comes back after the process ended, with its text and its way back`() = runTest {
        val before = book()
        before.writer.press(9)
        before.writer.edit()
        before.type("Rule for err")
        val kept = before.writer.kept()!!

        val after = book()
        after.writer.restore(kept)
        settle()
        assertEquals("Rule for err" to true, after.text to after.sheet?.isWriting)
        after.writer.close()
        settle()
        assertEquals("Rule for err", core.stored[9]?.note)
        after.writer.undo()
        settle()
        assertEquals("Rule", core.stored[9]?.note)
        assertNull("nothing is open", after.writer.kept())
    }

    @Test
    fun `an old text that Undo can't save opens in the sheet instead`() = runTest {
        val book = book()
        book.writer.press(9)
        book.writer.edit()
        book.type("New")
        book.writer.close()
        settle()
        core.writeFailure = ErrorName.StorageFull
        book.writer.undo()
        settle()
        assertEquals("Rule" to ErrorName.StorageFull, book.text to book.sheet?.problem)
    }

    @Test
    fun `the message's time stands still while nobody sees it`() = runTest {
        val book = book()
        book.writer.holdMessage(true)
        book.writer.press(2)
        advanceTimeBy(60_000)
        assertNotNull(book.message)
        book.writer.holdMessage(false)
        advanceTimeBy(BookmarkMessage.ADDED_MS + 1)
        assertNull(book.message)
    }

    @Test
    fun `bookmarks that couldn't be read are read again, and nothing is written over`() = runTest {
        core.failure = ErrorName.StorageFailed
        val book = book()
        core.failure = null
        book.writer.press(9)
        settle()
        assertEquals("then it does what was asked", false to "Rule", book.sheet?.isWriting to core.stored[9]?.note)
    }

    @Test
    fun `Undo of a press takes away only what the press made`() = runTest {
        val book = book()
        core.stored[2] = Bookmark(2, 1, "From elsewhere")
        book.writer.press(2)
        book.writer.undo()
        settle()
        assertEquals("From elsewhere", core.stored[2]?.note)
        assertNull(book.message)
        core.stored[3] = Bookmark(3, 1, "From elsewhere")
        book.writer.press(3)
        settle()
        assertNull("nothing to undo", book.message)
        assertEquals("its note is shown", 3 to false, book.sheet?.run { sentenceId to isWriting })
        book.writer.close()

        book.writer.press(1)
        book.writer.undo()
        settle()
        assertFalse(1 in core.stored)
    }

    @Test
    fun `a press before the bookmarks are read waits for them`() = runTest {
        val keeper = BookmarkKeeper("d", core, unsaved(), backgroundScope, {}, {})
        val writer = NoteWriter(keeper, backgroundScope, {}, {}, {})
        writer.press(9)
        writer.press(2)
        settle()
        assertEquals(9 to false, writer.shown.value.sheet?.run { sentenceId to isWriting })
        assertEquals("Rule" to true, core.stored[9]?.note to (2 in core.stored))
    }

    @Test
    fun `a press while a note is being saved, or after it was refused, opens that note`() = runTest {
        val book = book()
        core.writeMs = 5_000
        book.writer.press(4)
        book.type("Ask")
        book.writer.close()
        book.keeper.setNote(4, "Ask")
        assertEquals(BookmarkState.Noted, book.keeper.stateAt(4))

        core.writeMs = FakeBookmarks.ANSWER_MS
        val other = book()
        core.writeFailure = ErrorName.TooManyBookmarks
        other.keeper.setNote(2, "Lamp")
        settle()
        assertEquals("the core has no bookmark there", BookmarkState.Empty, other.keeper.stateAt(2))
        core.writeFailure = null
        other.writer.press(2)
        assertEquals("Lamp" to true, other.text to other.sheet?.isWriting)
    }

    @Test
    fun `an Undo that is refused offers the note again, and the bookmark without one, too`() = runTest {
        val book = book()
        book.writer.remove(9)
        settle()
        core.writeFailure = ErrorName.StorageFull
        book.writer.undo()
        settle()
        assertEquals("Rule" to ErrorName.StorageFull, book.text to book.sheet?.problem)
        assertEquals("also over the end of the app", listOf("Rule"), file.notes.map { it.text })
        core.writeFailure = null
        book.writer.close()
        settle()
        assertEquals("Rule" to 0, core.stored[9]?.note to file.notes.size)

        book.writer.remove(4)
        settle()
        core.writeFailure = ErrorName.StorageFull
        book.writer.undo()
        settle()
        assertTrue(book.message is BookmarkMessage.Deleted)
        assertEquals(listOf(ReaderMessage.BookmarkFailed(ErrorName.StorageFull)), problems)
        core.writeFailure = null
        book.writer.undo()
        settle()
        assertTrue(4 in core.stored)
    }

    @Test
    fun `an Undo in the list that is refused does the same`() = runTest {
        val book = book()
        book.keeper.removeInList(9)
        book.keeper.removeInList(4)
        settle()
        core.writeFailure = ErrorName.StorageFull
        book.writer.undoInList()
        settle()
        assertEquals("its line is there again", 4, book.keeper.kept.value.deleted?.sentenceId)
        core.writeFailure = null
        book.writer.undoInList()
        settle()
        assertTrue(4 in core.stored)

        book.keeper.removeInList(4)
        core.stored[9] = Bookmark(9, 1, "Rule")
        val again = book()
        again.keeper.removeInList(9)
        settle()
        core.writeFailure = ErrorName.StorageFull
        again.writer.undoInList()
        settle()
        assertEquals("Rule", again.text)
    }

    @Test
    fun `the last text wins over slow saves`() = runTest {
        val book = book()
        core.writeMs = 3_000
        book.writer.press(4)
        book.type("one")
        advanceTimeBy(2_100)
        book.type("one two")
        advanceTimeBy(2_100)
        book.type("one two three")
        book.writer.close()
        advanceTimeBy(20_000)
        assertEquals("one two three" to null, core.stored[4]?.note to book.sheet)
        assertEquals("one two three", book.keeper.kept.value.at(4)?.note)
    }

    @Test
    fun `the old text typed back while a slow save is running wins, too`() = runTest {
        val book = book()
        core.writeMs = 3_000
        book.writer.press(9)
        book.writer.edit()
        book.type("Rule for errors")
        advanceTimeBy(2_100)
        book.type("Rule")
        book.writer.close()
        advanceTimeBy(20_000)
        assertEquals("Rule" to "Rule", core.stored[9]?.note to book.keeper.kept.value.at(9)?.note)
        assertNull(book.sheet)
    }

    @Test
    fun `closing waits for a save that is under way, and its refusal brings the sheet back`() = runTest {
        val book = book()
        core.writeMs = 3_000
        core.writeFailure = ErrorName.StorageFull
        book.writer.press(4)
        book.type("Ask")
        advanceTimeBy(2_100)
        book.writer.close()
        advanceTimeBy(1_000)
        assertNotNull("not closed before the answer", book.sheet)
        assertEquals(0, closings)
        advanceTimeBy(20_000)
        assertEquals("Ask" to ErrorName.StorageFull, book.text to book.sheet?.problem)
        assertEquals(0, closings)
    }

    @Test
    fun `leaving during a save that is refused tells it`() = runTest {
        val book = book()
        core.writeMs = 3_000
        core.writeFailure = ErrorName.StorageFull
        book.writer.press(4)
        book.type("Ask")
        advanceTimeBy(2_100)
        val answer = book.writer.leave()
        advanceTimeBy(10_000)
        assertEquals(ErrorName.StorageFull to listOf("Ask"), answer?.await() to file.notes.map { it.text })
    }

    @Test
    fun `a note left on a full phone comes back with its book after a restart`() = runTest {
        val book = book()
        book.writer.press(4)
        book.type("Ask")
        core.writeFailure = ErrorName.StorageFull
        assertEquals(ErrorName.StorageFull, book.writer.leave()?.await())
        book.keeper.close()
        settle()
        assertEquals(listOf("Ask"), file.notes.map { it.text })

        val stillFull = book()
        stillFull.writer.saveEarlier()
        settle()
        assertEquals("Ask" to ErrorName.StorageFull, stillFull.text to stillFull.sheet?.problem)

        core.writeFailure = null
        val withRoom = book()
        withRoom.writer.saveEarlier()
        settle()
        assertEquals("saved without a word", null to "Ask", withRoom.sheet to core.stored[4]?.note)
        assertEquals(0, file.notes.size)
    }

    @Test
    fun `a note that was changed elsewhere meanwhile is the reader's to choose`() = runTest {
        file.notes = listOf(UnsavedNote("d", 9, "Mine", base = "Older"))
        val book = book()
        book.writer.saveEarlier()
        settle()
        assertEquals("Mine" to "Rule", book.text to core.stored[9]?.note)
        book.writer.close()
        settle()
        book.writer.undo()
        settle()
        assertEquals("Rule", core.stored[9]?.note)
    }

    @Test
    fun `leaving hands on only what isn't saved`() = runTest {
        val book = book()
        book.writer.press(4)
        assertNull(book.writer.leave())
        book.writer.press(4)
        book.type("Ask")
        val answer = book.writer.leave()
        settle()
        assertEquals(null to "Ask", answer?.await() to core.stored[4]?.note)
        assertFalse(book.writer.isOpen)
        assertEquals(0, file.notes.size)
    }
}
