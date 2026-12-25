package app.lectrice.feature.reader

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.model.ColumnWidth
import app.lectrice.core.model.PageLook
import app.lectrice.core.model.Paper
import app.lectrice.core.model.TextSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** How wide the lines are, on phones held upright and on their side, and on a tablet. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h900dp-mdpi")
class ReaderTextWidthTest {
    @get:Rule val compose = createComposeRule()
    private val list = LazyListState()

    private fun show(width: Dp, cutout: PaddingValues = PaddingValues(), column: ColumnWidth = ColumnWidth.Usual) = compose.setContent {
        LectriceTheme(Paper.Light) { Box(Modifier.size(width, HEIGHT)) { TestReaderText(list, contentPadding = cutout, shape = TextShape(TextSize.DEFAULT, PageLook(width = column))) } }
    }

    private fun line() = compose.onNodeWithText("Paragraph 0", substring = true).getBoundsInRoot()

    @Test
    fun `upright, the text goes from margin to margin`() {
        show(412.dp)
        assertEquals(16.dp, line().left)
        assertEquals(380.dp, line().width)
    }

    @Test
    fun `on its side, a line is 640 wide at most, in the middle`() {
        show(868.dp)
        assertEquals(640.dp, line().width)
        assertEquals(114.dp, line().left)
    }

    @Test
    fun `on a tablet, too`() {
        show(1280.dp)
        assertEquals(640.dp, line().width)
        assertEquals(320.dp, line().left)
    }

    @Test
    fun `the narrow and the wide column have margins and a longest line of their own`() {
        var column by mutableStateOf(ColumnWidth.Narrow)
        var width by mutableStateOf(412.dp)
        compose.setContent {
            LectriceTheme(Paper.Light) { Box(Modifier.size(width, HEIGHT)) { TestReaderText(list, shape = TextShape(TextSize.DEFAULT, PageLook(width = column))) } }
        }
        val lines = listOf(ColumnWidth.Narrow, ColumnWidth.Wide).flatMap { choice ->
            listOf(412.dp, 1280.dp).map { screen ->
                column = choice
                width = screen
                compose.waitForIdle()
                line().left to line().width
            }
        }
        assertEquals(listOf(28.dp to 356.dp, 380.dp to 520.dp, 8.dp to 396.dp, 240.dp to 800.dp), lines)
    }

    @Test
    fun `beside a camera, the middle is that of the free part`() {
        show(868.dp, PaddingValues(start = 40.dp))
        assertEquals(640.dp, line().width)
        assertEquals(134.dp, line().left)
    }

    @Test
    fun `a finger on the free side scrolls the text`() {
        show(1280.dp)
        compose.onRoot().performTouchInput { down(Offset(20f, 350f)); repeat(10) { moveBy(Offset(0f, -30f)) }; up() }
        compose.runOnIdle { assertTrue(list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0) }
    }

    private companion object {
        val HEIGHT = 400.dp
    }
}
