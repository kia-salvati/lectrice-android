package app.lectrice.feature.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lectrice.core.designsystem.CoversScreen
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.designsystem.Text
import app.lectrice.core.model.FigureImage

/**
 * One figure over the whole reader: fitted to the screen, pinch 1–5×, double tap for 2.5× at that point, drag while
 * zoomed. Back, Close and a tap beside the picture close it. Playback is not touched. The viewer decodes its own
 * larger bitmap and lets go of it when it closes.
 */
@Composable
internal fun FigureViewer(figure: ReaderFigure, image: FigureImage, pictures: FigurePictures, onSeePage: () -> Unit, onClose: () -> Unit) {
    val c = LectriceTheme.colors
    // What the text already drew stands in until the larger picture is ready.
    var picture by remember(image.id) { mutableStateOf(pictures.cached(image)) }
    var failed by remember(image.id) { mutableStateOf(false) }
    LaunchedEffect(image.id) {
        val large = pictures.forViewer(image)
        if (large != null) picture = large else if (picture == null) failed = true
    }
    CoversScreen()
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
                ViewerCloseButton(onClose)
            }
            val shown = picture
            if (shown == null && failed) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { FigureMissing(figure.pageLabel, onSeePage) }
            } else {
                ZoomablePicture(
                    bitmap = shown?.bitmap,
                    width = image.width,
                    height = image.height,
                    pictureKey = image.id,
                    description = figure.caption ?: stringResource(R.string.reader_figure_a11y, figure.pageLabel),
                    onTapBeside = onClose,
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

private const val CAPTION_LINES = 4
private val CAPTION_WIDTH = 640.dp
private val TOP_BAR = 56.dp
