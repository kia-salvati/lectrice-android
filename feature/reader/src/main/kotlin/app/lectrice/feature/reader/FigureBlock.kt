package app.lectrice.feature.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lectrice.core.designsystem.LectriceTextButton
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.designsystem.LocalReducedMotion
import app.lectrice.core.designsystem.Text
import app.lectrice.core.designsystem.motionTween
import app.lectrice.core.model.FigureImage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** A decoded picture; [sample] is how far it was reduced, [capped] that it was reduced more than asked to fit the memory. */
internal class FigureBitmap(val bitmap: Bitmap, val sample: Int, private val capped: Boolean) {
    /** Scaling while decoding can end a pixel or two short of the width asked for. */
    fun wideEnoughFor(drawnWidth: Int): Boolean = sample == 1 || capped || bitmap.width >= drawnWidth - ROUNDING

    private companion object {
        const val ROUNDING = 2
    }
}

/**
 * The reader's pictures: fetched through [fetch] and decoded off the main thread, only when an item asks. The text's
 * bitmaps sit in a small cache sized in bytes; the viewer's larger one is never cached. Bitmaps are left to the
 * garbage collector, never recycled by hand.
 */
@Stable
internal class FigurePictures(
    private val fetch: suspend (imageId: String) -> ByteArray?,
    maxMemory: Long = Runtime.getRuntime().maxMemory(),
    private val decoding: CoroutineDispatcher = Dispatchers.Default,
) {
    private val cache = object : LruCache<String, FigureBitmap>(FigureMath.cacheBytes(maxMemory)) {
        override fun sizeOf(key: String, value: FigureBitmap): Int = value.bitmap.allocationByteCount
    }
    private val loads = Semaphore(PARALLEL_LOADS)

    /** Whatever the text last drew for [image], at any size. */
    fun cached(image: FigureImage): FigureBitmap? = cache.get(image.id)

    fun cached(image: FigureImage, drawnWidth: Int): FigureBitmap? = cached(image)?.takeIf { it.wideEnoughFor(drawnWidth) }

    /** The picture for the text, [drawnWidth] px wide; null when it can't be shown. */
    suspend fun inText(image: FigureImage, drawnWidth: Int): FigureBitmap? =
        cached(image, drawnWidth) ?: load(image, { width -> FigureMath.exactWidth(width, drawnWidth) }) { width, _ -> FigureMath.sampleForWidth(width, drawnWidth) }?.also { cache.put(image.id, it) }

    /** The viewer's own larger picture (long side at most 2400 px). */
    suspend fun forViewer(image: FigureImage): FigureBitmap? = load(image, { null }) { width, height -> FigureMath.sampleForLongSide(width, height) }

    /** The screen went or memory is low. Pictures on screen stay until their items go. */
    fun clear() = cache.evictAll()

    /** [exactWidth] gives the width to scale to from the file's width, or null to keep the halved size. */
    private suspend fun load(
        image: FigureImage,
        exactWidth: (sourceWidth: Int) -> Int?,
        sample: (width: Int, height: Int) -> Int,
    ): FigureBitmap? = loads.withPermit {
        FigureMath.load(image, fetch) { bytes -> withContext(decoding) { decode(bytes, exactWidth, sample) } }
    }

    private fun decode(bytes: ByteArray, exactWidth: (sourceWidth: Int) -> Int?, sample: (width: Int, height: Int) -> Int): FigureBitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val wanted = sample(bounds.outWidth, bounds.outHeight)
        val used = FigureMath.sampleWithinBudget(wanted, bounds.outWidth, bounds.outHeight)
        val options = BitmapFactory.Options().apply {
            inSampleSize = used
            // Halving alone can leave four times the pixels that are drawn; the rest of the way is scaled while decoding.
            // A picture cut down to fit the memory budget stays that small: scaling it up again would undo the cut.
            exactWidth(bounds.outWidth)?.takeIf { used == wanted }?.let { width ->
                inScaled = true
                inDensity = bounds.outWidth
                inTargetDensity = width * used
            }
            // Photos have no transparency and take half the memory this way.
            inPreferredConfig = if (bounds.outMimeType == JPEG_MIME) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        }
        return try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.let { FigureBitmap(it, used, capped = used > wanted) }
        } catch (tooLarge: OutOfMemoryError) {
            null
        }
    }
}

/**
 * A figure in the text: the page chip, the picture at its share of the column, then the gap. The picture's space is
 * there from the first frame, so the text never jumps. A figure has no sentence: it is never highlighted and a tap
 * opens the viewer instead of moving playback.
 */
@Composable
internal fun FigureBlock(block: ReaderBlock, side: Dp, pictures: FigurePictures, onOpen: (blockId: Int) -> Unit, onSeePage: (pdfPage: Int) -> Unit) {
    val figure = block.figure ?: return
    val image = remember(figure) { FigureMath.drawable(figure.image) }
    var failed by remember(image?.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = side)) {
        block.chipBeforeBlock?.let { chip ->
            PageChipButton(chip, onSeePage)
            Spacer(Modifier.height(4.dp))
        }
        if (image == null || failed) {
            FigureMissing(figure.pageLabel, onSeePage = { onSeePage(figure.pdfPage) })
        } else {
            FigurePicture(image, figure, pictures, onFailed = { failed = true }, onOpen = { onOpen(block.id) })
        }
        Spacer(Modifier.height(if (figure.caption != null) CAPTION_GAP else PARAGRAPH_GAP))
    }
}

@Composable
private fun FigurePicture(image: FigureImage, figure: ReaderFigure, pictures: FigurePictures, onFailed: () -> Unit, onOpen: () -> Unit) {
    val c = LectriceTheme.colors
    val reduced = LocalReducedMotion.current
    var drawnWidth by remember { mutableIntStateOf(0) }
    var shown by remember(image.id) { mutableStateOf<FigureBitmap?>(null) }
    val fade = remember(image.id) { Animatable(0f) }
    LaunchedEffect(image.id, drawnWidth) {
        if (drawnWidth == 0) return@LaunchedEffect
        val current = shown
        if (current != null) {
            fade.snapTo(1f)
            if (current.wideEnoughFor(drawnWidth)) return@LaunchedEffect
        }
        val ready = pictures.cached(image, drawnWidth)
        val loaded = ready ?: pictures.inText(image, drawnWidth)
        if (loaded == null) {
            if (current == null) onFailed()
            return@LaunchedEffect
        }
        shown = loaded
        // A picture that was already in memory (scrolling back) is simply there.
        if (current != null || ready != null) fade.snapTo(1f) else fade.animateTo(1f, motionTween(reduced))
    }
    val description = figure.caption ?: stringResource(R.string.reader_figure_a11y, figure.pageLabel)
    val enlarge = stringResource(R.string.reader_figure_enlarge)
    val picture = shown
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Box(
            Modifier
                .layout { measurable, constraints ->
                    val size = FigureMath.inText(constraints.maxWidth, image)
                    val placeable = measurable.measure(Constraints.fixed(size.width, size.height))
                    layout(size.width, size.height) { placeable.place(0, 0) }
                }
                .onSizeChanged { drawnWidth = it.width }
                .clip(RoundedCornerShape(FIGURE_RADIUS))
                .background(c.bg2)
                .clickable(enabled = picture != null, onClickLabel = enlarge, role = Role.Image, onClick = onOpen)
                .semantics { contentDescription = description },
        ) {
            if (picture != null) {
                Image(
                    bitmap = remember(picture) { picture.bitmap.asImageBitmap() },
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = fade.value }
                        .background(c.figurePaper)
                        .then(if (c.isDark) Modifier.drawWithContent { drawContent(); drawRect(Color.Black, alpha = DARK_DIM) } else Modifier),
                    contentScale = ContentScale.FillBounds,
                )
            }
        }
    }
}

/** In place of a picture that can't be shown: where to find it in the PDF, and the way there. */
@Composable
internal fun FigureMissing(pageLabel: String, onSeePage: () -> Unit) {
    val c = LectriceTheme.colors
    val shape = RoundedCornerShape(FIGURE_RADIUS)
    Column(Modifier.fillMaxWidth().clip(shape).background(c.bg2).border(1.dp, c.line, shape).padding(top = 8.dp)) {
        Text(stringResource(R.string.reader_figure_missing, pageLabel), Modifier.padding(horizontal = 12.dp), style = LectriceTheme.type.bodyS, color = c.fg)
        LectriceTextButton(stringResource(R.string.see_page), onSeePage, style = LectriceTheme.type.label)
    }
}

internal val FIGURE_RADIUS = 6.dp
private val CAPTION_GAP = 4.dp
/** Dark themes: the light card at 90 % brightness. */
private const val DARK_DIM = 0.1f
private const val PARALLEL_LOADS = 2
private const val JPEG_MIME = "image/jpeg"
