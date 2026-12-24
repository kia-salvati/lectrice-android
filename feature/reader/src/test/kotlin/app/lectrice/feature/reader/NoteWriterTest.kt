package app.lectrice.feature.reader

import app.lectrice.core.model.Bookmark
import app.lectrice.core.model.ErrorName
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

    private fun TestScope.book(): Book {
        val keeper = BookmarkKeeper("d", core, backgroundScope, { notices += it }, { problems += it })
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
    fun `it is saved two seconds after the last letter, without a word`() = runTest {
        val book = book()
        book.writer.press(4)
        book.type("A")
        advanceTimeBy(1_900)
        book.type("As")
        advanceTimeBy(1_900)
        assertNull(core.stored[4]?.note)
        advanceTimeBy(200)
        assertEquals("As", core.stored[4]?.note)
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
        core.failure = ErrorName.StorageFull
        val opening = book.sheet?.opening
        repeat(2) {
            book.writer.close()
            settle()
            assertEquals("Ask" to ErrorName.StorageFull, book.text to book.sheet?.problem)
        }
        assertTrue("the sheet had slid down, so it comes up again", book.sheet!!.opening > opening!!)
        assertEquals("reading still waits", 0, closings)

        core.failure = null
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
        core.failure = ErrorName.StorageFull
        book.type("Ask")
        advanceTimeBy(2_500)
        val opening = book.sheet?.opening
        assertEquals(ErrorName.StorageFull, book.sheet?.problem)
        core.failure = null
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
        core.failure = ErrorName.TooManyBookmarks
        book.writer.press(2)
        book.writer.addNote()
        advanceTimeBy(FakeBookmarks.ANSWER_MS + 1)
        core.failure = null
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
        core.failure = ErrorName.StorageFull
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
        assertEquals(null to "Rule", book.sheet to core.stored[9]?.note)
        book.writer.press(9)
        assertEquals(false, book.sheet?.isWriting)
    }

    @Test
    fun `leaving hands on only what isn't saved`() = runTest {
        val book = book()
        book.writer.press(4)
        assertNull(book.writer.leave())
        book.writer.press(4)
        book.type("Ask")
        assertEquals("Ask", book.writer.leave()?.text)
        assertFalse(book.writer.isOpen)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class LeftNotesTest {
    private val core = FakeBookmarks(Bookmark(4, 1, null))
    private val draft = NoteDraft(4, isWriting = true, text = "Ask", before = null)
    private var told = 0

    @Test
    fun `a note is saved after its reader is gone`() = runTest {
        val left = LeftNotes(core, backgroundScope) { told++ }
        left.save("d", draft)
        assertNull("whoever opens the book waits for it", left.take("d"))
        assertEquals("Ask" to 0, core.stored[4]?.note to told)
    }

    @Test
    fun `one that can't be saved is told, and waits for its book`() = runTest {
        val left = LeftNotes(core, backgroundScope) { told++ }
        core.failure = ErrorName.StorageFull
        left.save("d", draft)
        assertNull("another book", left.take("e"))
        assertEquals("Ask" to ErrorName.StorageFull, left.take("d")?.run { this.draft.text to problem })
        assertEquals(1, told)
        assertNull("the open sheet has it now", left.take("d"))
    }

    @Test
    fun `the note of a removed book goes with it`() = runTest {
        core.failure = ErrorName.DocumentNotFound
        val left = LeftNotes(core, backgroundScope) { told++ }
        left.save("d", draft)
        assertNull(left.take("d"))
        assertEquals(0, told)
    }
}
