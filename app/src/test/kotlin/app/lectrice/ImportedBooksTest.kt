package app.lectrice

import android.os.Looper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import app.lectrice.core.model.AppMessage
import app.lectrice.core.model.IncomingKind
import app.lectrice.core.model.OnItsWay
import app.lectrice.core.model.PdfSource
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.RemovalController
import app.lectrice.feature.library.BookSheet
import app.lectrice.feature.library.IncomingConfirm
import app.lectrice.feature.reader.ExportBookState
import app.lectrice.feature.reader.NoteUi
import app.lectrice.feature.reader.ReaderWish
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** What happens when a PDF was added. Nobody but [ImportedBooks] is there to notice: these screens have no view models, so no library waits for it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = AppWithoutCore::class)
class ImportedBooksTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = AppForTests()
    private val player get() = app.player
    private val navigator get() = app.navigator
    private var window: TestWindow? = null
    private var files = 0

    private val nothing = PlaybackState()
    private val plays = PlaybackState(documentId = "a", status = PlaybackStatus.Playing, wasPlayed = true, title = "Calm Software", pageLabel = "265")
    private val rests = plays.copy(status = PlaybackStatus.Paused)
    private val openNote = NoteUi(3, "31", "Paragraph 3", note = null, isWriting = true, maxChars = 1_000, problem = null, opening = 1)

    private fun open(state: PlaybackState = nothing): TestWindow {
        player.state.value = state
        return TestWindow(app, compose, "w412dp-h800dp-xhdpi").also { window = it }
    }

    @After
    fun close() {
        window?.close()
        compose.waitForIdle()
    }

    private fun then(change: () -> Unit) {
        change()
        compose.waitForIdle()
    }

    private fun pass(ms: Long) = then { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)) }

    private fun show(screen: Screen) = then {
        navigator.resetTo(Screen.Library)
        if (screen is Screen.Reader) navigator.showBook(screen.documentId, ReaderWish.Look) else if (screen != Screen.Library) navigator.push(screen)
    }

    private fun begin(fromAnotherApp: Boolean): String = "new-${++files}".also { file -> then { app.imports.enqueue(PdfSource(file, fromAnotherApp = fromAnotherApp)) } }

    /** Adds a file, and answers its book. */
    private fun add(fromAnotherApp: Boolean, wasThere: Boolean = false): String = begin(fromAnotherApp).also { file -> then { app.files.isAdded(file, wasThere) } }

    /** What is said, and nothing is left to say. */
    private fun told(): AppMessage? = app.messages.seen.value.also { message -> if (message != null) then { app.messages.press(message) } }

    private fun added(book: String) = AppMessage.Added(book, "$book.pdf")

    // ===== the table =====

    /** The heard book is "a". */
    private val places = listOf(Screen.Library, Screen.Settings, Screen.Reader("a"), Screen.Reader("b"))

    private class Listening(val name: String, val state: PlaybackState, val isListenedTo: Boolean)

    private val listenings = listOf(
        Listening("nothing is heard", nothing, false),
        Listening("the heard book rests", rests, false),
        Listening("it plays", plays, true),
        Listening("it waits for a note", rests.copy(isWaiting = true), true),
        Listening("another one is about to play", rests.copy(onItsWay = OnItsWay("c", plays = true)), true),
        Listening("another one is only opened", rests.copy(onItsWay = OnItsWay("c", plays = false)), false),
    )

    @Test
    fun `a file from another app opens wherever somebody is, and one that was picked only in the library, while nobody listens`() {
        open()
        for (place in places) for (listening in listenings) for (fromAnotherApp in listOf(true, false)) for (wasThere in listOf(false, true)) {
            val case = "${if (fromAnotherApp) "from another app" else "picked"}, ${if (wasThere) "there before" else "new"}, in $place, ${listening.name}"
            player.state.value = listening.state
            show(place)
            val book = add(fromAnotherApp, wasThere)

            val opens = fromAnotherApp || (place == Screen.Library && !listening.isListenedTo)
            assertEquals(case, if (opens) Screen.Reader(book) else place, navigator.top)
            assertEquals(case, if (opens) null else if (wasThere) AppMessage.AlreadyThere(book) else added(book), told())
            assertEquals("$case: the reading goes on", listening.state to emptyList<String>(), player.state.value to player.pressed)
        }
    }

    @Test
    fun `Back from a book that opened by itself leads to where one was`() {
        open(plays)
        show(Screen.Settings)
        add(fromAnotherApp = true)
        then { navigator.pop() }
        assertEquals(listOf(Screen.Library, Screen.Settings), navigator.stack)
    }

    /** With somebody listening and without: also a file that was picked would open there otherwise. */
    @Test
    fun `it is only told while something covers the screen, the Listen view, the import menu or an export page is open, somebody types or another file is asked about`() {
        val window = open()
        val library = app.library
        val inTheWay = listOf<Triple<String, () -> Unit, () -> Unit>>(
            Triple("a question", { app.library = library.copy(incomingConfirm = IncomingConfirm(1, "other.pdf", isAudiobook = false)) }, { app.library = library }),
            Triple("a sheet", { app.library = library.copy(bookSheet = BookSheet("a", "Calm Software", "CS", 1, 1, 1)) }, { app.library = library }),
            Triple("the keyboard", { window.keyboard(300) }, { window.keyboard(0) }),
            Triple("a note", { show(Screen.Reader("b")); app.reader = { copy(note = openNote) } }, { app.reader = { this }; show(Screen.Library) }),
            Triple("the Listen view", ::openListenView, { app.reader = { this }; show(Screen.Library) }),
            Triple("the import menu", ::pressOpenPdf, ::pressOpenPdf),
            Triple("an export page", { show(Screen.Export("b")) }, { show(Screen.Library) }),
            Triple("an export page whose book is still read", { app.exportBook = ExportBookState(); show(Screen.Export("b")) }, { app.exportBook = ExportPagesForTests.book; show(Screen.Library) }),
            Triple("a file to ask about", { app.incoming.offer("content://sender/1", IncomingKind.Pdf, "other.pdf") }, { app.incoming.take(app.incoming.waiting.value.single().key) }),
        )
        for ((name, begins, ends) in inTheWay) for (fromAnotherApp in listOf(true, false)) for (listening in listOf(nothing, plays)) {
            player.state.value = listening
            then(begins)
            val before = navigator.top
            val book = add(fromAnotherApp)
            assertEquals(name, before, navigator.top)
            then(ends)
            assertEquals("$name: it doesn't open afterwards either", false, Screen.Reader(book) in navigator.stack)
            assertEquals(name, added(book), told())
        }
    }

    /** Opens its menu, and puts it away. */
    private fun pressOpenPdf() {
        compose.onNodeWithContentDescription("Open PDF").performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun openListenView() {
        app.reader = AppForTests.heardReader
        player.state.value = plays
        show(Screen.Reader("a"))
        compose.onNodeWithContentDescription("Open the Listen view", substring = true).performSemanticsAction(SemanticsActions.OnClick)
    }

    @Test
    fun `it is told also while the question about another file isn't there yet`() {
        open()
        val answer = CompletableDeferred<Boolean>()
        then { app.screens.ask { answer.await() } }
        val book = add(fromAnotherApp = true)
        assertEquals(Screen.Library to added(book), navigator.top to told())
        then { answer.complete(false) }
        assertEquals(Screen.Reader(add(fromAnotherApp = true)), navigator.top)
    }

    @Test
    fun `several files are only told, in one message`() {
        open()
        for (fromAnotherApp in listOf(true, false)) {
            val books = List(3) { begin(fromAnotherApp) }
            books.forEach { then { app.files.isAdded(it) } }
            assertEquals(Screen.Library to AppMessage.SeveralAdded(3), navigator.top to told())
        }
    }

    // ===== while nobody sees the app =====

    private fun remove(book: String) = then { MainScope().launch { app.removal.remove(book, "An Invented Book", deleteExports = false) } }

    /** Its button would lead to a book that isn't there. */
    @Test
    fun `what was told of a book goes with it when it is removed`() {
        open(plays)
        for (wasThere in listOf(false, true)) {
            val book = add(fromAnotherApp = false, wasThere)
            remove("another")
            assertEquals(if (wasThere) AppMessage.AlreadyThere(book) else added(book), app.messages.seen.value)
            remove(book)
            assertEquals(null, app.messages.seen.value)
        }
        assertEquals(Screen.Library, navigator.top)
    }

    /** In Android's own settings, where the app's storage has a window of its own. */
    @Test
    fun `a book that was removed before anybody was told of it is told of no more`() {
        val window = open()
        window.leave()
        val book = add(fromAnotherApp = true)
        remove(book)
        window.comeBack()
        assertEquals(Screen.Library to null, navigator.top to told())
    }

    private fun TestWindow.leave() = then { activity.pause().stop() }

    private fun TestWindow.comeBack() = then { activity.restart().start().resume() }

    @Test
    fun `a book that is ready while the app isn't in front opens when somebody comes back`() {
        val window = open(plays)
        show(Screen.Settings)
        window.leave()
        val shared = add(fromAnotherApp = true)
        assertEquals(Screen.Settings, navigator.top)
        window.comeBack()
        assertEquals(Screen.Reader(shared) to null, navigator.top to told())

        show(Screen.Library)
        player.state.value = rests
        window.leave()
        val picked = add(fromAnotherApp = false)
        window.comeBack()
        assertEquals(Screen.Reader(picked) to null, navigator.top to told())
    }

    @Test
    fun `but not over what is in the way by then`() {
        val window = open()
        window.leave()
        val picked = add(fromAnotherApp = false)
        player.state.value = plays
        window.comeBack()
        assertEquals("somebody has begun to listen on the lock screen", Screen.Library to added(picked), navigator.top to told())

        window.leave()
        val first = add(fromAnotherApp = true)
        val second = begin(fromAnotherApp = true)
        window.comeBack()
        assertEquals("another file comes", Screen.Library to added(first), navigator.top to told())
        then { app.files.isAdded(second) }
        assertEquals("which came when the first one was done", Screen.Reader(second) to null, navigator.top to told())

        show(Screen.Reader("b"))
        then { app.reader = { copy(note = openNote) } }
        window.leave()
        val shared = add(fromAnotherApp = true)
        window.comeBack()
        then { app.reader = { this } }
        assertEquals("the note was still open", Screen.Reader("b") to added(shared), navigator.top to told())
    }

    @Test
    fun `two books that were ready one after the other are told together`() {
        val window = open()
        window.leave()
        add(fromAnotherApp = true)
        add(fromAnotherApp = true)
        window.comeBack()
        assertEquals(Screen.Library to AppMessage.SeveralAdded(2), navigator.top to told())
    }

    @Test
    fun `a new start of the app knows nothing of what was added without it`() {
        val window = open()
        window.leave()
        add(fromAnotherApp = true)
        app.imported.startAnew()
        window.comeBack()
        assertEquals(Screen.Library to null, navigator.top to told())
    }

    // ===== a book that was here =====

    @Test
    fun `a removed book that is added again stays, and so do its reader and its settings`() {
        open()
        val scope = MainScope()
        then { scope.launch { app.removal.remove("new-1", "An Invented Book", deleteExports = false) } }
        val book = add(fromAnotherApp = true)
        assertEquals("new-1" to Screen.Reader(book), book to navigator.top)
        then { scope.launch { app.removal.remove("lamp", "The Lamp", deleteExports = false) } }
        assertEquals("another one is removed", Screen.Reader(book), navigator.top)
        pass(RemovalController.UNDO_WINDOW_MS + 1)
        assertEquals(listOf("lamp"), app.files.forgotten)
    }

    @Test
    fun `the player reads every added book again before anybody hears of it`() {
        open(plays)
        player.hasReadAgain = CompletableDeferred()
        val book = add(fromAnotherApp = true)
        assertEquals(listOf(book) to Screen.Library, player.readAgain to navigator.top)
        then { player.hasReadAgain.complete(Unit) }
        assertEquals(Screen.Reader(book), navigator.top)
    }

    @Test
    fun `the reader of a book tells the player itself, also one that is left meanwhile`() {
        open()
        val read = mutableListOf<String>()
        val named = mutableListOf<String>()
        val readers = listOf("new-1", "new-2", "other").map { book -> app.imported.isShown(book, readNameAgain = { named += book }) { read += book } }
        assertEquals(setOf("new-1", "new-2", "other"), app.imported.shownBooks)
        add(fromAnotherApp = false)
        assertEquals(listOf("new-1") to emptyList<String>(), read to player.readAgain)
        then { app.imported.readNamesAgain() }
        assertEquals("a restored backup asks all of them", listOf("new-1", "new-2", "other"), named)
        readers.forEach { it.close() }
        assertEquals(emptySet<String>(), app.imported.shownBooks)
        add(fromAnotherApp = false)
        assertEquals("a closed one isn't asked", listOf("new-1") to listOf("new-2"), read to player.readAgain)

        app.imported.isShown("new-3", readNameAgain = {}) { throw CancellationException("the reader was left") }
        add(fromAnotherApp = false)
        assertEquals("nothing after it is lost", Screen.Reader(add(fromAnotherApp = true)), navigator.top)
    }

    // ===== it can't be added =====

    @Test
    fun `a failure is told in a word where the library isn't seen, and only there`() {
        val window = open()
        for ((screen, word) in listOf(Screen.Library to null, Screen.Settings to AppMessage.NotAdded, Screen.Reader("b") to AppMessage.NotAdded)) {
            show(screen)
            val file = begin(fromAnotherApp = true)
            then { app.files.fails(file) }
            assertEquals("$screen", screen to word, navigator.top to app.messages.seen.value)
            pass(4_100)
        }
        window.leave()
        val file = begin(fromAnotherApp = true)
        then { app.files.fails(file) }
        window.comeBack()
        assertEquals("a notification has told it", null, app.messages.seen.value)
        assertEquals("the library has all of them", 4, app.imports.failures.value.size)
    }

    @Test
    fun `one that was given up is no news`() {
        open(plays)
        begin(fromAnotherApp = true)
        then { app.imports.cancel(app.imports.jobs.value.single().key) }
        assertEquals(Screen.Library to null, navigator.top to told())
    }
}
