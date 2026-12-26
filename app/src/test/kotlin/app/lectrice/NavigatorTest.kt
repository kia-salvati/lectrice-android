package app.lectrice

import app.lectrice.feature.reader.ReaderWish
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

/** The back stack holds one reader at most, whoever opens a book and from where. */
class NavigatorTest {
    private val a = Screen.Reader("a")
    private val b = Screen.Reader("b")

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
    fun `the reader of a removed book goes, and the page where the removal can be undone stays`() {
        assertEquals(listOf(Screen.Library, Screen.Storage(1_234)), after(Screen.Library, a, Screen.Storage(1_234)) { closeBook("a") }.stack)
        assertEquals("another book was removed", listOf(Screen.Library, a), after(Screen.Library, a) { closeBook("b") }.stack)
        val onTop = after(Screen.Library, a) { closeBook("a") }
        assertEquals(listOf(Screen.Library) to true, onTop.stack to onTop.lastWasBack)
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
        val pages = listOf(Screen.Settings, Screen.ModelPage, Screen.Storage(), Screen.Storage(1_234), Screen.Licenses, Screen.ComputerHelper, Screen.ChooseModel)
        repeat(200) {
            val navigator = Navigator(listOf(Screen.Library))
            repeat(50) {
                val book = "abc".random(random).toString()
                when (random.nextInt(7)) {
                    0, 1 -> {
                        navigator.showBook(book, ReaderWish.entries.random(random))
                        assertEquals(Screen.Reader(book), navigator.top)
                    }
                    2, 3 -> navigator.push(pages.random(random))
                    4 -> navigator.pop()
                    5 -> navigator.closeBook(book)
                    else -> navigator.resetTo(Screen.Library)
                }
                assertEquals("${navigator.stack}", true, navigator.stack.count { it is Screen.Reader } <= 1 && navigator.stack.distinct() == navigator.stack)
                assertEquals(Screen.Library, navigator.stack.first())
            }
        }
    }
}
