package app.lectrice.feature.reader

import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import app.lectrice.core.model.ColumnWidth
import app.lectrice.core.model.Letters
import app.lectrice.core.model.Lines
import app.lectrice.core.model.PageLook
import app.lectrice.core.model.Spacing
import app.lectrice.core.model.TextSize
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Everything that moves the lines when it changes. */
internal data class TextShape(val size: TextSize, val letters: Letters, val lines: Lines, val spacing: Spacing, val width: ColumnWidth) {
    constructor(size: TextSize, look: PageLook) : this(size, look.letters, look.lines, look.spacing, look.width)

    val look: PageLook get() = PageLook(letters = letters, lines = lines, spacing = spacing, width = width)
}

/** A line of the text by a letter in it, and how high it stands in the list. A block without text goes by its [share] above that height. */
internal class KeptLine(val blockIndex: Int, val offset: Int?, val share: Float, val y: Float)

/** Finds a line, and holds it at its height while the text is laid out anew. Heights are those of the list's own space. */
internal class LineKeeper(private val listState: LazyListState, private val layouts: ReaderLayouts) {
    private var held: KeptLine? = null
    private var heldFor: TextShape? = null

    /** The line at [y], or the nearest one. */
    fun lineAt(y: Float): KeptLine? {
        val item = listState.layoutInfo.visibleItemsInfo.minByOrNull { maxOf(topOf(it) - y, y - topOf(it) - it.size, 0f) } ?: return null
        val inItem = (y - topOf(item)).coerceIn(0f, item.size.toFloat())
        val offset = layouts.offsetAt(item.index, inItem)
        val top = offset?.let { layouts.lineTop(item.index, it) }
        // By its own top: so the line stays where it is and doesn't jump to the finger.
        return KeptLine(item.index, offset, share = inItem / item.size.coerceAtLeast(1), y = if (top != null) topOf(item) + top else y)
    }

    /** Null when it isn't on the screen. */
    fun sentence(blockIndex: Int?, sentenceId: Int?): KeptLine? {
        val item = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == blockIndex } ?: return null
        val offset = layouts.sentenceStart(item.index, sentenceId ?: return null) ?: return null
        val y = topOf(item) + (layouts.lineTop(item.index, offset) ?: return null)
        return KeptLine(item.index, offset, 0f, y).takeIf { y in 0f..listState.layoutInfo.viewportSize.height.toFloat() }
    }

    /** From the first frame with this [shape] on, [line] stands where it stands now. Ends with a cancellation when a finger scrolls: then no line is held. */
    suspend fun hold(shape: TextShape, line: () -> KeptLine?) {
        // A page on its way to the next sentence stops first: until then the list can't be moved in time.
        listState.stopScroll()
        val now = line() ?: return
        held = now
        heldFor = shape
        // Its block begins there: near enough that hardly anything is laid out in vain, and in view however small it gets.
        listState.requestScrollToItem(now.blockIndex, offsetFor(now, inItem = 0f))
    }

    /** The text is laid out in [shape] and not drawn yet: now it is known where in its block the line went. */
    suspend fun laidOut(shape: TextShape) {
        val line = held?.takeIf { shape == heldFor } ?: return
        // First: moving the list is a layout, too, and a finger that scrolls just now ends this.
        held = null
        val item = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == line.blockIndex } ?: return
        listState.scrollToItem(line.blockIndex, offsetFor(line, inItem = line.offset?.let { layouts.lineTop(line.blockIndex, it) } ?: (item.size * line.share)))
    }

    /** Where the list has to begin in the [line]'s block, if the line is [inItem] below its top. */
    private fun offsetFor(line: KeptLine, inItem: Float): Int = (inItem - line.y).roundToInt() - listState.layoutInfo.viewportStartOffset

    private fun topOf(item: LazyListItemInfo): Float = (item.offset - listState.layoutInfo.viewportStartOffset).toFloat()
}

/**
 * The shape the text is drawn in: [wanted], as soon as it is known which line has to stay in place ([line], asked while the old text is
 * still there). What [onShown] changes is drawn in the same frame as the new shape.
 */
@Composable
internal fun rememberShownShape(wanted: TextShape, keeper: LineKeeper, line: () -> KeptLine?, onShown: () -> Unit): TextShape {
    var shown by remember { mutableStateOf(wanted) }
    val currentLine by rememberUpdatedState(line)
    val currentOnShown by rememberUpdatedState(onShown)
    LaunchedEffect(wanted) {
        if (wanted == shown) return@LaunchedEffect
        // On its own, as the new letters come also when a finger scrolls.
        launch { keeper.hold(wanted, currentLine) }.join()
        shown = wanted
        currentOnShown()
    }
    return shown
}
