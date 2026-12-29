package app.lectrice

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.core.graphics.Insets
import app.lectrice.core.model.Paper
import app.lectrice.core.model.PauseStyle
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.feature.library.BookSheet
import app.lectrice.feature.library.LibraryBanner
import app.lectrice.feature.reader.ExportBookState
import app.lectrice.feature.reader.ExportPage
import app.lectrice.feature.reader.ProgressKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** An audiobook of any book: the way there from the library, and the export page as a screen of its own. Leaves pictures. */
@RunWith(RobolectricTestRunner::class)
@Config(application = AppWithoutCore::class)
class ExportScreenTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = AppForTests()
    private var window: TestWindow? = null

    private val plays = PlaybackState(documentId = "a", status = PlaybackStatus.Playing, wasPlayed = true, title = "Calm Software", pageLabel = "265")
    private val sheet = BookSheet("row-5", "Invented Book 6", "IB", 5, libraryBytes = 4_000_000, audioBytes = 60_000_000)

    private fun open(qualifiers: String = "w412dp-h892dp-xhdpi", bars: Insets = Insets.of(0, 24, 0, 24)) {
        window = TestWindow(app, compose, qualifiers, bars)
    }

    @After
    fun close() {
        window?.close()
        window = null
        compose.waitForIdle()
    }

    private fun then(change: () -> Unit) {
        change()
        compose.waitForIdle()
    }

    private fun isSeen(words: String) = compose.onAllNodes(hasText(words, substring = true)).fetchSemanticsNodes().isNotEmpty()

    // ===== the line in the book sheet =====

    @Test
    fun `a book's sheet has a line that leads to its export page`() {
        open()
        then { app.library = app.library.copy(bookSheet = sheet) }
        compose.onNode(hasText("Export audiobook") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals("exportBook" to "row-5", app.libraryAsked.last())
    }

    @Test
    fun `without a voice the line says what is missing and leads nowhere`() {
        open()
        for (banner in listOf(LibraryBanner.VoiceNotInstalled, LibraryBanner.Downloading(38, "Fast", paused = false))) {
            then { app.library = app.library.copy(bookSheet = sheet, banner = banner) }
            assertEquals("$banner", true to 0, isSeen("Needs the voice") to compose.onAllNodes(hasText("Export audiobook") and hasClickAction()).fetchSemanticsNodes().size)
        }
        then { app.library = app.library.copy(banner = LibraryBanner.EngineFailed(lowMemory = false)) }
        assertEquals("it is there, and is tried again", false, isSeen("Needs the voice"))
    }

    // ===== the page =====

    private fun top(words: String) = compose.onNode(hasText(words) or hasContentDescription(words)).fetchSemanticsNode().boundsInRoot.top / compose.density.density

    @Test
    fun `it says which book it is about, below the status bar, in each of its states`() {
        open()
        then { app.navigator.push(Screen.Export("b")) }
        for ((name, state) in ExportPagesForTests.all) {
            then { app.export = state }
            assertTrue("$name: ${top("Back")}", isSeen("Another Invented Book") && top("Back") >= 24)
        }
    }

    @Test
    fun `while its book is read there is a way back, and a book whose text is made anew says so`() {
        open()
        then { app.exportBook = ExportBookState() }
        then { app.navigator.push(Screen.Export("b")) }
        assertEquals(1 to false, compose.onAllNodes(hasContentDescription("Back") and hasClickAction()).fetchSemanticsNodes().size to isSeen("Updating this book’s text"))
        then { app.exportBook = ExportBookState("Another Invented Book", isUpdating = true) }
        assertEquals(true to true, isSeen("Another Invented Book") to isSeen("Updating this book’s text"))
        compose.onRoot().picture("export-updating")
    }

    @Test
    fun `it says which pauses a new file gets, and that a finished one keeps its own`() {
        open()
        then { app.navigator.push(Screen.Export("b")) }
        for ((pauses, words) in mapOf(PauseStyle.Short to "Short", PauseStyle.Natural to "Natural", PauseStyle.Long to "Long")) {
            then { app.export = ExportPagesForTests.choose.copy(pauses = pauses) }
            assertTrue(words, isSeen("The pauses are those of your settings: $words."))
        }
        then { app.export = ExportPagesForTests.choose.copy(goesOnWithFile = true) }
        assertFalse("an unfinished file goes on with its own", isSeen("The pauses are"))
        then { app.export = ExportPagesForTests.all.getValue("ready") }
        assertTrue(isSeen("This audiobook keeps the pauses it was made with."))
    }

    @Test
    fun `a finished file says how many sentences are missing`() {
        open()
        then { app.navigator.push(Screen.Export("b")) }
        val ready = ExportPagesForTests.all.getValue("ready")
        val page = ready.page as ExportPage.Done
        for ((count, words) in listOf(0 to null, 1 to "1 sentence could not be read.", 1_200 to "1,200 sentences could not be read.")) {
            then { app.export = ready.copy(page = page.copy(export = page.export.copy(sentencesLeftOut = count))) }
            assertEquals("$count", words != null, isSeen(words ?: "could not be read"))
        }
    }

    @Test
    fun `an export that is paused says so and why, and can be cancelled whatever paused it`() {
        open()
        then { app.navigator.push(Screen.Export("b")) }
        val running = ExportPagesForTests.all.getValue("running")
        val progress = running.page as ExportPage.Progress
        val words = mapOf(
            ProgressKind.PausedByUser to listOf("Paused · 42\u00A0%"),
            ProgressKind.PausedUnreadable to listOf("Paused · 42\u00A0%", "The voice could not read three sentences in a row. The finished parts are kept."),
            ProgressKind.PausedNoVoice to listOf("Waiting for the voice · 42\u00A0%", "It continues by itself when the voice is there."),
            ProgressKind.PausedTimeLimit to listOf("Paused · 42\u00A0%", "It continues when you open Lectrice."),
            ProgressKind.PausedHeat to listOf("Paused · 42\u00A0%", "It continues when it cools down."),
            ProgressKind.PausedBattery to listOf("Paused · 42\u00A0%", "It continues while charging."),
        )
        for ((kind, lines) in words) {
            then { app.export = running.copy(page = progress.copy(kind = kind)) }
            assertEquals("$kind", lines.map { true }, lines.map(::isSeen))
            assertFalse("$kind", isSeen("Exporting"))
            // On a hot phone it would be paused again at once.
            for ((button, isThere) in listOf("Continue" to (kind != ProgressKind.PausedHeat), "Cancel export" to true)) {
                assertEquals("$kind: $button", if (isThere) 1 else 0, compose.onAllNodes(hasText(button, substring = true) and hasClickAction()).fetchSemanticsNodes().size)
            }
        }
    }

    @Test
    fun `no line ends between a number and its percent sign, whatever the size of the letters`() {
        open("w360dp-h640dp-xhdpi")
        then { app.navigator.push(Screen.Export("b")) }
        val running = ExportPagesForTests.all.getValue("running")
        val progress = running.page as ExportPage.Progress
        for (scale in listOf(1f, 1.3f, 1.5f, 1.8f, 2f)) for (kind in listOf(ProgressKind.Running, ProgressKind.PausedByUser, ProgressKind.PausedNoVoice)) {
            then { app.fontScale = scale; app.export = running.copy(page = progress.copy(kind = kind)) }
            val node = compose.onNode(hasText("%", substring = true), useUnmergedTree = true).fetchSemanticsNode()
            val layout = mutableListOf<TextLayoutResult>().also { node.config[SemanticsActions.GetTextLayoutResult].action!!(it) }.single()
            val lines = (0 until layout.lineCount).map { layout.layoutInput.text.text.substring(layout.getLineStart(it), layout.getLineEnd(it)) }
            assertTrue("$kind at $scale: $lines", lines.none { it.trim().startsWith("%") })
        }
    }

    /** With three buttons at the side of a turned phone. */
    @Test
    fun `nothing of it stands behind Android's bar at the side`() {
        open("w892dp-h412dp-land-xhdpi", Insets.of(0, 24, 48, 0))
        then { app.navigator.push(Screen.Export("b")) }
        for ((name, state) in ExportPagesForTests.all) {
            then { app.export = state }
            compose.onRoot().picture("export-turned-$name")
            val right = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().maxOf { it.boundsInRoot.right } / compose.density.density
            assertTrue("$name: $right", right <= 892 - 48)
        }
    }

    /** How much of a button is seen, in dp. */
    private fun seen(button: String): Float = compose.onNode(hasText(button, substring = true) and hasClickAction()).fetchSemanticsNode().boundsInRoot.height / compose.density.density

    @Test
    fun `with large letters on a small phone every choice and every button can still be reached`() {
        for (size in listOf("w360dp-h640dp-xhdpi", "w892dp-h412dp-land-xhdpi")) {
            open(size)
            app.fontScale = 2f
            then { app.player.state.value = plays; app.navigator.push(Screen.Export("b")) }
            for ((name, first, last) in listOf(Triple("choose", "Heart", "Start export"), Triple("no-space", "Heart", "Free up space"), Triple("part", "1. An Invented Chapter", "Start export"))) {
                then { app.export = ExportPagesForTests.all.getValue(name).copy(rangeFrom = 0) }
                compose.onRoot().picture("export-small-${size.substring(1, 4)}-$name-top")
                assertTrue("$size $name: ${seen(first)}", seen(first) >= 24)
                compose.scrollToEnd()
                compose.onRoot().picture("export-small-${size.substring(1, 4)}-$name-end")
                assertTrue("$size $name: ${seen(last)}", seen(last) >= 48)
                // The next one begins at its top again.
                then { app.export = ExportPagesForTests.all.getValue("running") }
            }
            then { app.navigator.resetTo(Screen.Library) }
            close()
        }
    }

    // ===== pictures =====

    @Test
    fun pictures() {
        for (size in listOf("w360dp-h640dp-xhdpi", "w412dp-h892dp-xhdpi")) {
            open(size)
            for (scale in listOf(1f, 2f)) for (paper in listOf(Paper.Light, Paper.Dark, Paper.StrongDark)) for (isPlaying in listOf(false, true)) {
                app.fontScale = scale
                app.paper = paper
                app.player.state.value = if (isPlaying) plays else PlaybackState()
                val name = "export-${size.substring(1, 4)}-${(scale * 100).toInt()}-${paper.id}-${if (isPlaying) "player" else "alone"}"
                then { app.library = app.library.copy(bookSheet = sheet) }
                compose.onRoot().picture("$name-sheet")
                then { app.library = app.library.copy(bookSheet = null) }
                then { app.navigator.push(Screen.Export("b")) }
                for ((page, state) in ExportPagesForTests.all) {
                    then { app.export = state }
                    compose.onRoot().picture("$name-$page")
                }
                then { app.navigator.resetTo(Screen.Library) }
            }
            close()
        }
    }
}
