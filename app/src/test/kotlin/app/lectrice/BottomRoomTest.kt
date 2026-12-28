package app.lectrice

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.core.graphics.Insets
import app.lectrice.core.model.Paper
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.feature.library.LibrarySnackbar
import app.lectrice.feature.reader.ReaderWish
import app.lectrice.feature.settings.LectriceWordsState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Nothing of any screen is lost behind the small player: what scrolls comes free of it at the end, what is pinned stands above it. Leaves pictures. */
@RunWith(RobolectricTestRunner::class)
@Config(application = AppWithoutCore::class)
class BottomRoomTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = AppForTests()
    private var window: TestWindow? = null

    /** [lastLine]: where the page goes on behind its pinned buttons, its end and the first of them. */
    private class Page(val name: String, val screen: Screen, val lastLine: Pair<String, String>? = null, val prepare: AppForTests.() -> Unit = {})

    private val pages = listOf(
        Page("library", Screen.Library),
        Page("library-message", Screen.Library) { library = library.copy(snackbar = LibrarySnackbar.Removed(listOf("Invented Book 3"))) },
        Page("reader", Screen.Reader("b")),
        Page("settings", Screen.Settings),
        Page("words", Screen.Words),
        Page("words-failed", Screen.Words) { words = LectriceWordsState(hasFailed = true) },
        Page("storage", Screen.Storage()),
        Page("storage-message", Screen.Storage()) { storage = storage.copy(message = "The audio cache is empty now.") },
        Page("licences", Screen.Licenses),
        Page("models", Screen.ModelPage),
        Page("choose", Screen.ChooseModel, "Wi-Fi recommended" to "Download 111 MB"),
        Page("importing", Screen.ChooseModel, "Wi-Fi recommended" to "Download 111 MB") { models = models.copy(importing = true, importingModel = "Fast · Kokoro 82M v1.0") },
        Page("download", Screen.Download, "You can leave this screen" to "Meanwhile, open a PDF") { models = models.copy(download = AppForTests.downloading) },
        Page("ready", Screen.Download, "This phone makes speech" to "Open a PDF") { models = models.copy(ready = true, readyModel = "Fast · Kokoro 82M v1.0", slowPhone = true) },
        Page("helper", Screen.ComputerHelper),
    ) + AppForTests.pairing.map { (name, step) -> Page("pair-$name", Screen.ComputerHelper) { helper = helper.copy(pair = step, found = AppForTests.found) } } +
        ExportPagesForTests.all.map { (name, state) -> Page("export-$name", Screen.Export("b")) { export = state } }

    private fun open(qualifiers: String, bars: Insets) {
        app.player.state.value = PlaybackState(documentId = "a", status = PlaybackStatus.Playing, wasPlayed = true, title = "A Long Invented Book about Calm Software", pageLabel = "265")
        window = TestWindow(app, compose, qualifiers, bars)
    }

    @After
    fun close() {
        window?.close()
        compose.waitForIdle()
    }

    private fun Page.show() {
        app.navigator.resetTo(Screen.Library)
        compose.waitForIdle()
        app.fillPages()
        app.prepare()
        if (screen is Screen.Reader) app.navigator.showBook(screen.documentId, ReaderWish.Look) else if (screen != Screen.Library) app.navigator.push(screen)
        compose.waitForIdle()
    }

    private val group = hasContentDescription("Player")
    private val isTextOrButton = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) or hasClickAction()

    private fun SemanticsNode.words() = config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } ?: config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()

    private fun Rect.meets(other: Rect) = minOf(right, other.right) - maxOf(left, other.left) > 1 && minOf(bottom, other.bottom) - maxOf(top, other.top) > 1

    /** What stands where the player is, now that everything is scrolled to its end. */
    private fun behindThePlayer(): List<String> {
        val player = compose.onNode(group).fetchSemanticsNode().boundsInRoot
        // Each text by itself, and as the button, row or message that it stands in.
        return listOf(true, false).flatMap { unmerged ->
            compose.onAllNodes(isTextOrButton and !group and !hasAnyAncestor(group), unmerged).fetchSemanticsNodes().filter { it.boundsInRoot.meets(player) }.mapNotNull { it.words() }
        }
    }

    private fun checkEachPage(size: String, bars: Insets = Insets.of(0, 24, 0, 24)) {
        val (width, height) = size.split("x")
        open("w${width}dp-h${height}dp-${if (width.toInt() > height.toInt()) "land-" else ""}xhdpi", bars)
        val lost = mutableListOf<String>()
        for (scale in listOf(1f, 2f)) for (page in pages) {
            app.fontScale = scale
            page.show()
            val name = "frame-$width-${(scale * 100).toInt()}-${page.name}"
            compose.onRoot().picture("$name-top")
            compose.scrollToEnd()
            compose.onRoot().picture("$name-end")
            lost += behindThePlayer().map { "$name: $it" }
            page.lastLine?.let { (line, button) ->
                val end = compose.onNodeWithText(line, substring = true, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.bottom
                val top = compose.onNode(hasText(button) and hasClickAction()).fetchSemanticsNode().boundsInRoot.top
                if (end > top) lost += "$name: $line behind $button"
            }
        }
        assertEquals(emptyList<String>(), lost)
    }

    @Test
    fun `on a narrow phone`() = checkEachPage("360x640")

    @Test
    fun `on a usual phone, with three buttons at the bottom`() = checkEachPage("412x892", Insets.of(0, 24, 0, 48))

    @Test
    fun `on its side, with three buttons at the side`() = checkEachPage("892x412", Insets.of(0, 24, 48, 0))

    @Test
    fun `pictures on other papers`() {
        open("w412dp-h892dp-xhdpi", Insets.of(0, 24, 0, 24))
        for (paper in listOf(Paper.Dark, Paper.StrongDark)) for (page in pages) {
            app.paper = paper
            page.show()
            compose.onRoot().picture("frame-${paper.id}-${page.name}")
        }
    }

    /** The menu of the round button stands above the player, too. */
    @Test
    fun `the import menu isn't behind it`() {
        open("w360dp-h640dp-xhdpi", Insets.of(0, 24, 0, 24))
        for (scale in listOf(1f, 2f)) {
            app.fontScale = scale
            compose.waitForIdle()
            compose.onNode(hasContentDescription("Open PDF", substring = true)).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!()
            compose.waitForIdle()
            compose.onRoot().picture("frame-menu-${(scale * 100).toInt()}")
            val lastRow = compose.onNodeWithText("Audiobook file", substring = true).fetchSemanticsNode().boundsInRoot
            val air = (compose.onNode(group).fetchSemanticsNode().boundsInRoot.top - lastRow.bottom) / compose.density.density
            assertTrue("$air dp at $scale", air >= 12)
            compose.onNode(hasContentDescription("Open PDF", substring = true)).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!()
        }
    }
}
