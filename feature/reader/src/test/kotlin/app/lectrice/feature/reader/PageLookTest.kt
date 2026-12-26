package app.lectrice.feature.reader

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.model.ColumnWidth
import app.lectrice.core.model.Letters
import app.lectrice.core.model.Lines
import app.lectrice.core.model.PageLook
import app.lectrice.core.model.Paper
import app.lectrice.core.model.ReadyPage
import app.lectrice.core.model.Spacing
import app.lectrice.core.model.TextSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The line in view stays where it is, whatever the letters do, and two fingers change nothing but the size. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h800dp-mdpi")
class PageLookTest {
    @get:Rule val compose = createComposeRule()
    private val list = LazyListState(firstVisibleItemIndex = 8, firstVisibleItemScrollOffset = 60)
    private val layouts = ReaderLayouts()
    private val keeper = LineKeeper(list, layouts)
    private var size by mutableStateOf(TextSize.L)
    private var look by mutableStateOf(PageLook())
    private val taps = mutableListOf<Int>()
    private val holds = mutableListOf<Int>()
    private val pinch = PinchSize({ size }, { size = it }, keeper::lineAt)

    private lateinit var scope: CoroutineScope

    @Before
    fun show() = compose.setContent {
        scope = rememberCoroutineScope()
        LectriceTheme(Paper.Light) {
            val shape = rememberShownShape(TextShape(size, look), keeper, line = { pinch.line ?: keeper.lineAt(LINE_Y) }, onShown = pinch::shown)
            val handlers = remember { ReaderTextHandlers({ taps += it }, {}, { sentence, _ -> holds += sentence }, {}, {}, {}, {}, {}, {}) }
            TestReaderText(list, Modifier.fillMaxSize().pinchSize(pinch), shape = shape, layouts = layouts, handlers = handlers, onLaidOut = keeper::laidOut)
        }
    }

    /** How far the line at [y] moves while [change] is made. */
    private fun moved(y: Float, change: () -> Unit): Float {
        val before = checkNotNull(compose.runOnIdle { keeper.lineAt(y) })
        change()
        compose.waitForIdle()
        return compose.runOnIdle {
            val item = list.layoutInfo.visibleItemsInfo.first { it.index == before.blockIndex }
            item.offset - list.layoutInfo.viewportStartOffset + checkNotNull(layouts.lineTop(before.blockIndex, checkNotNull(before.offset))) - before.y
        }
    }

    @Test
    fun `a line that a scrolling finger kept from its place is not brought back by a later change`() {
        val finger = scope.launch { list.scroll(MutatePriority.UserInput) { awaitCancellation() } }
        compose.waitForIdle()
        size = TextSize.XL
        compose.waitForIdle()
        finger.cancel()
        scope.launch { list.scrollToItem(14, 40) }
        compose.waitForIdle()

        size = TextSize.XXL
        compose.waitForIdle()

        compose.runOnIdle { assertTrue("block ${list.firstVisibleItemIndex}", list.firstVisibleItemIndex in 13..15) }
    }

    @Test
    fun `every change of the look leaves the line in its place`() {
        val changes = listOf<() -> Unit>(
            { size = TextSize.Largest }, { size = TextSize.S }, { size = TextSize.XL },
            { look = look.copy(letters = Letters.Dyslexic) }, { look = look.copy(lines = Lines.Wider) }, { look = look.copy(spacing = Spacing.Wider) },
            { look = look.copy(width = ColumnWidth.Narrow) }, { look = ReadyPage.ClearLetters.on(look) }, { look = PageLook() },
        )
        changes.forEachIndexed { index, change ->
            val distance = moved(LINE_Y, change)
            assertTrue("change $index moved it by $distance", distance in -1f..1f)
        }
    }

    /** Two fingers on both sides of [center], from [from] to [to] pixels apart. */
    private fun pinch(center: Offset, from: Float, to: Float, lift: Boolean = true) = compose.onRoot().performTouchInput {
        down(0, center - Offset(0f, from / 2))
        down(1, center + Offset(0f, from / 2))
        repeat(STEPS) { step ->
            val half = (from + (to - from) * (step + 1) / STEPS) / 2
            updatePointerTo(0, center - Offset(0f, half))
            updatePointerTo(1, center + Offset(0f, half))
            move()
        }
        if (lift) {
            up(0)
            up(1)
        }
    }

    @Test
    fun `two fingers set the nearest size, and the line between them stays`() {
        val distance = moved(300f) { pinch(Offset(200f, 300f), from = 200f, to = 330f) }
        assertEquals("19 × 1.65 is 31", TextSize.XXXL, size)
        assertTrue("moved by $distance", distance in -1f..1f)
        assertEquals("the picture is no longer scaled", 1f, compose.runOnIdle { pinch.scale })
    }

    @Test
    fun `while the fingers move, only the picture is scaled`() {
        pinch(Offset(200f, 300f), from = 200f, to = 300f, lift = false)
        compose.runOnIdle { assertEquals(TextSize.L to 1.5f, size to pinch.scale) }
        compose.onRoot().performTouchInput { up(0); up(1) }
        compose.runOnIdle { assertEquals(TextSize.XXL to 1f, size to pinch.scale) }
    }

    @Test
    fun `it ends at the smallest and the largest size`() {
        pinch(Offset(200f, 400f), from = 100f, to = 700f)
        compose.runOnIdle { assertEquals(TextSize.Largest, size) }
        pinch(Offset(200f, 400f), from = 700f, to = 20f)
        compose.runOnIdle { assertEquals(TextSize.S, size) }
    }

    @Test
    fun `a pinch is no tap, no hold and no scroll`() {
        val place = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset
        compose.onRoot().performTouchInput {
            down(0, IN_TEXT)
            down(1, IN_TEXT + Offset(0f, 100f))
        }
        compose.mainClock.advanceTimeBy(HOLD_MS)
        compose.onRoot().performTouchInput {
            // Both go up together, as in a scroll.
            repeat(STEPS) {
                updatePointerBy(0, Offset(0f, -10f))
                updatePointerBy(1, Offset(0f, -10f))
                move()
            }
            up(1)
            // The finger that is left doesn't scroll either.
            repeat(STEPS) { moveBy(0, Offset(0f, -10f)) }
            up(0)
        }
        compose.runOnIdle {
            assertEquals(TextSize.L, size)
            assertEquals(emptyList<Int>() to emptyList<Int>(), taps to holds)
            assertEquals(place, list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset)
            assertNull("nothing to say", pinch.result)
        }
    }

    @Test
    fun `one finger still taps, holds and scrolls`() {
        compose.onRoot().performTouchInput { down(IN_TEXT); up() }
        compose.runOnIdle { assertEquals(1 to 0, taps.size to holds.size) }
        compose.onRoot().performTouchInput { down(IN_TEXT) }
        compose.mainClock.advanceTimeBy(HOLD_MS)
        compose.onRoot().performTouchInput { up() }
        compose.runOnIdle { assertEquals(1 to 1, taps.size to holds.size) }
        compose.onRoot().performTouchInput { down(Offset(200f, 600f)); repeat(STEPS) { moveBy(Offset(0f, -40f)) }; up() }
        compose.runOnIdle { assertTrue(list.firstVisibleItemIndex > 8) }
    }

    @Test
    fun `the new size is shown for a moment`() {
        compose.mainClock.autoAdvance = false
        pinch(Offset(200f, 300f), from = 200f, to = 240f)
        compose.mainClock.advanceTimeByFrame()
        assertNotNull(pinch.result)
        assertEquals(116, pinch.result?.size?.percent)
        compose.mainClock.autoAdvance = true
    }

    private companion object {
        const val LINE_Y = 280f
        const val STEPS = 20
        const val HOLD_MS = 1_000L

        /** Not between two paragraphs, where nothing can be tapped. */
        val IN_TEXT = Offset(200f, 200f)
    }
}
