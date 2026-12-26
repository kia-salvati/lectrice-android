package app.lectrice.feature.reader

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.model.ColumnWidth
import app.lectrice.core.model.Letters
import app.lectrice.core.model.Lines
import app.lectrice.core.model.PageLook
import app.lectrice.core.model.Paper
import app.lectrice.core.model.ReadyPage
import app.lectrice.core.model.Spacing
import app.lectrice.core.model.TextSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.roundToInt

/** From the first frame with other letters on, the line in view stands where it stood. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h800dp-mdpi")
class PinchFramesTest {
    @get:Rule internal val frames = DrawnFrames()
    private var size by mutableStateOf(TextSize.L)
    private var look by mutableStateOf(PageLook())

    private inner class Page(list: LazyListState = LazyListState(firstVisibleItemIndex = 8, firstVisibleItemScrollOffset = 60), blocks: List<ReaderBlock> = testBlocks) {
        private val layouts = ReaderLayouts()
        private val keeper = LineKeeper(list, layouts)
        private val pinch = PinchSize({ size }, { size = it }, keeper::lineAt)

        init {
            frames.show {
                LectriceTheme(Paper.Light) {
                    val shape = rememberShownShape(TextShape(size, look), keeper, line = { pinch.line ?: keeper.lineAt(LINE_Y) }, onShown = pinch::shown)
                    TestReaderText(list, Modifier.fillMaxSize().pinchSize(pinch), shape = shape, layouts = layouts, blocks = blocks, onLaidOut = keeper::laidOut)
                }
            }
        }

        /** With the line at [LINE_Y] in its place. */
        fun assertOneStep(what: String, change: () -> Unit) {
            val line = checkNotNull(keeper.lineAt(LINE_Y))
            val before = frames.now
            assertOneStep(what, frames.during(change = change), before, line.blockIndex, checkNotNull(line.offset), line.y.roundToInt())
        }

        fun pinchTo(scale: Float) {
            pinch.begin(Offset(200f, LINE_Y))
            frames.during { pinch.move(scale) }
            assertOneStep("two fingers, $scale") { pinch.end() }
            assertEquals("the picture is no longer scaled", 1f, pinch.scale)
        }
    }

    @Test
    fun `two fingers, larger and smaller`() {
        val page = Page()
        page.pinchTo(1.65f)
        assertEquals("19 × 1.65 is 31", TextSize.XXXL, size)
        page.pinchTo(0.4f)
        assertEquals(TextSize.S, size)
        page.pinchTo(3f)
        assertEquals(TextSize.Largest, size)
    }

    @Test
    fun `every choice of the page look`() {
        val page = Page()
        page.assertOneStep("A+") { size = TextSize.XL }
        page.assertOneStep("A−") { size = TextSize.M }
        page.assertOneStep("the largest") { size = TextSize.Largest }
        page.assertOneStep("the smallest") { size = TextSize.S }
        page.assertOneStep("letters") { look = look.copy(letters = Letters.Dyslexic) }
        page.assertOneStep("lines") { look = look.copy(lines = Lines.Wider) }
        page.assertOneStep("spacing") { look = look.copy(spacing = Spacing.Wider) }
        page.assertOneStep("width") { look = look.copy(width = ColumnWidth.Narrow) }
        page.assertOneStep("a ready page") { look = ReadyPage.ClearLetters.on(look) }
        page.assertOneStep("the usual page") { look = PageLook() }
    }

    /** Its height changes by several screens, so the place in the list is far behind it when the letters get small. */
    @Test
    fun `a line deep in a very long paragraph, in the middle of a long book`() {
        val book = testBook(3_000).map { if (it.index == 1_500) it.copy(sentences = it.sentences + List(40) { more -> it.sentences[1].copy(id = 10_000 + more) }) else it }
        size = TextSize.Largest
        val page = Page(LazyListState(firstVisibleItemIndex = 1_500, firstVisibleItemScrollOffset = 9_000), book)
        page.assertOneStep("the smallest") { size = TextSize.S }
        page.assertOneStep("the largest") { size = TextSize.Largest }
        page.pinchTo(0.6f)
    }

    /** The first and the last line of the book can't leave the edge, so the line goes as far as it can, and that in one step, too. */
    @Test
    fun `at the beginning and at the end of the book`() {
        for (list in listOf(LazyListState(), LazyListState(firstVisibleItemIndex = 19))) {
            size = TextSize.L
            Page(list)
            for (to in listOf(TextSize.Largest, TextSize.S, TextSize.L)) {
                val before = frames.now
                val new = frames.during { size = to }.filter { it != before }
                assertEquals("$to: $new", 1, new.size)
                assertTrue("nothing is empty", new.single().first().lines.values.first() <= 0 && new.single().last().lines.values.last() > 600)
            }
        }
    }

    private companion object {
        const val LINE_Y = 280f
    }
}
