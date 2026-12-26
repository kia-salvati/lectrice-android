package app.lectrice.feature.reader

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import app.lectrice.core.model.ColumnWidth
import app.lectrice.core.model.Letters
import app.lectrice.core.model.Lines
import app.lectrice.core.model.PageLook
import app.lectrice.core.model.Spacing
import app.lectrice.core.model.TextSize
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/** Everything that moves the lines when it changes. */
internal data class TextShape(val size: TextSize, val letters: Letters, val lines: Lines, val spacing: Spacing, val width: ColumnWidth) {
    constructor(size: TextSize, look: PageLook) : this(size, look.letters, look.lines, look.spacing, look.width)

    val look: PageLook get() = PageLook(letters = letters, lines = lines, spacing = spacing, width = width)
}

/** A line of the text by a letter in it, and how high it stands in the list. A block without text goes by its [share] above that height. */
internal class KeptLine(val blockIndex: Int, val offset: Int?, val share: Float, val y: Float)

/** Finds a line, and brings it back to its height after the text was laid out anew. Heights are those of the list's own space. */
internal class LineKeeper(private val listState: LazyListState, private val layouts: ReaderLayouts) {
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

    suspend fun bringBack(line: KeptLine) {
        if (itemOf(line) == null) {
            listState.scrollToItem(line.blockIndex)
            withTimeoutOrNull(LAYOUT_WAIT_MS) { snapshotFlow { itemOf(line) }.first { it != null } }
        }
        // Twice: the first time the blocks above can still be unknown, so the way up is only a guess.
        repeat(2) {
            val item = itemOf(line) ?: return
            val inItem = line.offset?.let { layouts.lineTop(line.blockIndex, it) } ?: (item.size * line.share)
            val distance = topOf(item) + inItem - line.y
            if (distance.roundToInt() != 0) listState.scrollBy(distance)
        }
    }

    private fun itemOf(line: KeptLine): LazyListItemInfo? = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == line.blockIndex }

    private fun topOf(item: LazyListItemInfo): Float = (item.offset - listState.layoutInfo.viewportStartOffset).toFloat()

    private companion object {
        const val LAYOUT_WAIT_MS = 500L
    }
}

/**
 * The shape the text is drawn in: [wanted], as soon as it is known which line has to stay in place ([line], asked while the old text is
 * still there). What [onShown] changes is drawn in the same frame as the new shape.
 */
@Composable
internal fun rememberShownShape(wanted: TextShape, keeper: LineKeeper, line: () -> KeptLine?, onShown: () -> Unit): TextShape {
    var shown by remember { mutableStateOf(wanted) }
    val kept = remember { arrayOfNulls<KeptLine>(1) }
    val currentLine by rememberUpdatedState(line)
    val currentOnShown by rememberUpdatedState(onShown)
    LaunchedEffect(wanted) {
        if (wanted == shown) return@LaunchedEffect
        // A second change before the first one is laid out keeps the first one's line.
        kept[0] = kept[0] ?: currentLine()
        shown = wanted
        currentOnShown()
    }
    LaunchedEffect(shown) {
        val place = kept[0] ?: return@LaunchedEffect
        // The new letters are laid out by the next frame.
        withFrameNanos { }
        // First, as a finger that scrolls just now ends this effect: a later change must not go back to this line.
        kept[0] = null
        keeper.bringBack(place)
    }
    return shown
}
