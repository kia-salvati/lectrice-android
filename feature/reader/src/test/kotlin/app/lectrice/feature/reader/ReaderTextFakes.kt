package app.lectrice.feature.reader

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import app.lectrice.core.model.BlockKind
import app.lectrice.core.model.BookmarkState
import app.lectrice.core.model.PageLook
import app.lectrice.core.model.TextSize

private const val WORDS = "with quite a few calm words in a row, one line after the other, so that it needs more than one of them also on a wide screen."

/** Twenty paragraphs of three sentences. The ids of the sentences are 0 to 59. */
internal val testBlocks = testBook(20)

/** The ids of the sentences are three times the number of their paragraph, and the two after it. */
internal fun testBook(paragraphs: Int) = List(paragraphs) { index ->
    val sentences = List(3) { ReaderSentence(index * 3 + it, if (it == 0) "Paragraph $index $WORDS" else "Sentence $it of it $WORDS") }
    ReaderBlock(index, index, BlockKind.Paragraph, level = 0, sentences, boxText = null, cue = null, chipBeforeBlock = null, chipsBeforeSentence = emptyMap())
}

internal val noTextHandlers = ReaderTextHandlers({}, {}, { _, _ -> }, {}, {}, {}, {}, {}, {})

/** The text alone, as the reader's screen shows it. */
@Composable
internal fun TestReaderText(
    list: LazyListState,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    shape: TextShape = TextShape(TextSize.DEFAULT, PageLook()),
    layouts: ReaderLayouts = remember { ReaderLayouts() },
    handlers: ReaderTextHandlers = noTextHandlers,
    current: ReaderSentence? = null,
    quietOthers: Boolean = false,
    marks: Map<Int, Map<Int, BookmarkState>> = emptyMap(),
    held: ReaderSentence? = null,
    blocks: List<ReaderBlock> = testBlocks,
    onLaidOut: suspend (TextShape) -> Unit = {},
) = ReaderText(
    blocks = blocks,
    shape = shape,
    quietOthers = quietOthers,
    readSkipped = false,
    currentSentence = rememberUpdatedState(current?.id),
    currentBlock = rememberUpdatedState(blocks.firstOrNull { current in it.sentences }?.index),
    listState = list,
    layouts = layouts,
    contentPadding = contentPadding,
    scrollConnection = remember { object : NestedScrollConnection {} },
    handlers = handlers,
    marks = rememberUpdatedState(marks),
    held = rememberUpdatedState(held?.id),
    foldedQuery = "",
    pictures = remember { FigurePictures({ null }) },
    onLaidOut = onLaidOut,
    modifier = modifier,
)
