package app.lectrice.feature.reader

import app.lectrice.core.model.Bookmark
import app.lectrice.core.model.BookmarkState
import app.lectrice.core.model.ErrorName
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

    private fun TestScope.keeper(repository: FakeBookmarks) =
        BookmarkKeeper("d", repository, backgroundScope, { notices += it }, { problems += it }).also { settle() }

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
    fun `deleted in the list, and marked once more soon, it is back with its note`() = runTest {
        val core = FakeBookmarks(Bookmark(4, 1, "Rule"))
        val keeper = keeper(core)

        keeper.removeInList(4)
        settle()
        assertEquals(emptyList<Int>() to "Rule", keeper.ids to keeper.kept.value.deleted?.note)
        assertEquals(0, core.stored.size)

        keeper.add(4)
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

        keeper.undoDelete()
        settle()
        assertEquals("too late", 0, core.stored.size)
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
    fun `bookmarks that couldn't be read are not written over`() = runTest {
        val core = FakeBookmarks(Bookmark(4, 1, "Rule")).apply { failure = ErrorName.StorageFailed }
        val keeper = keeper(core)
        assertEquals(listOf(ReaderMessage.BookmarksNotLoaded), problems)

        assertEquals(false, keeper.isLoaded)

        core.failure = null
        keeper.reload()
        settle()
        assertEquals(true to listOf(4), keeper.isLoaded to keeper.ids)
        assertEquals("Rule", core.stored[4]?.note)
    }
}
