package app.lectrice

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import app.lectrice.feature.library.LibraryUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The first screen of a new user, and of one who has restored a backup. Leaves pictures. */
@RunWith(RobolectricTestRunner::class)
@Config(application = AppWithoutCore::class)
class EmptyLibraryTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = AppForTests()

    private fun eachSize(scales: List<Float>, check: (name: String) -> Unit) {
        for ((size, qualifiers) in mapOf("upright" to "w360dp-h640dp-xhdpi", "side" to "w740dp-h360dp-land-xhdpi")) for (waiting in listOf(0, 3)) {
            app.library = LibraryUiState(loading = false, waitingBooks = waiting)
            TestWindow(app, compose, qualifiers).use {
                for (scale in scales) {
                    app.fontScale = scale
                    compose.waitForIdle()
                    val name = "empty-$size-${(scale * 100).toInt()}-$waiting"
                    compose.onRoot().picture(name)
                    check(name)
                }
            }
            compose.waitForIdle()
        }
    }

    private val firstLine = "Open a PDF to start listening"
    private val lastLine get() = if (app.library.waitingBooks > 0) "wait for their PDF" else "PDFs with a text layer"

    private fun node(words: String): SemanticsNode = compose.onNodeWithText(words, substring = true).fetchSemanticsNode()
    private fun button(): Rect = compose.onNode(hasContentDescription("Open PDF", substring = true) and hasClickAction()).fetchSemanticsNode().boundsInRoot
    private fun SemanticsNode.isWhole() = boundsInRoot.height >= size.height - 1

    @Test
    fun `with large letters all of it can be read, and the round button covers none of it at the end`() = eachSize(listOf(1f, 1.5f, 2f)) { name ->
        compose.onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -20_000f) }
        compose.waitForIdle()
        assertTrue("$name: $firstLine", node(firstLine).isWhole())
        compose.scrollToEnd()
        compose.onRoot().picture("$name-end")
        val last = node(lastLine)
        assertTrue("$name: $lastLine ${last.boundsInRoot}", last.isWhole() && last.size.height >= 14 * compose.density.density)
        assertTrue("$name: ${last.boundsInRoot} behind ${button()}", !last.boundsInRoot.overlaps(button()))
    }

    /** As it was drawn: in the middle between the header and the bottom. On a turned phone the long line about a backup would stand under the button there. */
    @Test
    fun `with usual letters it stands in the middle`() = eachSize(listOf(1f)) { name ->
        if (name == "empty-side-100-3") return@eachSize
        val top = compose.onNode(hasText("Lectrice")).fetchSemanticsNode().boundsInRoot
        val above = node(firstLine).boundsInRoot.top - (top.top + top.bottom) / 2 - 28 * compose.density.density
        val below = compose.onRoot().fetchSemanticsNode().boundsInRoot.bottom - node(lastLine).boundsInRoot.bottom
        assertEquals(name, above, below, 2 * compose.density.density)
    }
}
