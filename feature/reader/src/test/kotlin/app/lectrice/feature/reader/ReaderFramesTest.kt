package app.lectrice.feature.reader

import android.view.MotionEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.model.Letters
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
import java.lang.reflect.Proxy

/** The whole screen of a long book, frame by frame: the text is never seen on its way to its place, and the page doesn't move under two fingers. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h800dp-mdpi")
class ReaderFramesTest {
    @get:Rule internal val frames = DrawnFrames()
    private val book = testBook(3_000)
    private var state by mutableStateOf(ReaderUiState(ReaderContent.Ready("The Invented Book", book, emptyList(), pageCount = 1_000, pageLabels = emptyMap())))
    private var window by mutableStateOf(UPRIGHT)
    private var fontScale by mutableStateOf(1f)
    private var isAway by mutableStateOf(false)
    private val actions = object : ReaderActions by nothingAsked<ReaderActions>() {
        override fun setTextSize(size: TextSize) {
            state = state.copy(textSize = size)
        }
    }

    private fun heardAt(sentenceId: Int) = state.copy(stand = Stand.Heard, startAt = LookAt(sentenceId / 3, sentenceId), currentSentenceId = sentenceId, currentBlockIndex = sentenceId / 3, currentPage = 4)

    private fun onlyShownAt(sentenceId: Int) = state.copy(stand = Stand.OnlyShown, startAt = LookAt(sentenceId / 3, sentenceId), currentSentenceId = null, currentBlockIndex = null)

    private fun open(first: ReaderUiState): List<List<DrawnParagraph>> {
        state = first
        return frames.show {
            val screens = rememberSaveableStateHolder()
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                LectriceTheme(Paper.Light) {
                    Box(Modifier.size(window)) {
                        if (!isAway) screens.SaveableStateProvider("reader") { ReaderScreen(state, actions, onBack = {}, listenOverLockScreen = false, onOnlyListening = {}, exportPage = {}) }
                    }
                }
            }
        }
    }

    private fun List<DrawnParagraph>.topOf(sentenceId: Int): Int? = firstOrNull { it.number == sentenceId / 3 }?.lineTop(startOf(sentenceId))

    private fun startOf(sentenceId: Int): Int = book[sentenceId / 3].sentences.take(sentenceId % 3).sumOf { it.text.length + 1 }

    /** One page, and [sentenceId] is where the eye looks for it. */
    private fun assertInPlace(what: String, sentenceId: Int, frames: List<List<DrawnParagraph>>) {
        assertEquals("$what: $frames", 1, frames.size)
        val top = checkNotNull(frames.single().topOf(sentenceId)) { "$what: not in view, $frames" }
        assertTrue("$what: $top", top.toFloat() in (window.height.value * 0.2f)..(window.height.value * 0.6f + TOP_PADDING))
    }

    @Test
    fun `a book opens at its place, and never shows its beginning before`() {
        assertInPlace("heard", MIDDLE, open(heardAt(MIDDLE)))
        assertInPlace("only shown", MIDDLE, open(onlyShownAt(MIDDLE)))
    }

    @Test
    fun `it comes back from the settings with other letters in its place`() {
        open(heardAt(MIDDLE))
        frames.during { isAway = true }
        state = state.copy(textSize = TextSize.Largest, look = PageLook(letters = Letters.Dyslexic))
        assertInPlace("larger", MIDDLE, frames.during { isAway = false })
        frames.during { isAway = true }
        state = state.copy(textSize = TextSize.S)
        assertInPlace("smaller", MIDDLE, frames.during { isAway = false })
    }

    /** The last sentence of a paragraph: before it the text grows and shrinks the most. */
    @Test
    fun `a turned phone and Android's own letters show the sentence in its place at once`() {
        for (book in listOf(heardAt(MIDDLE + 2), onlyShownAt(MIDDLE + 2))) {
            window = UPRIGHT
            open(book)
            for ((what, change) in listOf<Pair<String, () -> Unit>>(
                "turned" to { window = TURNED }, "turned back" to { window = UPRIGHT },
                "Android's largest letters" to { fontScale = 2f }, "turned with them" to { window = TURNED }, "Android's usual letters" to { fontScale = 1f },
            )) {
                val before = frames.now
                assertInPlace("${book.stand}, $what", MIDDLE + 2, frames.during(change = change).filter { it != before })
            }
        }
    }

    /** Two fingers that make the letters larger, and then smaller again. [meanwhile] happens under them. */
    private fun assertLineStaysBetweenFingers(meanwhile: () -> Unit) {
        open(heardAt(MIDDLE))
        for ((from, to) in listOf(200f to 330f, 330f to 200f)) {
            val (paragraph, offset, top) = frames.now.flatMap { paragraph -> paragraph.lines.map { (offset, top) -> Triple(paragraph.number, offset, top) } }.last { it.third <= FINGERS_Y }
            frames.during {
                frames.touch(MotionEvent.ACTION_DOWN, FINGERS_Y - from / 2)
                frames.touch(DrawnFrames.SECOND_DOWN, FINGERS_Y - from / 2, FINGERS_Y + from / 2)
                frames.touch(MotionEvent.ACTION_MOVE, FINGERS_Y - to / 2, FINGERS_Y + to / 2)
            }
            val scaled = frames.now
            frames.during(ms = 1_000, change = meanwhile).forEach { assertEquals("the page doesn't move under the fingers", scaled, it) }
            val after = frames.during(ms = 1_000) {
                frames.touch(DrawnFrames.SECOND_UP, FINGERS_Y - to / 2, FINGERS_Y + to / 2)
                frames.touch(MotionEvent.ACTION_UP, FINGERS_Y - to / 2)
            }
            assertOneStep("from $from to $to", after, scaled, paragraph, offset, top)

            val next = checkNotNull(state.currentSentenceId) + 6
            frames.during(ms = 1_500) { state = heardAt(next) }
            assertInPlace("the page follows the next sentence again", next, listOf(frames.now))
        }
    }

    @Test
    fun `the line between two fingers stays while it reads`() = assertLineStaysBetweenFingers {}

    @Test
    fun `the page doesn't go to a sentence that begins under two fingers`() = assertLineStaysBetweenFingers { state = heardAt(checkNotNull(state.currentSentenceId) + 2) }

    private fun List<DrawnParagraph>.lineHeight(): Int = first { it.lines.size > 1 }.lines.values.zipWithNext { one, two -> two - one }.first()

    @Test
    fun `larger letters while the page is on its way to the next sentence`() {
        open(heardAt(MIDDLE))
        assertTrue("on its way", frames.during(ms = 80) { state = heardAt(MIDDLE + 4) }.size > 2)
        val height = frames.now.lineHeight()
        val pages = frames.during(ms = 1_000) { state = state.copy(textSize = TextSize.XXL) }
        val (old, new) = pages.partition { it.lineHeight() == height }
        assertEquals("$pages", 1, new.size)
        assertEquals("the sentence stays, $pages", old.last().topOf(MIDDLE + 4), new.single().topOf(MIDDLE + 4))
    }

    /** The place of the page is the finger's then: no line is held. */
    @Test
    fun `other letters while a finger scrolls don't take the page away from it`() {
        open(heardAt(MIDDLE))
        frames.during { frames.touch(MotionEvent.ACTION_DOWN, 600f) }
        for (y in 580 downTo 500 step 20) frames.during(ms = 32) { frames.touch(MotionEvent.ACTION_MOVE, y.toFloat()) }
        val top = frames.now.first()
        val after = frames.during { state = state.copy(textSize = TextSize.XL) }.last().first()
        assertEquals(top.number to top.lineTop(0), after.number to after.lineTop(0))
        frames.during { frames.touch(MotionEvent.ACTION_MOVE, 490f) }
        assertEquals("it goes on with the finger", after.lineTop(0) - 10, frames.now.first().lineTop(0))
    }

    private companion object {
        val UPRIGHT = DpSize(412.dp, 800.dp)
        val TURNED = DpSize(800.dp, 412.dp)
        const val MIDDLE = 4_500
        const val FINGERS_Y = 300f
        /** Of the text, below the clock. */
        const val TOP_PADDING = 24f

        @Suppress("UNCHECKED_CAST")
        inline fun <reified T : Any> nothingAsked(): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, _, _ -> null } as T
    }
}
