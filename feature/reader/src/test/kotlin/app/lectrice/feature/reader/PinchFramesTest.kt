package app.lectrice.feature.reader

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.layout
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.model.PageLook
import app.lectrice.core.model.Paper
import app.lectrice.core.model.TextSize
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** Frame by frame, with the app's own clock: the one of Compose's test rule runs effects at other moments. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h800dp-mdpi")
class PinchFramesTest {
    private val list = LazyListState(firstVisibleItemIndex = 8, firstVisibleItemScrollOffset = 60)
    private val layouts = ReaderLayouts()
    private val keeper = LineKeeper(list, layouts)
    private var size by mutableStateOf(TextSize.L)
    private val pinch = PinchSize({ size }, { size = it }, keeper::lineAt)

    private fun frames() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))

    @Test
    fun `the new letters are never drawn on the scaled picture`() {
        val laidOut = mutableListOf<Pair<TextSize, Float>>()
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            LectriceTheme(Paper.Light) {
                val shape = rememberShownShape(TextShape(size, PageLook()), keeper, line = { pinch.line }, onShown = pinch::shown)
                val noted = Modifier.layout { measurable, constraints ->
                    laidOut += shape.size to Snapshot.withoutReadObservation { pinch.scale }
                    val placeable = measurable.measure(constraints)
                    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                }
                TestReaderText(list, noted, shape = shape, layouts = layouts)
            }
        }
        frames()
        pinch.begin(Offset(200f, 300f))
        pinch.move(1.65f)
        frames()
        laidOut.clear()

        pinch.end()
        frames()

        assertEquals(setOf(TextSize.XXXL to 1f), laidOut.toSet())
    }
}
