package app.lectrice.feature.reader

import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertEquals
import org.junit.rules.ExternalResource
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowView
import org.robolectric.shadows.ShadowViewRootImpl
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** What a frame shows of one of the [testBlocks]. */
internal data class DrawnParagraph(
    val number: Int,
    /** The first letter of each line in the paragraph → how high the line begins in the window. */
    val lines: Map<Int, Int>,
) {
    /** Of the line with the letter at [offset]. */
    fun lineTop(offset: Int): Int = lines.getValue(lines.keys.last { it <= offset })

    override fun toString() = "$number at ${lines.values.first()}..${lines.values.last()}"
}

/**
 * Every frame that is drawn, with the app's own clock: Compose's test rule runs effects at other moments, and between two frames the text
 * can stand where nobody sees it. The places are asked from Compose, not from what the app notes about them.
 */
internal class DrawnFrames : ExternalResource() {
    private lateinit var root: RootForTest
    private lateinit var controller: ActivityController<ComponentActivity>
    private val activity: ComponentActivity get() = controller.get()
    private val drawn = mutableListOf<List<DrawnParagraph>>()

    override fun before() {
        // Without it Robolectric lays out and never draws.
        ShadowView.setUseRealDrawTraversals(true)
        // A frame comes when its time has come. Else each one moves the clock on, and an animation is over at once.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(FRAME_MS))
        latest = this
        controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    }

    /**
     * Compose must have nothing left to do when the test ends. A task of it that Robolectric throws away with the queue is waited for in every
     * later test of the process, and nothing is drawn there. While a screen reader is on, the window itself wakes up every 100 ms, by the real clock.
     */
    override fun after() {
        latest = null
        during { controller.pause().stop().destroy() }
    }

    val now: List<DrawnParagraph>
        get() = root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).mapNotNull { node ->
            if (!node.layoutInfo.isPlaced) return@mapNotNull null
            val layouts = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            val layout = layouts.firstOrNull() ?: return@mapNotNull null
            val number = PARAGRAPH.find(layout.layoutInput.text)?.groupValues?.get(1)?.toInt() ?: return@mapNotNull null
            DrawnParagraph(number, (0 until layout.lineCount).associate { layout.getLineStart(it) to node.layoutInfo.coordinates.localToRoot(Offset(0f, layout.getLineTop(it))).y.roundToInt() })
        }

    /** The frames from the first one on. */
    fun show(content: @Composable () -> Unit): List<List<DrawnParagraph>> = during {
        activity.setContent {
            root = LocalView.current as RootForTest
            content()
        }
    }

    /** The frames that are drawn from [change] on, without repetitions. */
    fun during(ms: Long = 400, change: () -> Unit): List<List<DrawnParagraph>> {
        drawn.clear()
        change()
        // Not in one go, which would be a single frame.
        repeat((ms / FRAME_MS).toInt()) { shadowOf(Looper.getMainLooper()).idleFor(FRAME_MS, TimeUnit.MILLISECONDS) }
        return drawn.distinct()
    }

    private var downAt = 0L

    /** One finger at each of the [heights]. */
    fun touch(action: Int, vararg heights: Float) {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) downAt = now
        val fingers = Array(heights.size) { finger -> MotionEvent.PointerProperties().apply { id = finger; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val places = Array(heights.size) { finger -> MotionEvent.PointerCoords().apply { x = 200f; y = heights[finger]; pressure = 1f; size = 1f } }
        activity.dispatchTouchEvent(MotionEvent.obtain(downAt, now, action, heights.size, fingers, places, 0, 0, 1f, 1f, 1, 0, InputDevice.SOURCE_TOUCHSCREEN, 0))
    }

    private fun note() {
        if (::root.isInitialized) now.takeIf { it.isNotEmpty() }?.let(drawn::add)
    }

    companion object {
        const val SECOND_DOWN = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        const val SECOND_UP = MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)

        const val FRAME_MS = 16L
        private val PARAGRAPH = Regex("^Paragraph (\\d+)")
        private var latest: DrawnFrames? = null

        // Robolectric doesn't take a listener back, so there is one for all tests.
        init {
            ShadowViewRootImpl.internalRegisterGlobalOnDrawListener { latest?.note() }
        }
    }
}

/** The new page takes the place of the page [before]: no frame shows anything else, and the line with the letter at [offset] is at [top]. */
internal fun assertOneStep(what: String, frames: List<List<DrawnParagraph>>, before: List<DrawnParagraph>, paragraph: Int, offset: Int, top: Int) {
    val new = frames.filter { it != before }
    assertEquals("$what: different pages after the old one, $new", 1, new.size)
    assertEquals("$what: the line stays, ${new.single()}", top, new.single().single { it.number == paragraph }.lineTop(offset))
}
