package app.lectrice.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.designsystem.Text
import app.lectrice.core.model.TextSize
import kotlinx.coroutines.delay

/**
 * Two fingers on the text. While they move, only the picture of the page is scaled; when they go, the text is laid out once, at the
 * nearest size ([onSize]).
 */
@Stable
internal class PinchSize(private val size: () -> TextSize, private val onSize: (size: TextSize) -> Unit, private val lineAt: (y: Float) -> KeptLine?) {
    var scale by mutableFloatStateOf(1f)
        private set
    var focus by mutableStateOf(Offset.Zero)
        private set

    /** The line between the fingers, until the text has its new size. */
    var line: KeptLine? = null
        private set

    /** "Text 116 %", for a moment. A new object each time. */
    var result by mutableStateOf<PinchResult?>(null)
        private set

    fun begin(focus: Offset) {
        this.focus = focus
        scale = 1f
        line = lineAt(focus.y)
    }

    /** [spread]: how far the fingers are apart, 1 at the beginning. */
    fun move(spread: Float) {
        val now = size().paragraphSp.toFloat()
        scale = spread.coerceIn(TextSize.entries.first().paragraphSp / now, TextSize.entries.last().paragraphSp / now)
    }

    fun end() {
        val before = size()
        val after = TextSize.nearest(before.paragraphSp * scale)
        if (scale != 1f) result = PinchResult(after)
        // The scaled picture stays until the new text is there.
        if (after == before) shown() else onSize(after)
    }

    /** The text has its new size, or keeps the old one. */
    fun shown() {
        scale = 1f
        line = null
    }

    fun resultSeen() {
        result = null
    }
}

internal class PinchResult(val size: TextSize)

/** The second finger takes the gesture away from everything inside, so no tap, hold or scroll comes out of it. */
internal fun Modifier.pinchSize(pinch: PinchSize): Modifier = pointerInput(pinch) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var fingers: List<PointerInputChange> = emptyList()
        while (fingers.size < 2) {
            fingers = awaitPointerEvent(PointerEventPass.Initial).changes.filter { it.pressed }
            if (fingers.isEmpty()) return@awaitEachGesture
        }
        val (one, two) = fingers.map { it.id }
        val distance = (fingers[0].position - fingers[1].position).getDistance().coerceAtLeast(1f)
        fingers.forEach { it.consume() }
        pinch.begin((fingers[0].position + fingers[1].position) / 2f)
        var isPinching = true
        try {
            do {
                val changes = awaitPointerEvent(PointerEventPass.Initial).changes
                val a = changes.firstOrNull { it.id == one && it.pressed }
                val b = changes.firstOrNull { it.id == two && it.pressed }
                changes.forEach { it.consume() }
                if (isPinching && a != null && b != null) pinch.move((a.position - b.position).getDistance() / distance)
                if (isPinching && (a == null || b == null)) {
                    isPinching = false
                    pinch.end()
                }
            } while (changes.any { it.pressed })
        } finally {
            // Taken away by the system, or the screen went.
            if (isPinching) pinch.shown()
        }
    }
}.graphicsLayer {
    scaleX = pinch.scale
    scaleY = pinch.scale
    if (size.width > 0f && size.height > 0f) transformOrigin = TransformOrigin(pinch.focus.x / size.width, pinch.focus.y / size.height)
}

@Composable
internal fun PinchLabel(pinch: PinchSize, modifier: Modifier = Modifier) {
    val result = pinch.result ?: return
    val c = LectriceTheme.colors
    LaunchedEffect(result) {
        delay(LABEL_MS)
        pinch.resultSeen()
    }
    Box(modifier.clip(RoundedCornerShape(8.dp)).background(c.inverseBg).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(stringResource(R.string.reader_text_size, result.size.percent), style = LectriceTheme.type.label, color = c.inverseFg, maxLines = 1)
    }
}

private const val LABEL_MS = 1_200L
