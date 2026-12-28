package app.lectrice

import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LibraryNotice
import app.lectrice.core.model.LibraryNotices
import app.lectrice.feature.reader.ReaderWish
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

/** The back stack holds one reader at most, whoever opens a book and from where. */
class NavigatorTest {
    private val a = Screen.Reader("a")
    private val b = Screen.Reader("b")
    private val exportOfB = Screen.Export("b")

    private fun after(vararg stack: Screen, change: Navigator.() -> Unit): Navigator = Navigator(stack.toList()).apply(change)

    private fun Navigator.wishOf(documentId: String): ReaderWish? = takeWish(documentId)?.wish

    @Test
    fun `a book that is opened over another one's reader comes in its place, and Back leads to the library`() {
        val navigator = after(Screen.Library, a) { showBook("b", ReaderWish.Look) }

        assertEquals(listOf(Screen.Library, b), navigator.stack)
        assertEquals("another book is a way forward", false, navigator.lastWasBack)
        navigator.pop()
        assertEquals(listOf(Screen.Library), navigator.stack)
    }

    @Test
    fun `a book has one reader, whatever it was opened for`() {
        val navigator = after(Screen.Library) {
            showBook("a", ReaderWish.Look)
            showBook("a", ReaderWish.Listen)
        }

        assertEquals(listOf(Screen.Library, a), navigator.stack)
        assertEquals("only what somebody wanted last", ReaderWish.Listen to null, navigator.wishOf("a") to navigator.wishOf("a"))
    }

    @Test
    fun `from a page above its reader the way leads back to it`() {
        val navigator = after(Screen.Library, a, Screen.ComputerHelper) { showBook("a", ReaderWish.Look) }

        assertEquals(listOf(Screen.Library, a) to true, navigator.stack to navigator.lastWasBack)
        assertEquals(ReaderWish.Look, navigator.wishOf("a"))
    }

    @Test
    fun `a page above another book's reader goes with it`() {
        assertEquals(listOf(Screen.Library, b), after(Screen.Library, a, Screen.Storage(1_234)) { showBook("b", ReaderWish.Look) }.stack)
    }

    @Test
    fun `from the settings a book comes on top, and Back leads to them`() {
        val navigator = after(Screen.Library, Screen.Settings) { showBook("a", ReaderWish.Listen) }

        assertEquals(listOf(Screen.Library, Screen.Settings, a) to false, navigator.stack to navigator.lastWasBack)
        navigator.showBook("b", ReaderWish.Look)
        assertEquals(listOf(Screen.Library, Screen.Settings, b), navigator.stack)
    }

    @Test
    fun `a reader that has been there all the time is told each time what it is opened for`() {
        val navigator = after(Screen.Library) { showBook("a", ReaderWish.Listen) }
        assertEquals(ReaderWish.Listen, navigator.wishOf("a"))

        navigator.showBook("a", ReaderWish.Look)
        assertEquals(listOf(Screen.Library, a), navigator.stack)
        assertEquals(ReaderWish.Look, navigator.wishOf("a"))
    }

    @Test
    fun `a wish is only for the book that it was said for`() {
        val navigator = after(Screen.Library, a) { showBook("b", ReaderWish.Listen) }

        assertNull(navigator.wishOf("a"))
        assertEquals(ReaderWish.Listen, navigator.wishOf("b"))
    }

    @Test
    fun `the reader of a removed book goes, and the page above it, where it was removed, stays`() {
        assertEquals(listOf(Screen.Library, Screen.Storage(1_234)), after(Screen.Library, a, Screen.Storage(1_234)) { closeBook("a") }.stack)
        assertEquals("another book was removed", listOf(Screen.Library, a), after(Screen.Library, a) { closeBook("b") }.stack)
        val onTop = after(Screen.Library, a) { closeBook("a") }
        assertEquals(listOf(Screen.Library) to true, onTop.stack to onTop.lastWasBack)
    }

    @Test
    fun `the export page of a removed book goes, too`() {
        val storage = Screen.Storage(1_234)
        assertEquals(listOf(Screen.Library, storage), after(Screen.Library, exportOfB, storage) { closeBook("b") }.stack)
        assertEquals("with its reader above it", listOf(Screen.Library), after(Screen.Library, exportOfB, b) { closeBook("b") }.stack)
        assertEquals("another book was removed", listOf(Screen.Library, exportOfB), after(Screen.Library, exportOfB) { closeBook("a") }.stack)
        val onTop = after(Screen.Library, exportOfB) { closeBook("b") }
        assertEquals(listOf(Screen.Library) to true, onTop.stack to onTop.lastWasBack)
    }

    @Test
    fun `listening from its file, the export page gives way to the reader of its book`() {
        val navigator = after(Screen.Library, exportOfB) { listenFrom(exportOfB) }

        assertEquals(listOf(Screen.Library, b) to false, navigator.stack to navigator.lastWasBack)
        assertEquals(ReaderWish.Listen, navigator.wishOf("b"))
    }

    @Test
    fun `whoever has left the export page meanwhile isn't taken to its book`() {
        for (stack in listOf(listOf(Screen.Library), listOf(Screen.Library, exportOfB, a), listOf(Screen.Library, exportOfB, Screen.Storage(1_234)))) {
            val navigator = Navigator(stack).apply { listenFrom(exportOfB) }
            assertEquals(stack to null, navigator.stack to navigator.wish)
        }
    }

    @Test
    fun `an export page without its book, as after a restart, leads to the library, which says why`() {
        for ((failure, notice) in listOf(ErrorName.DocumentNotFound to LibraryNotice.BookGone, ErrorName.DocumentDamaged to LibraryNotice.BookDamaged)) {
            val notices = LibraryNotices()
            assertEquals(listOf(Screen.Library), after(Screen.Library, exportOfB) { closeWithoutBook(exportOfB, failure, notices) }.stack)
            assertEquals(notice, notices.notice.value)
        }
        val notices = LibraryNotices()
        assertEquals("another page is above it", listOf(Screen.Library, exportOfB, a), after(Screen.Library, exportOfB, a) { closeWithoutBook(exportOfB, ErrorName.DocumentNotFound, notices) }.stack)
        assertNull(notices.notice.value)
    }

    @Test
    fun `a book that is opened from an export page leads back to it`() {
        val navigator = after(Screen.Library, exportOfB) { showBook("a", ReaderWish.Look) }
        assertEquals(listOf(Screen.Library, exportOfB, a), navigator.stack)
    }

    @Test
    fun `a reader that is only back doesn't lose what somebody wants from it meanwhile`() {
        val navigator = after(Screen.Library, a) {
            showBook("a", ReaderWish.Listen)
            lookIfNoneIsHeard()
        }

        assertEquals(ReaderWish.Listen, navigator.wishOf("a"))
        assertNull("nobody is there to look", after(Screen.Library) { lookIfNoneIsHeard() }.wish)
    }

    @Test
    fun `whatever is pressed, there is one reader at most, and the book that was opened last is on top`() {
        val random = Random(6)
        val pages = listOf(Screen.Settings, Screen.Words, Screen.ModelPage, Screen.Storage(), Screen.Storage(1_234), Screen.Licenses, Screen.ComputerHelper, Screen.ChooseModel)
        repeat(200) {
            val navigator = Navigator(listOf(Screen.Library))
            repeat(50) {
                val book = "abc".random(random).toString()
                when (random.nextInt(9)) {
                    0, 1 -> {
                        navigator.showBook(book, ReaderWish.entries.random(random))
                        assertEquals(Screen.Reader(book), navigator.top)
                    }
                    2, 3 -> navigator.push(pages.random(random))
                    4 -> navigator.pop()
                    5 -> {
                        navigator.closeBook(book)
                        assertEquals("nothing of it is left in ${navigator.stack}", true, navigator.stack.none { it == Screen.Reader(book) || it == Screen.Export(book) })
                    }
                    6 -> navigator.push(Screen.Export(book))
                    7 -> (navigator.top as? Screen.Export)?.let {
                        navigator.listenFrom(it)
                        assertEquals(Screen.Reader(it.documentId), navigator.top)
                    }
                    else -> navigator.resetTo(Screen.Library)
                }
                assertEquals("${navigator.stack}", true, navigator.stack.count { it is Screen.Reader } <= 1 && navigator.stack.distinct() == navigator.stack)
                assertEquals(Screen.Library, navigator.stack.first())
            }
        }
    }
}
