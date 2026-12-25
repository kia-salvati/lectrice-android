package app.lectrice.feature.reader

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import app.lectrice.core.model.BlockKind
import app.lectrice.core.model.TextSize

private const val WORDS = "with quite a few calm words in a row, one line after the other, so that it needs more than one of them also on a wide screen."

/** Twenty paragraphs of three sentences. The ids of the sentences are 0 to 59. */
internal val testBlocks = List(20) { index ->
    val sentences = List(3) { ReaderSentence(index * 3 + it, if (it == 0) "Paragraph $index $WORDS" else "Sentence $it of it $WORDS") }
    ReaderBlock(index, index, BlockKind.Paragraph, level = 0, sentences, boxText = null, cue = null, chipBeforeBlock = null, chipsBeforeSentence = emptyMap())
}

internal val noTextHandlers = ReaderTextHandlers({}, {}, { _, _ -> }, {}, {}, {}, {}, {}, {})

/** The text alone, as the reader's screen shows it. */
@Composable
internal fun TestReaderText(list: LazyListState, contentPadding: PaddingValues = PaddingValues(), textSize: TextSize = TextSize.DEFAULT) = ReaderText(
    blocks = testBlocks,
    textSize = textSize,
    readSkipped = false,
    currentSentence = remember { mutableStateOf(null) },
    currentBlock = remember { mutableStateOf(null) },
    listState = list,
    layouts = remember { ReaderLayouts() },
    contentPadding = contentPadding,
    scrollConnection = remember { object : NestedScrollConnection {} },
    handlers = noTextHandlers,
    marks = remember { mutableStateOf(emptyMap()) },
    held = remember { mutableStateOf(null) },
    foldedQuery = "",
    pictures = remember { FigurePictures({ null }) },
)
