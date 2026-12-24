package app.lectrice.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Dp

/**
 * [start] at the left and [end] at the right; [end] goes under [start] when [start] would be left with less than
 * [minStart], or than its own width without one (a narrow phone, large letters). Either may be empty.
 */
@Composable
fun BesideOrStacked(start: @Composable () -> Unit, end: @Composable () -> Unit, modifier: Modifier = Modifier, gap: Dp, minStart: Dp? = null) {
    Layout(contents = listOf(start, end), modifier) { (starts, ends), constraints ->
        val width = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val endPart = ends.firstOrNull()?.measure(loose)
        val startPart = starts.firstOrNull()
        if (startPart == null || endPart == null) {
            val only = startPart?.measure(loose) ?: endPart
            return@Layout layout(width, only?.height ?: 0) { only?.place(if (startPart == null) width - only.width else 0, 0) }
        }
        val room = width - endPart.width - gap.roundToPx()
        val needed = minStart?.roundToPx() ?: startPart.maxIntrinsicWidth(loose.maxHeight)
        if (room >= needed) {
            val placed = startPart.measure(loose.copy(maxWidth = room))
            val height = maxOf(placed.height, endPart.height)
            layout(width, height) {
                placed.place(0, (height - placed.height) / 2)
                endPart.place(width - endPart.width, (height - endPart.height) / 2)
            }
        } else {
            val placed = startPart.measure(loose)
            layout(width, placed.height + endPart.height) {
                placed.place(0, 0)
                endPart.place(width - endPart.width, placed.height)
            }
        }
    }
}
