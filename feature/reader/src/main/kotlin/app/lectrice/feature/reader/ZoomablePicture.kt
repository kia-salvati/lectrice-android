package app.lectrice.feature.reader

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lectrice.core.designsystem.LectriceIcon
import app.lectrice.core.designsystem.LectriceIcons
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.designsystem.Text
import kotlin.math.abs

/**
 * A picture fitted into the space it gets: pinch 1–5×, double tap for 2.5× at that point, drag while zoomed. Positions are measured
 * from the space's middle. Another [pictureKey] starts at its fitted size; a sharper [bitmap] of the same one keeps the zoom.
 */
@Composable
internal fun ZoomablePicture(
    bitmap: Bitmap?,
    /** The proportions: the space is kept before the [bitmap] is there. */
    width: Int,
    height: Int,
    pictureKey: Any,
    description: String,
    onTapBeside: () -> Unit,
    modifier: Modifier,
    onZoomed: (isZoomed: Boolean) -> Unit = {},
    /** Swiped sideways while it is fitted. */
    onSwipe: (forward: Boolean) -> Unit = {},
) {
    val c = LectriceTheme.colors
    val density = LocalDensity.current
    val tapBeside by rememberUpdatedState(onTapBeside)
    val zoomed by rememberUpdatedState(onZoomed)
    val swipe by rememberUpdatedState(onSwipe)
    BoxWithConstraints(modifier.clipToBounds(), contentAlignment = Alignment.Center) {
        val areaWidth = constraints.maxWidth.toFloat()
        val areaHeight = constraints.maxHeight.toFloat()
        val frame = remember(areaWidth, areaHeight, width, height) { FigureZoom.Frame.fitted(areaWidth, areaHeight, width, height) }
        val currentFrame by rememberUpdatedState(frame)
        var zoom by remember(pictureKey) { mutableStateOf(FigureZoom()) }
        LaunchedEffect(frame) { zoom = zoom.within(frame) }
        LaunchedEffect(pictureKey, zoom.zoomed) { zoomed(zoom.zoomed) }
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(pictureKey) {
                    detectTapGestures(
                        onDoubleTap = { at -> zoom = zoom.doubleTapped(at.x - size.width / 2f, at.y - size.height / 2f, currentFrame) },
                        onTap = { at -> if (!currentFrame.onPicture(at.x - size.width / 2f, at.y - size.height / 2f, zoom)) tapBeside() },
                    )
                }
                .pointerInput(pictureKey) {
                    detectTransformGestures { centroid, pan, factor, _ ->
                        zoom = zoom.transformed(factor, centroid.x - size.width / 2f, centroid.y - size.height / 2f, pan.x, pan.y, currentFrame)
                    }
                }
                .pointerInput(pictureKey) { detectSwipes(isEnabled = { !zoom.zoomed }) { forward -> swipe(forward) } },
            contentAlignment = Alignment.Center,
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = remember(bitmap) { bitmap.asImageBitmap() },
                    contentDescription = null,
                    modifier = Modifier
                        .size(with(density) { frame.pictureWidth.toDp() }, with(density) { frame.pictureHeight.toDp() })
                        .graphicsLayer {
                            scaleX = zoom.scale
                            scaleY = zoom.scale
                            translationX = zoom.x
                            translationY = zoom.y
                        }
                        .clip(RoundedCornerShape(FIGURE_RADIUS))
                        .background(c.figurePaper)
                        .semantics { contentDescription = description },
                    contentScale = ContentScale.FillBounds,
                )
            }
        }
    }
}

/** Watches one finger without taking anything from the other gestures; a second finger makes it a pinch, not a swipe. */
private suspend fun PointerInputScope.detectSwipes(isEnabled: () -> Boolean, onSwipe: (forward: Boolean) -> Unit) = awaitEachGesture {
    val start = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    var isSwipe = isEnabled()
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        if (event.changes.size > 1) isSwipe = false
        val finger = event.changes.firstOrNull { it.id == start.id } ?: break
        if (finger.pressed) continue
        val moved = finger.position - start.position
        if (isSwipe && abs(moved.x) >= SWIPE_DISTANCE.toPx() && abs(moved.x) > abs(moved.y) * SWIPE_SLOPE) onSwipe(moved.x < 0)
        break
    }
}

/** "✕ Close": a small outlined label inside a 48 dp target. */
@Composable
internal fun ViewerCloseButton(onClick: () -> Unit) {
    val c = LectriceTheme.colors
    val label = stringResource(R.string.reader_figure_close)
    val shape = RoundedCornerShape(FIGURE_RADIUS)
    Box(
        Modifier.defaultMinSize(minWidth = LectriceTheme.size.touch, minHeight = LectriceTheme.size.touch).clip(shape).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.background(c.viewerControl, shape).border(1.dp, c.viewerControlLine, shape).padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LectriceIcon(LectriceIcons.Close, null, tint = c.viewerFg, size = LectriceTheme.size.iconS)
            Text(label, style = LectriceTheme.type.bodyS, color = c.viewerFg)
        }
    }
}

private val SWIPE_DISTANCE = 48.dp
private const val SWIPE_SLOPE = 1.5f
