package app.lectrice.feature.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lectrice.core.designsystem.LectriceIcon
import app.lectrice.core.designsystem.LectriceIcons
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.designsystem.Text
import app.lectrice.core.model.FigureImage

/**
 * One figure over the whole reader: fitted to the screen, pinch 1–5×, double tap for 2.5× at that point, drag while
 * zoomed. Back, Close and a tap beside the picture close it. Playback is not touched. The viewer decodes its own
 * larger bitmap and lets go of it when it closes.
 */
@Composable
internal fun FigureViewer(figure: ReaderFigure, image: FigureImage, pictures: FigurePictures, onClose: () -> Unit) {
    val c = LectriceTheme.colors
    val close = stringResource(R.string.reader_figure_close)
    // What the text already drew stands in until the larger picture is ready.
    var picture by remember(image.id) { mutableStateOf(pictures.cached(image)) }
    var failed by remember(image.id) { mutableStateOf(false) }
    LaunchedEffect(image.id) {
        val large = pictures.forViewer(image)
        if (large != null) picture = large else if (picture == null) failed = true
    }
    BackHandler(onBack = onClose)
    val closeNow by rememberUpdatedState(onClose)
    // A plain tap handler, not `clickable`: the backdrop must not become one TalkBack node that swallows the caption.
    Box(Modifier.fillMaxSize().background(c.viewerBackdrop).pointerInput(Unit) { detectTapGestures { closeNow() } }) {
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(start = 12.dp, end = 12.dp, bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = TOP_BAR), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.reader_figure_zoom_hint),
                    Modifier.weight(1f).padding(start = 4.dp, end = 12.dp),
                    style = LectriceTheme.type.caption,
                    color = c.viewerFg,
                )
                CloseButton(close, onClose)
            }
            val shown = picture
            if (shown == null && failed) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { FigureMissing(figure.pageLabel) }
            } else {
                ZoomablePicture(
                    picture = shown,
                    image = image,
                    description = figure.caption ?: stringResource(R.string.reader_figure_a11y, figure.pageLabel),
                    onClose = onClose,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
            figure.caption?.let { caption ->
                val fourLines = with(LocalDensity.current) { (LectriceTheme.type.bodyS.lineHeight * CAPTION_LINES).toDp() }
                Text(
                    caption,
                    Modifier.padding(top = 12.dp).widthIn(max = CAPTION_WIDTH).heightIn(max = fourLines).verticalScroll(rememberScrollState()),
                    style = LectriceTheme.type.bodyS,
                    color = c.viewerFg,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** The picture in the space between the top bar and the caption; positions are measured from that space's middle. */
@Composable
private fun ZoomablePicture(picture: FigureBitmap?, image: FigureImage, description: String, onClose: () -> Unit, modifier: Modifier) {
    val c = LectriceTheme.colors
    val density = LocalDensity.current
    val close by rememberUpdatedState(onClose)
    BoxWithConstraints(modifier.clipToBounds(), contentAlignment = Alignment.Center) {
        val areaWidth = constraints.maxWidth.toFloat()
        val areaHeight = constraints.maxHeight.toFloat()
        val frame = remember(areaWidth, areaHeight, image) { FigureZoom.Frame.fitted(areaWidth, areaHeight, image.width, image.height) }
        val currentFrame by rememberUpdatedState(frame)
        var zoom by remember(image.id) { mutableStateOf(FigureZoom()) }
        LaunchedEffect(frame) { zoom = zoom.within(frame) }
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(image.id) {
                    detectTapGestures(
                        onDoubleTap = { at -> zoom = zoom.doubleTapped(at.x - size.width / 2f, at.y - size.height / 2f, currentFrame) },
                        onTap = { at -> if (!currentFrame.onPicture(at.x - size.width / 2f, at.y - size.height / 2f, zoom)) close() },
                    )
                }
                .pointerInput(image.id) {
                    detectTransformGestures { centroid, pan, factor, _ ->
                        zoom = zoom.transformed(factor, centroid.x - size.width / 2f, centroid.y - size.height / 2f, pan.x, pan.y, currentFrame)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (picture != null) {
                Image(
                    bitmap = remember(picture) { picture.bitmap.asImageBitmap() },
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

/** "✕ Close": a small outlined label inside a 48 dp target. */
@Composable
private fun CloseButton(label: String, onClick: () -> Unit) {
    val c = LectriceTheme.colors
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

private const val CAPTION_LINES = 4
private val CAPTION_WIDTH = 640.dp
private val TOP_BAR = 56.dp
