package app.lectrice.feature.reader

import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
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
import kotlinx.coroutines.coroutineScope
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

    /** A page on its way to the next sentence stands still. False: a finger scrolls, and that goes on. */
    suspend fun stop(): Boolean = coroutineScope {
        val stopping = launch { listState.stopScroll() }
        stopping.join()
        !stopping.isCancelled
    }

    /** The next layout is the one of the new text, and in it [line] stands where it stands now. */
    fun hold(line: KeptLine) {
        held = line
        // Its block begins there: near enough that hardly anything is laid out in vain, and in view however small it gets.
        listState.requestScrollToItem(line.blockIndex, offsetFor(line, inItem = 0f))
    }

    /** The text is laid out and not drawn yet: now it is known where in its block the line went. */
    suspend fun laidOut() {
        val line = held ?: return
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
    val kept = remember { arrayOfNulls<KeptLine>(1) }
    val currentLine by rememberUpdatedState(line)
    val currentOnShown by rememberUpdatedState(onShown)
    LaunchedEffect(wanted) {
        if (wanted == shown) return@LaunchedEffect
        kept[0] = if (keeper.stop()) currentLine() else null
        shown = wanted
        currentOnShown()
    }
    // Held only now that the new text is composed. Until then a touch, a screen reader or Android itself can have the old one laid out
    // once more, and that would use the line up.
    SideEffect {
        kept[0]?.let(keeper::hold)
        kept[0] = null
    }
    return shown
}
