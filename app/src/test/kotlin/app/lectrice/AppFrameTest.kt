package app.lectrice

import android.graphics.Bitmap
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.OnItsWay
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.SleepTimer
import app.lectrice.feature.library.ImportError
import app.lectrice.feature.library.IncomingConfirm
import app.lectrice.feature.library.RenameBook
import app.lectrice.feature.reader.ReaderWish
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The small player above the screens: when it is there, what a press does, and that it stands still while the screens change. */
@RunWith(RobolectricTestRunner::class)
@Config(application = AppWithoutCore::class)
class AppFrameTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = AppForTests()
    private val player get() = app.player
    private val navigator get() = app.navigator
    private var window: TestWindow? = null

    private val plays = PlaybackState(documentId = "a", status = PlaybackStatus.Playing, wasPlayed = true, title = "Calm Software", pageLabel = "265")
    private val rests = plays.copy(status = PlaybackStatus.Paused)

    private fun open(state: PlaybackState = plays): TestWindow {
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

    private val group = hasContentDescription("Player")

    private fun playerNode(): SemanticsNode? = compose.onAllNodes(group).fetchSemanticsNodes().singleOrNull()

    private fun isThere(): Boolean = playerNode() != null

    private fun press(words: String) = compose.onNode((hasContentDescription(words, substring = true) or hasText(words)) and hasClickAction() and hasAnyAncestor(group)).performSemanticsAction(SemanticsActions.OnClick).also { compose.waitForIdle() }

    private val everyScreen = listOf(Screen.Library, Screen.Reader("b"), Screen.Settings, Screen.Words, Screen.ChooseModel, Screen.Download, Screen.ModelPage, Screen.Storage(), Screen.Export("b"), Screen.Licenses, Screen.ComputerHelper)

    private fun show(screen: Screen) = then {
        navigator.resetTo(Screen.Library)
        if (screen is Screen.Reader) navigator.showBook(screen.documentId, ReaderWish.Look) else if (screen != Screen.Library) navigator.push(screen)
    }

    @Test
    fun `it is on every screen but the heard book's own and Welcome`() {
        open()
        for (state in listOf(plays, rests, plays.copy(status = PlaybackStatus.Finished), plays.copy(status = PlaybackStatus.VoiceFailed), plays.copy(status = PlaybackStatus.CatchingUp))) {
            then { player.state.value = state }
            for (screen in everyScreen) {
                show(screen)
                assertTrue("${state.status} on $screen", isThere())
            }
            show(Screen.Reader("a"))
            assertEquals("${state.status}: its own reader has the pill", false, isThere())
            show(Screen.Welcome)
            assertEquals(false, isThere())
        }
    }

    @Test
    fun `a book that was only opened doesn't bring it, nor does none`() {
        open()
        for (state in listOf(PlaybackState(), rests.copy(wasPlayed = false), PlaybackState(wasPlayed = true))) {
            then { player.state.value = state }
            for (screen in everyScreen) {
                show(screen)
                assertEquals("$state on $screen", false, isThere())
            }
        }
    }

    @Test
    fun `it goes with the book that is removed`() {
        open(rests)
        show(Screen.Licenses)
        val isDrawn = { compose.onRoot().captureToImage().toPixelMap()[(12 + 5) * density.toInt(), PLAYER_MIDDLE * density.toInt()] == LIGHT_PANEL }
        assertTrue(isThere() && isDrawn())
        then { player.state.value = PlaybackState() }
        assertEquals("for TalkBack and for the eye", false to false, isThere() to isDrawn())
    }

    /** It would have the room twice. */
    @Test
    fun `every screen is told how much the player takes, but the reader, which makes its own room`() {
        open()
        everyScreen.forEach(::show)
        assertEquals(everyScreen.associateWith { if (it is Screen.Reader) 0.dp else 80.dp }, app.rooms)
        then { player.state.value = PlaybackState() }
        assertEquals("the one that is seen", 0.dp, app.rooms[Screen.ComputerHelper])
    }

    // ===== covered =====

    @Test
    fun `a sheet and a question hide it, and it comes back`() {
        open()
        val whole = app.library
        for (covered in listOf(whole.copy(incomingConfirm = IncomingConfirm(1, "invented.pdf", isAudiobook = false)), whole.copy(rename = RenameBook("row-1", "Invented Book 2", pdfName = null)), whole.copy(importErrors = listOf(ImportError(ErrorName.PdfInvalid, "invented.pdf", bytes = null))))) {
            then { app.library = covered }
            assertEquals("$covered", false, isThere())
            then { app.library = whole }
            assertTrue(isThere())
        }
    }

    @Test
    fun `the page behind a question doesn't move, also while the keyboard is up`() {
        open()
        show(Screen.Storage())
        then { compose.scrollToEnd() }
        val lastRow = { compose.onNodeWithText("Free up space on the phone").fetchSemanticsNode().boundsInRoot }
        val before = lastRow()
        then { app.storage = app.storage.copy(confirmDeleteAll = true) }
        then { window!!.keyboard(300) }
        assertEquals(before, lastRow())
        then { window!!.keyboard(0) }
        then { app.storage = app.storage.copy(confirmDeleteAll = false) }
        assertEquals(before, lastRow())
    }

    @Test
    fun `the keyboard hides it, and what is pinned stands on the keyboard`() {
        open()
        app.helper = app.helper.copy(pair = AppForTests.pairing.getValue("address"))
        show(Screen.ComputerHelper)
        val button = { compose.onNodeWithText("Continue").fetchSemanticsNode().boundsInRoot.bottom }
        assertTrue("above the player", button() <= playerNode()!!.boundsInRoot.top)

        then { window!!.keyboard(300) }
        assertEquals(false, isThere())
        val keyboard = compose.onRoot().fetchSemanticsNode().size.height - 300 * density
        assertTrue("${button()} on $keyboard", button() <= keyboard && button() > keyboard - 24 * density)

        then { window!!.keyboard(0) }
        assertTrue(isThere())
    }

    private val density get() = compose.density.density

    // ===== presses =====

    @Test
    fun `its buttons ask the player`() {
        open()
        press("Previous sentence")
        press("Pause")
        press("Next sentence")
        then { player.state.value = rests }
        press("Play")
        then { player.state.value = plays.copy(status = PlaybackStatus.Finished) }
        press("Start again")
        assertEquals(listOf("previous", "play or pause", "next", "play or pause", "play or pause"), player.pressed)
    }

    @Test
    fun `a press on the words leads to the heard book, from anywhere`() {
        open()
        val told = mutableListOf<String>()
        app.onOpened = told::add
        for (screen in everyScreen) {
            show(screen)
            told.clear()
            press("Back to")
            assertEquals("from $screen", Screen.Reader("a"), navigator.top)
            assertEquals("its reader brings the sentence into view", listOf("a"), told)
        }
    }

    @Test
    fun `from a page above the heard book it leads back to its reader`() {
        open()
        show(Screen.Reader("a"))
        then { navigator.push(Screen.ComputerHelper) }
        press("Back to")
        assertEquals(listOf(Screen.Library, Screen.Reader("a")), navigator.stack)
        assertTrue(navigator.lastWasBack)
    }

    @Test
    fun `at the end of the book there is a way to the library, but not in it`() {
        open(plays.copy(status = PlaybackStatus.Finished))
        assertEquals(0, compose.onAllNodes(hasText("Library") and hasAnyAncestor(group)).fetchSemanticsNodes().size)
        show(Screen.Licenses)
        press("Library")
        assertEquals(listOf(Screen.Library), navigator.stack)
    }

    @Test
    fun `the sleep timer's moon is on it`() {
        open(plays.copy(sleep = SleepTimer.EndOfChapter))
        show(Screen.Settings)
        compose.onNodeWithContentDescription("sleep timer on", substring = true).assertExists()
    }

    // ===== while the screens change =====

    /** The middle of the player's place in each frame from [change] on, until some time after the new screen stands. */
    private fun framesOf(change: () -> Unit): List<ImageBitmap> {
        compose.mainClock.autoAdvance = false
        change()
        val frames = List(18) {
            compose.waitForIdle()
            compose.mainClock.advanceTimeByFrame()
            val whole = compose.onRoot().captureToImage().asAndroidBitmap()
            val (left, height) = (12 + 28) * density.toInt() to 40 * density.toInt()
            Bitmap.createBitmap(whole, left, PLAYER_MIDDLE * density.toInt() - height / 2, (412 - 84 - 28) * density.toInt() - left, height).asImageBitmap()
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        return frames
    }

    private fun ImageBitmap.pixels() = IntArray(width * height).also { readPixels(it) }.toList()

    /** Between two buttons it has its own colour; the page would be seen there if neither player were drawn. */
    private fun ImageBitmap.isFilled(): Boolean = toPixelMap()[(8 + 48 - 12 - 28 + 12) * density.toInt(), height / 2] == LIGHT_PANEL

    @Test
    fun `it stands still while the screens change`() {
        open(rests)
        show(Screen.Settings)
        val changes = listOf<Pair<String, () -> Unit>>(
            "forward" to { navigator.push(Screen.Storage()) },
            "to a book that is only shown" to { player.state.value = rests.copy(isWaiting = true); navigator.showBook("b", ReaderWish.Look) },
            "back" to { navigator.pop() },
        )
        for ((name, change) in changes) assertEquals("$name: the same in each frame", 1, framesOf(change).map { it.pixels() }.toSet().size)
    }

    @Test
    fun `its place is never empty when the reader's own pill takes it, or gives it back`() {
        open(rests)
        val toTheHeardBook = framesOf { navigator.showBook("a", ReaderWish.Look) }
        assertEquals("the heard book opens", emptyList<Int>(), toTheHeardBook.indices.filterNot { toTheHeardBook[it].isFilled() })
        assertEquals(false, isThere())
        val back = framesOf { navigator.pop() }
        assertEquals("and is left", emptyList<Int>(), back.indices.filterNot { back[it].isFilled() })
        assertTrue(isThere())
    }

    /** The heard book gives way in a moment, so its Play mustn't be there for a finger that is still on its way. */
    @Test
    fun `while another book opens and nobody listens, the player is still drawn but can't be pressed`() {
        open(rests)
        app.onOpened = { player.state.value = rests.copy(onItsWay = OnItsWay("b", plays = false)) }
        compose.mainClock.autoAdvance = false
        navigator.showBook("b", ReaderWish.Look)
        repeat(4) {
            compose.waitForIdle()
            compose.mainClock.advanceTimeByFrame()
        }
        assertEquals("for TalkBack it is gone at once", false, isThere())
        for (x in listOf(40, 90, 130, 250)) compose.onRoot().performTouchInput { click(Offset(x * density, PLAYER_MIDDLE * density)) }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(emptyList<String>(), player.pressed)
        assertEquals(listOf(Screen.Library, Screen.Reader("b")), navigator.stack)
        assertEquals("the reader has its own pill now", false, isThere())
        compose.onNodeWithContentDescription("Previous sentence").assertExists()

        then { player.state.value = rests.copy(documentId = "b", wasPlayed = false) }
        assertEquals(false, isThere())
        then { player.state.value = rests }
        assertTrue("the book couldn't be opened", isThere())
    }

    @Test
    fun `an opening that isn't told to the player yet doesn't show it either`() {
        assertEquals(false, rests.hasSmallPlayerOn(Screen.Reader("b"), isJustOpened = true))
        assertEquals("somebody listens, so the book is only shown", true, plays.hasSmallPlayerOn(Screen.Reader("b"), isJustOpened = true))
        assertEquals(false, plays.copy(onItsWay = null).hasSmallPlayerOn(Screen.Reader("a"), isJustOpened = true))
    }

    @Test
    fun `when the shown book becomes the heard one its pill comes in the same frame`() {
        open()
        show(Screen.Reader("b"))
        compose.onNodeWithText("Listen to", substring = true).assertExists()
        val frames = framesOf { player.state.value = rests.copy(documentId = "b") }
        assertEquals(emptyList<Int>(), frames.indices.filterNot { frames[it].isFilled() })
        assertEquals(false, isThere())
        assertEquals(0, compose.onAllNodes(hasText("Listen to", substring = true)).fetchSemanticsNodes().size)
    }

    @Test
    fun `beside the round button it is shorter, and grows as another screen comes in`() {
        open()
        val right = { playerNode()!!.boundsInRoot.right / density }
        assertEquals(412f - 84, right(), 1f)
        compose.mainClock.autoAdvance = false
        navigator.push(Screen.Settings)
        val edges = List(18) {
            compose.waitForIdle()
            compose.mainClock.advanceTimeByFrame()
            right()
        }
        compose.mainClock.autoAdvance = true
        assertEquals("never back", edges.sorted(), edges)
        assertTrue("in steps: $edges", edges.toSet().size > 5)
        assertEquals(412f - 12, edges.last(), 1f)
    }

    // ===== without a finger =====

    @Test
    fun `with a keyboard it comes after the screen`() {
        open()
        for (screen in listOf(Screen.Library, Screen.ComputerHelper)) {
            show(screen)
            val isInPlayer = generateSequence {
                compose.runOnUiThread { app.focus.moveFocus(FocusDirection.Next) }
                compose.waitForIdle()
                compose.onAllNodes(isFocused() and hasAnyAncestor(group)).fetchSemanticsNodes().isNotEmpty()
            }.take(40).toList()
            val before = isInPlayer.takeWhile { !it }.size
            assertTrue("$screen: $isInPlayer", before in 1..35 && isInPlayer.drop(before).take(4).all { it } && !isInPlayer[before + 4])
        }
    }

    private companion object {
        /** Of the small player and of the reader's pill, on white. */
        val LIGHT_PANEL = Color(0xFFF3F3EF)

        /** On a screen 800 dp high, above Android's bar. */
        const val PLAYER_MIDDLE = 800 - 24 - 12 - 28
    }
}
