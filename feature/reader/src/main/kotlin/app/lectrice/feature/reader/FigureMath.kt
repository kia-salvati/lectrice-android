package app.lectrice.feature.reader

import app.lectrice.core.model.FigureImage
import kotlinx.coroutines.CancellationException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The sizes and sample sizes of figures. Pure, so the JVM tests cover it. */
internal object FigureMath {
    const val VIEWER_LONG_SIDE = 2400
    /** Compose can't lay out anything much higher. */
    const val MAX_HEIGHT = 16_000
    private const val MAX_SIDE_RATIO = 50
    private const val MIN_SHARE = 0.05f
    private const val CACHE_SHARE = 16
    private const val CACHE_MAX_BYTES = 24 * 1024 * 1024
    private const val BYTES_PER_PIXEL = 4

    class Size(val width: Int, val height: Int)

    /** A file without a size, or far longer than wide, can't hold its place, so it is drawn as the "couldn't be shown" line. */
    fun drawable(image: FigureImage?): FigureImage? =
        image?.takeIf { it.width > 0 && it.height > 0 && max(it.width, it.height) / MAX_SIDE_RATIO <= min(it.width, it.height) }

    /** The figure in the text: its share of the column wide, the file's proportions high. */
    fun inText(columnWidth: Int, image: FigureImage): Size {
        val share = if (image.columnShare.isNaN()) 1f else image.columnShare.coerceIn(MIN_SHARE, 1f)
        val width = (columnWidth * share).roundToInt().coerceIn(1, max(1, columnWidth))
        val height = (width.toLong() * image.height / image.width).coerceIn(1L, MAX_HEIGHT.toLong()).toInt()
        return Size(width, height)
    }

    /** The largest power-of-two reduction that leaves the bitmap at least [drawnWidth] wide. */
    fun sampleForWidth(sourceWidth: Int, drawnWidth: Int): Int {
        var sample = 1
        while (drawnWidth > 0 && sourceWidth / (sample * 2) >= drawnWidth) sample *= 2
        return sample
    }

    /** The width to scale a picture to for the text, or null when the file is no wider than that. */
    fun exactWidth(sourceWidth: Int, drawnWidth: Int): Int? = drawnWidth.takeIf { it in 1 until sourceWidth }

    /** The smallest power-of-two reduction that brings the longer side down to [longSide]. */
    fun sampleForLongSide(sourceWidth: Int, sourceHeight: Int, longSide: Int = VIEWER_LONG_SIDE): Int {
        var sample = 1
        while (max(sourceWidth, sourceHeight) / sample > longSide) sample *= 2
        return sample
    }

    /** [sample], reduced further until one bitmap (4 bytes a pixel) fits [budgetBytes]: a huge page-long picture must not fill the memory. */
    fun sampleWithinBudget(sample: Int, sourceWidth: Int, sourceHeight: Int, budgetBytes: Long = CACHE_MAX_BYTES.toLong()): Int {
        var fitting = sample.coerceAtLeast(1)
        while ((sourceWidth / fitting).toLong() * (sourceHeight / fitting) * BYTES_PER_PIXEL > budgetBytes) fitting *= 2
        return fitting
    }

    /** The reader's bitmap cache: 1/16 of the app's memory, 24 MB at most. */
    fun cacheBytes(maxMemory: Long): Int = min(maxMemory / CACHE_SHARE, CACHE_MAX_BYTES.toLong()).toInt()

    /**
     * One figure's picture, or null for the "couldn't be shown" line: no file, no bytes, or bytes that don't decode.
     * A cancelled load stays cancelled.
     */
    suspend fun <T : Any> load(image: FigureImage?, fetch: suspend (imageId: String) -> ByteArray?, decode: suspend (ByteArray) -> T?): T? {
        val wanted = drawable(image) ?: return null
        return try {
            fetch(wanted.id)?.takeIf { it.isNotEmpty() }?.let { decode(it) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            null
        }
    }
}

/** Where the viewer's picture is: [scale] 1 is fitted to the screen; [x], [y] move its centre away from the middle (px). */
internal data class FigureZoom(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f) {
    val zoomed: Boolean get() = scale > MIN + EPSILON

    /** Pinch or drag: [factor] around the point ([centreX], [centreY]) measured from the middle, then the move. */
    fun transformed(factor: Float, centreX: Float, centreY: Float, panX: Float, panY: Float, frame: Frame): FigureZoom {
        val next = (scale * factor).coerceIn(MIN, MAX)
        val applied = next / scale
        return FigureZoom(next, centreX - (centreX - x) * applied + panX, centreY - (centreY - y) * applied + panY).within(frame)
    }

    /** Double tap: fitted ↔ 2.5× at the tapped point. */
    fun doubleTapped(tapX: Float, tapY: Float, frame: Frame): FigureZoom =
        if (zoomed) FigureZoom() else transformed(DOUBLE_TAP / scale, tapX, tapY, 0f, 0f, frame)

    /** Keeps the zoom in 1–5× and the picture's edges at or beyond the area's edges (centred while it is smaller). */
    fun within(frame: Frame): FigureZoom {
        val bounded = scale.coerceIn(MIN, MAX)
        val limitX = max(0f, (frame.pictureWidth * bounded - frame.areaWidth) / 2f)
        val limitY = max(0f, (frame.pictureHeight * bounded - frame.areaHeight) / 2f)
        // "+ 0f" turns a -0 from a zero limit into 0, so a centred picture equals FigureZoom().
        return FigureZoom(bounded, x.coerceIn(-limitX, limitX) + 0f, y.coerceIn(-limitY, limitY) + 0f)
    }

    /** The area the picture may use and the picture's fitted size in it (px). */
    class Frame(val areaWidth: Float, val areaHeight: Float, val pictureWidth: Float, val pictureHeight: Float) {
        /** Whether a point measured from the middle is on the picture as [zoom] shows it. */
        fun onPicture(pointX: Float, pointY: Float, zoom: FigureZoom): Boolean =
            abs(pointX - zoom.x) <= pictureWidth * zoom.scale / 2f && abs(pointY - zoom.y) <= pictureHeight * zoom.scale / 2f

        companion object {
            /** The picture as large as the area allows, in its own proportions. */
            fun fitted(areaWidth: Float, areaHeight: Float, imageWidth: Int, imageHeight: Int): Frame {
                if (areaWidth <= 0f || areaHeight <= 0f || imageWidth <= 0 || imageHeight <= 0) return Frame(max(0f, areaWidth), max(0f, areaHeight), 0f, 0f)
                val fit = min(areaWidth / imageWidth, areaHeight / imageHeight)
                return Frame(areaWidth, areaHeight, imageWidth * fit, imageHeight * fit)
            }
        }
    }

    companion object {
        const val MIN = 1f
        const val MAX = 5f
        const val DOUBLE_TAP = 2.5f
        private const val EPSILON = 0.01f
    }
}
