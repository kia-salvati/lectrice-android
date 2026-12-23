package app.lectrice.feature.reader

import app.lectrice.core.model.Bookmark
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

        keeper.toggle(4)
        assertEquals("before the core answered", listOf(4, 9), keeper.ids)
        settle()
        assertEquals(setOf(4, 9), core.stored.keys)
        assertEquals(listOf(BookmarkNotice.Added), notices)
    }

    @Test
    fun `pressed again it goes, and pressed once more soon it is back with its name`() = runTest {
        val core = FakeBookmarks(Bookmark(4, 1, "Rule"))
        val keeper = keeper(core)

        keeper.toggle(4)
        settle()
        assertEquals(emptyList<Int>() to "Rule", keeper.ids to keeper.kept.value.deleted?.name)
        assertEquals(0, core.stored.size)

        keeper.toggle(4)
        settle()
        assertEquals("Rule", core.stored[4]?.name)
        assertNull(keeper.kept.value.deleted)
        assertEquals(listOf(BookmarkNotice.Deleted, BookmarkNotice.Restored), notices)
    }

    @Test
    fun `a deleted one can be brought back for eight seconds`() = runTest {
        val core = FakeBookmarks(Bookmark(4, 1, "Rule"))
        val keeper = keeper(core)

        keeper.delete(4)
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
        repeat(5) { keeper.toggle(2) }
        settle()
        assertEquals(listOf(2), keeper.ids)
        assertEquals(setOf(2), core.stored.keys)
    }

    @Test
    fun `a name comes back as the core cleaned it, and an empty one takes it away`() = runTest {
        val core = FakeBookmarks(Bookmark(4, 1, null))
        val keeper = keeper(core)
        keeper.name(4, "  Rule   for errors ")
        settle()
        assertEquals("Rule for errors", keeper.kept.value.at(4)?.name)
        keeper.name(4, "  ")
        settle()
        assertNull(core.stored[4]?.name)
    }

    @Test
    fun `what the core refuses is taken back, and the reason told`() = runTest {
        val core = FakeBookmarks(Bookmark(4, 1, null))
        val keeper = keeper(core)
        core.failure = ErrorName.TooManyBookmarks
        keeper.toggle(7)
        advanceTimeBy(FakeBookmarks.ANSWER_MS + 1)
        core.failure = null
        settle()
        assertEquals(listOf(4), keeper.ids)
        assertEquals(listOf(ReaderMessage.BookmarkFailed(ErrorName.TooManyBookmarks)), problems)
    }

    @Test
    fun `bookmarks that couldn't be read are not written over`() = runTest {
        val core = FakeBookmarks(Bookmark(4, 1, "Rule")).apply { failure = ErrorName.StorageFailed }
        val keeper = keeper(core)
        assertEquals(listOf(ReaderMessage.BookmarksNotLoaded), problems)

        core.failure = null
        keeper.toggle(4)
        settle()
        assertEquals("read again instead", listOf(4), keeper.ids)
        assertEquals("Rule", core.stored[4]?.name)
    }
}
