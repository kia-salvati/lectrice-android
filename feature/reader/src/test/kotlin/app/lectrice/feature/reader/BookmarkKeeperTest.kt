package app.lectrice.feature.reader

import app.lectrice.core.model.Bookmark
import app.lectrice.core.model.BookmarkState
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.UnsavedNotes
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BookmarkKeeperTest {
    private val notices = mutableListOf<BookmarkNotice>()
    private val problems = mutableListOf<ReaderMessage>()

    private val file = FakeNotesFile()

    private fun TestScope.unsaved(repository: FakeBookmarks) = UnsavedNotes(repository, file, backgroundScope, StandardTestDispatcher(testScheduler)) {}

    private fun TestScope.keeper(repository: FakeBookmarks, unsaved: UnsavedNotes = unsaved(repository)) =
        BookmarkKeeper("d", repository, unsaved, backgroundScope, { notices += it }, { problems += it }).also { settle() }

    /** Long enough for every answer, far shorter than the undo window. */
    private fun TestScope.settle() {
        advanceTimeBy(500)
        runCurrent()
    }

    private val BookmarkKeeper.ids get() = kept.value.items.map { it.sentenceId }

    @Test
    fun `a bookmark shows at once, in the order of the book, and is kept`() = runTest {
        val core = FakeBookmarks(Bookmark(9, 1, "Rule"))
        val keeper = keeper(core)
        assertEquals(listOf(9), keeper.ids)

        keeper.add(4)
        assertEquals("before the core answered", listOf(4, 9), keeper.ids)
        settle()
        assertEquals(setOf(4, 9), core.stored.keys)
        assertEquals(listOf(BookmarkNotice.Added), notices)
    }

    @Test
    fun `deleted in the list, it can be brought back with its note`() = runTest {
        val core = FakeBookmarks(Bookmark(4, 1, "Rule"))
        val keeper = keeper(core)

        keeper.removeInList(4)
        settle()
        assertEquals(emptyList<Int>() to "Rule", keeper.ids to keeper.kept.value.deleted?.note)
        assertEquals(0, core.stored.size)

        keeper.bringBack(keeper.kept.value.deleted!!)
        settle()
        assertEquals("Rule", core.stored[4]?.note)
        assertNull(keeper.kept.value.deleted)
        assertEquals(listOf(BookmarkNotice.Deleted, BookmarkNotice.Restored), notices)
    }

    @Test
    fun `a deleted one can be brought back for eight seconds`() = runTest {
        val core = FakeBookmarks(Bookmark(4, 1, "Rule"))
        val keeper = keeper(core)

        keeper.removeInList(4)
        advanceTimeBy(BookmarkKeeper.UNDO_MS - 1)
        assertEquals(4, keeper.kept.value.deleted?.sentenceId)
        advanceTimeBy(2)
        assertNull(keeper.kept.value.deleted)

        assertEquals(0, core.stored.size)
    }

    @Test
    fun `quick presses arrive one after the other`() = runTest {
        val core = FakeBookmarks()
        val keeper = keeper(core)
        repeat(3) {
            keeper.add(2)
            keeper.remove(2)
        }
        keeper.add(2)
        settle()
        assertEquals(listOf(2), keeper.ids)
        assertEquals(setOf(2), core.stored.keys)
    }

    @Test
    fun `a note comes back as the core cleaned it, and can be taken away`() = runTest {
        val core = FakeBookmarks(Bookmark(4, 1, null))
        val keeper = keeper(core)
        val answer = keeper.setNote(4, "Rule   for errors")
        assertEquals("before the core answered", BookmarkState.Noted, keeper.stateAt(4))
        settle()
        assertNull(answer.await())
        assertEquals("Rule for errors", keeper.kept.value.at(4)?.note)
        assertEquals(1, keeper.changes.value)
        keeper.setNote(4, null)
        settle()
        assertEquals(null to BookmarkState.Saved, core.stored[4]?.note to keeper.stateAt(4))
    }

    @Test
    fun `an answer to an older change doesn't hide a newer one`() = runTest {
        val core = FakeBookmarks(Bookmark(4, 1, null))
        val keeper = keeper(core)
        keeper.setNote(4, "one")
        keeper.setNote(4, "two")
        advanceTimeBy(FakeBookmarks.ANSWER_MS + 1)
        assertEquals("one" to "two", core.stored[4]?.note to keeper.kept.value.at(4)?.note)
        keeper.remove(4)
        settle()
        assertEquals(emptyList<Int>() to 0, keeper.ids to core.stored.size)
    }

    @Test
    fun `a note that is refused is the caller's to tell, and the list shows what is kept`() = runTest {
        val core = FakeBookmarks(Bookmark(4, 1, "Rule"))
        val keeper = keeper(core)
        core.failure = ErrorName.StorageFull
        val answer = keeper.setNote(4, "Another")
        advanceTimeBy(FakeBookmarks.ANSWER_MS + 1)
        core.failure = null
        settle()
        assertEquals(ErrorName.StorageFull, answer.await())
        assertEquals("Rule" to 0, keeper.kept.value.at(4)?.note to keeper.changes.value)
        assertEquals(emptyList<ReaderMessage>(), problems)
    }

    @Test
    fun `what the core refuses is taken back, and the reason told`() = runTest {
        val core = FakeBookmarks(Bookmark(4, 1, null))
        val keeper = keeper(core)
        core.failure = ErrorName.TooManyBookmarks
        val isSaved = keeper.add(7)
        advanceTimeBy(FakeBookmarks.ANSWER_MS + 1)
        core.failure = null
        settle()
        assertEquals(false, isSaved.await())
        assertEquals(listOf(4), keeper.ids)
        assertEquals(listOf(ReaderMessage.BookmarkFailed(ErrorName.TooManyBookmarks)), problems)
    }

    @Test
    fun `marking a sentence never touches a note that the core has there`() = runTest {
        val core = FakeBookmarks(Bookmark(4, 1, "Rule"))
        val keeper = keeper(core)
        // The list is behind: a removal was refused, and then it couldn't be read.
        core.failure = ErrorName.StorageFailed
        keeper.remove(4)
        advanceTimeBy(FakeBookmarks.ANSWER_MS * 2 + 1)
        assertEquals(false to emptyList<Int>(), keeper.isLoaded to keeper.ids)
        core.failure = null
        keeper.add(4)
        settle()
        assertEquals("Rule" to "Rule", core.stored[4]?.note to keeper.kept.value.at(4)?.note)
    }

    @Test
    fun `a note that is refused is kept until it is saved, or its bookmark is removed`() = runTest {
        val core = FakeBookmarks(Bookmark(4, 1, "Rule"), Bookmark(5, 1, null))
        val keeper = keeper(core)
        core.writeFailure = ErrorName.StorageFull
        keeper.setNote(4, "one")
        keeper.setNote(4, "two")
        keeper.setNote(5, "three")
        settle()
        assertEquals("the last text of each", listOf("two" to "Rule", "three" to null), file.notes.map { it.text to it.base })
        assertEquals("two", keeper.unsavedAt(4)?.text)
        core.writeFailure = null
        keeper.setNote(4, "two and more")
        keeper.remove(5)
        settle()
        assertEquals(0 to setOf(4), file.notes.size to core.stored.keys)
    }

    @Test
    fun `what was asked for is done after the reader is gone, and the next one waits for it`() = runTest {
        val core = FakeBookmarks(Bookmark(4, 1, null))
        val unsaved = unsaved(core)
        val keeper = keeper(core, unsaved)
        core.writeMs = 300
        keeper.setNote(4, "one")
        keeper.setNote(4, "two")
        keeper.close()
        val next = BookmarkKeeper("d", core, unsaved, backgroundScope, {}, {})
        advanceTimeBy(500)
        assertEquals("not yet", false, next.isLoaded)
        settle()
        assertEquals("two" to "two", core.stored[4]?.note to next.kept.value.at(4)?.note)
    }

    @Test
    fun `bookmarks that couldn't be read are not written over`() = runTest {
        val core = FakeBookmarks(Bookmark(4, 1, "Rule")).apply { failure = ErrorName.StorageFailed }
        val keeper = keeper(core)
        assertEquals(listOf(ReaderMessage.BookmarksNotLoaded), problems)

        assertEquals(false, keeper.isLoaded)

        core.failure = null
        assertEquals(true, keeper.awaitLoaded())
        assertEquals(true to listOf(4), keeper.isLoaded to keeper.ids)
        assertEquals("Rule", core.stored[4]?.note)
    }
}
