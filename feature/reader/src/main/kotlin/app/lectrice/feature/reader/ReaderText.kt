package app.lectrice.feature.reader

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp
import app.lectrice.core.designsystem.HIGHLIGHT_MS
import app.lectrice.core.designsystem.LectriceIcons
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.designsystem.LocalReducedMotion
import app.lectrice.core.designsystem.Text
import app.lectrice.core.designsystem.endFade
import app.lectrice.core.designsystem.rememberReadingLetters
import app.lectrice.core.designsystem.spaceWords
import app.lectrice.core.model.BlockKind
import app.lectrice.core.model.BookmarkState
import app.lectrice.core.model.ColumnWidth
import app.lectrice.core.model.Folding
import app.lectrice.core.model.Lines
import app.lectrice.core.model.ListItems
import app.lectrice.core.model.TextSpan
import kotlin.math.ceil
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where a sentence sits inside a block's text. */
internal class SentenceRange(val id: Int, val start: Int, val end: Int)

/**
 * What the scrolling needs from a laid-out block: the top of a sentence's first line inside the item. A box is followed as a whole,
 * so its sentences count as standing at its top; [placesInBox] says where a line of it really is.
 */
internal class BlockTextLayout(private val ranges: List<SentenceRange>, private val layout: TextLayoutResult, private val textTopPx: Int, private val placesInBox: List<SentenceRange> = emptyList()) {
    fun sentenceTop(sentenceId: Int): Int? = topOf(ranges, sentenceId)

    /** Of the sentence itself, also inside a box. */
    fun placeTop(sentenceId: Int): Int? = topOf(placesInBox, sentenceId) ?: sentenceTop(sentenceId)

    fun sentenceStart(sentenceId: Int): Int? = ranges.firstOrNull { it.id == sentenceId }?.start

    /** The first letter of the line at [y] in the item. */
    fun offsetAt(y: Float): Int = layout.getLineStart(layout.getLineForVerticalPosition(y - textTopPx))

    fun lineTop(offset: Int): Float = textTopPx + layout.getLineTop(layout.getLineForOffset(offset))

    private fun topOf(places: List<SentenceRange>, sentenceId: Int): Int? {
        val range = places.firstOrNull { it.id == sentenceId } ?: return null
        return textTopPx + layout.getLineTop(layout.getLineForOffset(range.start)).toInt()
    }
}

/** Per-block layouts, written by the items as they lay out and read by the follow-scroll (not snapshot state). */
internal class ReaderLayouts {
    private val byBlock = HashMap<Int, BlockTextLayout>()

    fun put(blockIndex: Int, layout: BlockTextLayout) {
        byBlock[blockIndex] = layout
    }

    fun sentenceTop(blockIndex: Int, sentenceId: Int): Int? = byBlock[blockIndex]?.sentenceTop(sentenceId)

    fun placeTop(blockIndex: Int, sentenceId: Int): Int? = byBlock[blockIndex]?.placeTop(sentenceId)

    fun sentenceStart(blockIndex: Int, sentenceId: Int): Int? = byBlock[blockIndex]?.sentenceStart(sentenceId)

    fun offsetAt(blockIndex: Int, y: Float): Int? = byBlock[blockIndex]?.offsetAt(y)

    fun lineTop(blockIndex: Int, offset: Int): Float? = byBlock[blockIndex]?.lineTop(offset)
}

/** What the reader can do in the text. */
internal class ReaderTextHandlers(
    val onTapSentence: (Int) -> Unit,
    val onTapBlock: (Int) -> Unit,
    /** Held at a place in the window. */
    val onHoldSentence: (sentenceId: Int, at: Offset) -> Unit,
    /** What the menu of a held sentence offers; TalkBack has the same without the menu. */
    val onPlayFrom: (Int) -> Unit,
    val onBookmark: (Int) -> Unit,
    val onNote: (Int) -> Unit,
    val onRemoveBookmark: (Int) -> Unit,
    /** A tap on a figure, by block id. */
    val onOpenFigure: (Int) -> Unit,
    /** The page number was pressed: that page as the PDF shows it. */
    val onSeePage: (pdfPage: Int) -> Unit,
)

/** The reader text (file 04): one item per block, keyed by block id; only the current block reads the highlight. */
@Composable
internal fun ReaderText(
    blocks: List<ReaderBlock>,
    shape: TextShape,
    /** The blocks without the current sentence are paler. Without a current one none is: this book isn't read. */
    quietOthers: Boolean,
    readSkipped: Boolean,
    currentSentence: State<Int?>,
    currentBlock: State<Int?>,
    listState: LazyListState,
    layouts: ReaderLayouts,
    contentPadding: PaddingValues,
    scrollConnection: NestedScrollConnection,
    handlers: ReaderTextHandlers,
    /** Block index → its bookmarked sentences. */
    marks: State<Map<Int, Map<Int, BookmarkState>>>,
    /** The sentence whose menu is open. */
    held: State<Int?>,
    /** The words that are looked for ([Folding.query]) are underlined; empty: none. */
    foldedQuery: String,
    pictures: FigurePictures,
    /** The text is laid out in this shape and not drawn yet: what is scrolled now, without an animation, shows at once. */
    onLaidOut: suspend (TextShape) -> Unit,
    modifier: Modifier = Modifier,
) {
    val styles = rememberReaderStyles(shape)
    val scope = rememberCoroutineScope()
    BoxWithConstraints(modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            // The list takes the whole width, so that a finger beside the text scrolls it, too.
            contentPadding = contentPadding.withFreeSides(maxWidth, shape.width, LocalLayoutDirection.current),
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(scrollConnection)
                // Undispatched: an effect, or a coroutine that waits for its turn, comes after the drawing.
                .onGloballyPositioned { scope.launch(start = CoroutineStart.UNDISPATCHED) { onLaidOut(shape) } },
        ) {
            items(blocks, key = { it.id }, contentType = { it.kind }) { block ->
                val highlighted by remember(block.index) {
                    derivedStateOf { if (currentBlock.value == block.index) currentSentence.value else null }
                }
                val marked by remember(block.index) { derivedStateOf { marks.value[block.index].orEmpty() } }
                // The quiet colour is too pale for the background of a held sentence.
                val isPaler by remember(block, quietOthers) {
                    derivedStateOf { quietOthers && currentBlock.value.let { it != null && it != block.index } && block.sentences.none { it.id == held.value } }
                }
                when (block.kind) {
                    BlockKind.Code, BlockKind.Table -> BoxBlock(block, styles, isPaler, readSkipped, highlighted, marked, foldedQuery, layouts, handlers)
                    BlockKind.Figure -> FigureBlock(block, styles.side, pictures, handlers.onOpenFigure, handlers.onSeePage)
                    else -> TextBlock(block, styles, isPaler, highlighted, marked, held, foldedQuery, layouts, handlers)
                }
            }
        }
    }
}

/** What is left of a wide screen ([width]) goes to both sides, in equal parts, so that no line is longer than [column] allows. */
private fun PaddingValues.withFreeSides(width: Dp, column: ColumnWidth, direction: LayoutDirection): PaddingValues {
    val start = calculateStartPadding(direction)
    val end = calculateEndPadding(direction)
    val free = ((width - start - end - column.marginDp.dp * 2 - column.maxTextDp.dp) / 2).coerceAtLeast(0.dp)
    return PaddingValues(start = start + free, top = calculateTopPadding(), end = end + free, bottom = calculateBottomPadding())
}

internal class ReaderStyles(
    val paragraph: TextStyle,
    val h1: TextStyle,
    val h2: TextStyle,
    val h3: TextStyle,
    val footnote: TextStyle,
    val caption: TextStyle,
    val code: TextStyle,
    val cue: TextStyle,
    /** For [spaceWords]. */
    val wordSpacing: TextUnit?,
    /** Between the text and the edge. */
    val side: Dp,
)

@Composable
private fun rememberReaderStyles(shape: TextShape): ReaderStyles {
    val type = LectriceTheme.type
    val letters = rememberReadingLetters(shape.look)
    return remember(shape, type, letters) {
        val textSize = shape.size
        val scale = textSize.scale
        val footnoteSp = ceil(textSize.paragraphSp * FOOTNOTE_SCALE).coerceAtLeast(FOOTNOTE_MIN_SP)
        ReaderStyles(
            paragraph = letters.of(type.serif(textSize.paragraphSp.sp, (textSize.paragraphSp * Lines.Usual.height).sp)),
            footnote = letters.of(type.serif(footnoteSp.sp, (footnoteSp * Lines.Usual.height).sp)),
            h1 = letters.of(type.serif((H1_SP * scale).sp, (H1_LINE_SP * scale).sp, FontWeight.SemiBold)),
            h2 = letters.of(type.serif((H2_SP * scale).sp, (H2_LINE_SP * scale).sp, FontWeight.SemiBold)),
            h3 = letters.of(type.serif((H3_SP * scale).sp, (H3_LINE_SP * scale).sp, FontWeight.Bold)),
            caption = letters.of(type.bodyS.copy(fontStyle = FontStyle.Italic)),
            code = type.code,
            cue = type.cue,
            wordSpacing = letters.wordSpacing,
            side = shape.width.marginDp.dp,
        )
    }
}

/** Where a page number stands inside a block's text. */
private class ChipRange(val chip: PageChip, val at: IntRange)

/** The text of one block with its sentence ranges and the chips drawn inline. */
private class BlockText(val text: AnnotatedString, val ranges: List<SentenceRange>, val chips: List<ChipRange>, val inline: Map<String, InlineTextContent>) {
    /** The text without its page chips, at the same positions. */
    val searched: String by lazy { StringBuilder(text.text).apply { chips.forEach { chip -> chip.at.forEach { setCharAt(it, Folding.SKIPPED) } } }.toString() }
}

@Composable
private fun TextBlock(
    block: ReaderBlock,
    styles: ReaderStyles,
    isPaler: Boolean,
    highlighted: Int?,
    marked: Map<Int, BookmarkState>,
    held: State<Int?>,
    foldedQuery: String,
    layouts: ReaderLayouts,
    handlers: ReaderTextHandlers,
) {
    val c = LectriceTheme.colors
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val chipStyle = LectriceTheme.type.caption
    val style = when (block.kind) {
        BlockKind.Heading -> when (block.level) {
            1 -> styles.h1
            2 -> styles.h2
            else -> styles.h3
        }
        BlockKind.Caption -> styles.caption
        BlockKind.Footnote -> styles.footnote
        else -> styles.paragraph
    }
    val built = remember(block, style, styles.wordSpacing, chipStyle, density) {
        val builder = AnnotatedString.Builder()
        val ranges = ArrayList<SentenceRange>(block.sentences.size)
        val chips = ArrayList<ChipRange>()
        val inline = HashMap<String, InlineTextContent>()
        block.sentences.forEachIndexed { index, sentence ->
            if (index > 0) builder.append(' ')
            block.chipsBeforeSentence[sentence.id]?.let { chip ->
                val id = "chip:${chip.label}"
                if (id !in inline) {
                    // The chip's own paddings in dp plus slack: a placeholder even a pixel short wrapped "p. 3" to "p." (B5).
                    val width = with(density) { (measurer.measure(PAGE_PREFIX + chip.label, chipStyle).size.width.toDp() + CHIP_MARGIN + CHIP_PADDING * 2 + CHIP_SLACK).toSp() }
                    inline[id] = InlineTextContent(Placeholder(width, CHIP_HEIGHT_SP.sp, PlaceholderVerticalAlign.TextCenter)) { PageChipView(chip) }
                }
                val start = builder.length
                builder.appendInlineContent(id, chip.label)
                chips += ChipRange(chip, start until builder.length)
            }
            val start = builder.length
            builder.append(sentence.text)
            ranges += SentenceRange(sentence.id, start, builder.length)
        }
        builder.spaceWords(styles.wordSpacing)
        BlockText(builder.toAnnotatedString(), ranges, chips, inline)
    }
    val range = highlighted?.let { id -> built.ranges.firstOrNull { it.id == id } }
    val found = rememberFoundWords(foldedQuery) { built.searched }
    val text = remember(built, range, c.hlFg, found) {
        if (range == null && found.isEmpty()) return@remember built.text
        AnnotatedString.Builder(built.text).apply {
            range?.let { addStyle(SpanStyle(color = c.hlFg), it.start, it.end) }
            underline(found)
        }.toAnnotatedString()
    }
    val topPadding = when (block.kind) {
        BlockKind.Heading -> if (block.index == 0) 0.dp else headingTopGap(block.level)
        else -> 0.dp
    }
    val bottomPadding = when (block.kind) {
        BlockKind.Heading -> headingBottomGap(block.level)
        else -> PARAGRAPH_GAP
    }
    val topPaddingPx = with(density) { topPadding.roundToPx() }
    val layoutRef = remember { arrayOfNulls<TextLayoutResult>(1) }
    val sentenceActions = rememberSentenceActions(block.sentences, marked, handlers, block.chipsBeforeSentence.values)
    val markedState = marked.spokenState()
    val tapSentence: (Int) -> Unit = if (block.kind == BlockKind.Caption) ({ handlers.onTapBlock(block.index) }) else handlers.onTapSentence
    val isList = block.kind == BlockKind.ListItem
    val isSmallPrint = block.kind == BlockKind.Caption || block.kind == BlockKind.Footnote
    // Its own number stands where the bullet would; the lines after the first hang at the text edge of bulleted items.
    val isNumbered = isList && block.sentences.firstOrNull()?.let { ListItems.hasOwnMarker(it.text) } == true
    val textStyle = if (isNumbered) style.copy(textIndent = TextIndent(restLine = with(density) { (LIST_INDENT - LIST_BULLET_OFFSET).toSp() })) else style
    Box(
        Modifier
            .fillMaxWidth()
            .padding(start = styles.side, end = styles.side, top = topPadding, bottom = bottomPadding)
            .bookmarkSigns(marked, styles.side) {
                layoutRef[0]?.let { layout ->
                    built.ranges.filter { it.id in marked }.groupBy { layout.getLineForOffset(it.start) }
                        .map { (line, sentences) -> SignLine(layout.getLineTop(line), layout.getLineBottom(line), sentences.any { marked[it.id] == BookmarkState.Noted }) }
                }.orEmpty()
            }
            .semantics(mergeDescendants = true) {
                customActions = sentenceActions()
                if (markedState != null) stateDescription = markedState
            },
    ) {
        if (isList && !isNumbered) Text(BULLET, Modifier.padding(start = LIST_BULLET_OFFSET), style = style, color = if (isPaler) c.quiet else c.fg)
        HighlightedText(
            text = text,
            style = textStyle.copy(
                color = when {
                    isPaler -> c.quiet
                    isSmallPrint -> c.fg2
                    else -> c.fg
                },
            ),
            inline = built.inline,
            ranges = built.ranges,
            chips = built.chips,
            range = range,
            held = held,
            layoutRef = layoutRef,
            onLayout = { layout -> layouts.put(block.index, BlockTextLayout(built.ranges, layout, topPaddingPx)) },
            onTapSentence = tapSentence,
            onHoldSentence = handlers.onHoldSentence,
            onSeePage = handlers.onSeePage,
            modifier = when {
                isNumbered -> Modifier.padding(start = LIST_BULLET_OFFSET)
                isList || block.kind == BlockKind.Footnote -> Modifier.padding(start = LIST_INDENT)
                else -> Modifier
            },
        )
    }
}

/** The words that are looked for. Read off the main thread: they come a moment after the text. */
@Composable
private fun rememberFoundWords(foldedQuery: String, text: () -> String): List<TextSpan> {
    if (foldedQuery.isEmpty()) return emptyList()
    val searched = text()
    if (searched.length > MAX_MARKED_CHARS) return emptyList()
    val found by produceState(emptyList<TextSpan>(), searched, foldedQuery) {
        value = withContext(Dispatchers.Default) { Folding.find(searched, foldedQuery, MAX_MARKS_PER_BLOCK) }
    }
    return found
}

private fun AnnotatedString.Builder.underline(found: List<TextSpan>) = found.forEach { addStyle(SpanStyle(textDecoration = TextDecoration.Underline), it.start, it.end) }

/**
 * What holding a sentence offers, and the pages that start in the text, for TalkBack. A paragraph is one stop there, so each of its
 * sentences has its own actions, told apart by its first words.
 */
@Composable
private fun rememberSentenceActions(sentences: List<ReaderSentence>, marked: Map<Int, BookmarkState>, handlers: ReaderTextHandlers, chips: Collection<PageChip> = emptyList()): () -> List<CustomAccessibilityAction> {
    val resources = LocalResources.current
    return remember(sentences, marked, handlers, resources, chips) {
        {
            sentences.asSequence().map { sentenceActions(it, isAlone = sentences.size == 1, it.id in marked, handlers, resources) }.takeWithin(MAX_SENTENCE_ACTIONS) +
                chips.take(MAX_PAGES_WITH_ACTIONS).map { chip -> CustomAccessibilityAction(resources.getString(R.string.see_page_a11y, chip.label)) { handlers.onSeePage(chip.pdfPage); true } }
        }
    }
}

private fun sentenceActions(sentence: ReaderSentence, isAlone: Boolean, isMarked: Boolean, handlers: ReaderTextHandlers, resources: Resources): List<CustomAccessibilityAction> {
    val words = if (isAlone) null else ReaderModel.firstWords(sentence.text, SPOKEN_WORDS_CHARS)
    fun action(@StringRes alone: Int, @StringRes named: Int, run: (Int) -> Unit) =
        CustomAccessibilityAction(if (words == null) resources.getString(alone) else resources.getString(named, words)) { run(sentence.id); true }
    val play = action(R.string.reader_play_from_here, R.string.reader_play_from_a11y, handlers.onPlayFrom)
    if (!isMarked) return listOf(play, action(R.string.bookmark_add, R.string.bookmark_add_a11y, handlers.onBookmark))
    return listOf(
        play,
        action(R.string.note, R.string.note_a11y, handlers.onNote),
        action(R.string.bookmark_remove, R.string.bookmark_remove_a11y, handlers.onRemoveBookmark),
    )
}

/** Whole sentences only, as many as Android has room for. */
internal fun <T> Sequence<List<T>>.takeWithin(max: Int): List<T> {
    var used = 0
    return takeWhile { group -> (used + group.size <= max).also { used += group.size } }.flatten().toList()
}

/** What is read for a code or table block: its cue, or its own first sentence. */
private fun ReaderBlock.idInBox(readSkipped: Boolean): Int? = (if (readSkipped) sentences.firstOrNull() else cue ?: sentences.firstOrNull())?.id

/** Where each sentence starts in the text as printed, which has line breaks where the sentence has none. */
internal fun placesIn(boxText: String, sentences: List<ReaderSentence>): List<SentenceRange> {
    var from = 0
    return sentences.mapNotNull { sentence ->
        val words = sentence.text.split(WHITESPACE).filter(String::isNotEmpty).take(WORDS_TO_FIND)
        if (words.isEmpty()) return@mapNotNull null
        val found = Regex(words.joinToString("\\s+", transform = Regex::escape)).find(boxText, from) ?: return@mapNotNull null
        from = found.range.last + 1
        SentenceRange(sentence.id, found.range.first, found.range.last + 1)
    }
}

/** A line with a sign beside it, in the text's own space. Two bookmarks can start in it; [hasNote] is for any of them. */
private class SignLine(val top: Float, val bottom: Float, val hasNote: Boolean)

/** A small bookmark in the margin, level with each of the lines. */
@Composable
private fun Modifier.bookmarkSigns(marked: Map<Int, BookmarkState>, margin: Dp, lines: () -> List<SignLine>): Modifier {
    if (marked.isEmpty()) return this
    val c = LectriceTheme.colors
    val saved = rememberVectorPainter(LectriceIcons.Bookmark)
    val noted = rememberVectorPainter(LectriceIcons.BookmarkNote)
    return drawBehind {
        val side = SIGN_SIZE.toPx()
        lines().forEach { line ->
            translate(-margin.toPx() / 2 - side / 2, (line.top + line.bottom - side) / 2) { with(if (line.hasNote) noted else saved) { draw(Size(side, side), colorFilter = ColorFilter.tint(c.accent)) } }
        }
    }
}

/** One text with the current sentence's rounded `hl` background drawn behind it, cross-fading 120 ms on change. */
@Composable
private fun HighlightedText(
    text: AnnotatedString,
    style: TextStyle,
    inline: Map<String, InlineTextContent>,
    ranges: List<SentenceRange>,
    chips: List<ChipRange>,
    range: SentenceRange?,
    held: State<Int?>,
    layoutRef: Array<TextLayoutResult?>,
    onLayout: (TextLayoutResult) -> Unit,
    onTapSentence: (Int) -> Unit,
    onHoldSentence: (sentenceId: Int, at: Offset) -> Unit,
    onSeePage: (pdfPage: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LectriceTheme.colors
    val haptics = LocalHapticFeedback.current
    val tap by rememberUpdatedState(onTapSentence)
    val hold by rememberUpdatedState(onHoldSentence)
    val seePage by rememberUpdatedState(onSeePage)
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val reduced = LocalReducedMotion.current
    val progress = remember { Animatable(1f) }
    var shown by remember { mutableStateOf<SentenceRange?>(null) }
    var fading by remember { mutableStateOf<SentenceRange?>(null) }
    LaunchedEffect(range) {
        if (shown === range) return@LaunchedEffect
        fading = shown
        shown = range
        progress.snapTo(0f)
        if (reduced) progress.snapTo(1f) else progress.animateTo(1f, tween(HIGHLIGHT_MS))
        fading = null
    }
    val padPx = with(LocalDensity.current) { HIGHLIGHT_PAD.toPx() }
    val radiusPx = with(LocalDensity.current) { HIGHLIGHT_RADIUS.toPx() }
    BasicText(
        text = text,
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                val layout = layoutRef[0] ?: return@drawBehind
                ranges.firstOrNull { it.id == held.value }?.let { drawHighlight(layout, it, c.accentContainer, padPx, radiusPx) }
                val p = progress.value
                fading?.let { drawHighlight(layout, it, c.hl.copy(alpha = c.hl.alpha * (1f - p)), padPx, radiusPx) }
                shown?.let { drawHighlight(layout, it, c.hl.copy(alpha = c.hl.alpha * p), padPx, radiusPx) }
            }
            .onGloballyPositioned { coordinates = it }
            .pointerInput(ranges, chips) {
                fun sentenceAt(position: Offset): SentenceRange? {
                    val offset = layoutRef[0]?.getOffsetForPosition(position) ?: return null
                    if (chips.any { offset in it.at }) return null
                    return ranges.lastOrNull { it.start <= offset } ?: ranges.firstOrNull()
                }
                /** The number is small, so what is close to it counts, too. */
                fun chipAt(position: Offset): PageChip? {
                    val layout = layoutRef[0] ?: return null
                    return chips.firstOrNull { layout.getBoundingBox(it.at.first).inflate(CHIP_REACH.toPx()).contains(position) }?.chip
                }
                detectTapGestures(
                    onLongPress = { position ->
                        val hit = sentenceAt(position) ?: return@detectTapGestures
                        val place = coordinates.attachedOrNull()?.localToWindow(position) ?: return@detectTapGestures
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        hold(hit.id, place)
                    },
                    onTap = { position -> chipAt(position)?.let { seePage(it.pdfPage) } ?: sentenceAt(position)?.let { tap(it.id) } },
                )
            },
        style = style,
        onTextLayout = { layout ->
            layoutRef[0] = layout
            onLayout(layout)
        },
        inlineContent = inline,
    )
}

private fun DrawScope.drawHighlight(layout: TextLayoutResult, range: SentenceRange, color: Color, padPx: Float, radiusPx: Float) {
    val end = (range.end - 1).coerceAtLeast(range.start)
    if (range.end <= range.start || end >= layout.layoutInput.text.length) return
    val firstLine = layout.getLineForOffset(range.start)
    val lastLine = layout.getLineForOffset(end)
    for (line in firstLine..lastLine) {
        val left = if (line == firstLine) layout.getHorizontalPosition(range.start, usePrimaryDirection = true) else layout.getLineLeft(line)
        val right = if (line == lastLine) layout.getHorizontalPosition(range.end, usePrimaryDirection = true) else layout.getLineRight(line)
        val rect = Rect(minOf(left, right) - padPx, layout.getLineTop(line), maxOf(left, right) + padPx, layout.getLineBottom(line))
        drawRoundRect(color, Offset(rect.left, rect.top), Size(rect.width, rect.height), CornerRadius(radiusPx))
    }
}

/** Code and table blocks: a `bg2` box that scrolls sideways with the right fade, then the "Read as …" cue line. */
@Composable
private fun BoxBlock(block: ReaderBlock, styles: ReaderStyles, isPaler: Boolean, readSkipped: Boolean, highlighted: Int?, marked: Map<Int, BookmarkState>, foldedQuery: String, layouts: ReaderLayouts, handlers: ReaderTextHandlers) {
    val c = LectriceTheme.colors
    val scroll = rememberScrollState()
    val boxText = block.boxText.orEmpty()
    val currentInBox = if (readSkipped && highlighted != null) block.sentences.firstOrNull { it.id == highlighted } else null
    val found = rememberFoundWords(foldedQuery) { boxText }
    val text = remember(boxText, currentInBox, c.hl, c.hlFg, found) {
        val at = currentInBox?.let { boxText.indexOf(it.text.trim()).takeIf { k -> k >= 0 } }
        if (at == null && found.isEmpty()) return@remember AnnotatedString(boxText)
        AnnotatedString.Builder(boxText).apply {
            if (at != null) addStyle(SpanStyle(background = c.hl, color = c.hlFg), at, at + currentInBox.text.trim().length)
            underline(found)
        }.toAnnotatedString()
    }
    val cueCurrent = block.cue != null && highlighted == block.cue.id
    val description = stringResource(if (block.kind == BlockKind.Table) R.string.reader_table_block_a11y else R.string.reader_code_block_a11y)
    val places = remember(block) { placesIn(boxText, block.sentences) }
    val spokenId = block.idInBox(readSkipped)
    val boxActions = rememberSentenceActions(listOfNotNull(spokenId?.let { ReaderSentence(it, description) }), marked, handlers)
    val markedState = marked.spokenState()
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var pressedAt by remember { mutableStateOf(Offset.Zero) }
    val signHeight = with(LocalDensity.current) { SIGN_BOX_LINE.toPx() }
    val shape = RoundedCornerShape(8.dp)
    Column(Modifier.fillMaxWidth().padding(horizontal = styles.side)) {
        block.chipBeforeBlock?.let { chip ->
            PageChipButton(chip, handlers.onSeePage)
            Spacer(Modifier.height(4.dp))
        }
        Box(
            Modifier
                .fillMaxWidth()
                .bookmarkSigns(marked, styles.side) { listOf(SignLine(0f, signHeight, BookmarkState.Noted in marked.values)) }
                .onGloballyPositioned { coordinates = it }
                .pointerInput(Unit) { awaitEachGesture { pressedAt = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position } }
                .clip(shape)
                .background(c.bg2)
                .border(1.dp, c.edge, shape)
                .combinedClickable(
                    onLongClick = spokenId?.let { id -> { coordinates.attachedOrNull()?.let { handlers.onHoldSentence(id, it.localToWindow(pressedAt)) } } },
                    onClick = { handlers.onTapBlock(block.index) },
                )
                .semantics {
                    contentDescription = description
                    customActions = boxActions()
                    if (markedState != null) stateDescription = markedState
                }
                .endFade(scroll, c.bg2),
        ) {
            BasicText(
                text = text,
                modifier = Modifier.horizontalScroll(scroll).padding(12.dp),
                style = styles.code.copy(color = if (isPaler) c.quiet else c.fg),
                onTextLayout = { layout ->
                    val ranges = block.sentences.map { SentenceRange(it.id, 0, 0) } + listOfNotNull(block.cue?.let { SentenceRange(it.id, 0, 0) })
                    layouts.put(block.index, BlockTextLayout(ranges, layout, 0, placesInBox = places))
                },
            )
        }
        if (!readSkipped && block.cue != null) {
            Text(
                stringResource(R.string.reader_read_as, block.cue.text),
                Modifier
                    .padding(top = 8.dp)
                    .then(if (cueCurrent) Modifier.background(c.hl, RoundedCornerShape(HIGHLIGHT_RADIUS)).padding(horizontal = HIGHLIGHT_PAD) else Modifier),
                style = styles.cue,
                color = when {
                    cueCurrent -> c.hlFg
                    isPaler -> c.quiet
                    else -> c.fg2
                },
            )
        }
        Spacer(Modifier.height(PARAGRAPH_GAP))
    }
}

/** "p. 265": Roboto 12/16 `fg2`, 1 dp `line` border, radius 6, height 20, padding 0 6, margin-right 6. */
@Composable
internal fun PageChipView(chip: PageChip) {
    val c = LectriceTheme.colors
    val height = with(LocalDensity.current) { CHIP_HEIGHT_SP.sp.toDp() }
    Box(
        Modifier
            .padding(end = CHIP_MARGIN)
            .height(height)
            .border(1.dp, c.line, RoundedCornerShape(6.dp))
            .padding(horizontal = CHIP_PADDING),
        contentAlignment = Alignment.Center,
    ) {
        Text(PAGE_PREFIX + chip.label, style = LectriceTheme.type.caption, color = c.fg2, maxLines = 1)
    }
}

/** A page number on a line of its own. It takes the space of the number, and touches [CHIP_REACH] around it. */
@Composable
internal fun PageChipButton(chip: PageChip, onSeePage: (pdfPage: Int) -> Unit) {
    val page = if (chip.label == chip.pdfPage.toString()) stringResource(R.string.reader_page_a11y, chip.label) else stringResource(R.string.reader_page_pdf_a11y, chip.label, chip.pdfPage)
    Box(
        Modifier
            .layout { measurable, constraints ->
                val reach = CHIP_REACH.roundToPx()
                val placeable = measurable.measure(constraints.offset(horizontal = 2 * reach, vertical = 2 * reach))
                layout(placeable.width - 2 * reach, placeable.height - 2 * reach) { placeable.place(-reach, -reach) }
            }
            .clip(RoundedCornerShape(CHIP_REACH))
            .clickable(onClickLabel = stringResource(R.string.see_page), role = Role.Button) { onSeePage(chip.pdfPage) }
            .semantics { contentDescription = page }
            .padding(CHIP_REACH),
    ) { PageChipView(chip) }
}

private fun headingTopGap(level: Int): Dp = when (level) {
    1 -> H1_TOP
    2 -> H2_TOP
    else -> H3_TOP
}

private fun headingBottomGap(level: Int): Dp = when (level) {
    1 -> 16.dp
    2 -> 12.dp
    else -> 8.dp
}

/** As on the page: a block this long gets no marks, and nobody looks at more of them. */
private const val MAX_MARKED_CHARS = 50_000
private const val MAX_MARKS_PER_BLOCK = 1_000
/** Compose allows 32 actions on one node. A sentence has two, or three with a bookmark. */
private const val MAX_SENTENCE_ACTIONS = 30
private const val MAX_PAGES_WITH_ACTIONS = 2
private const val SPOKEN_WORDS_CHARS = 30
/** Enough of a sentence to know its place in a box. */
private const val WORDS_TO_FIND = 4
private val WHITESPACE = Regex("\\s+")
private const val FOOTNOTE_SCALE = 0.82f
private const val FOOTNOTE_MIN_SP = 12f
private const val H1_SP = 26f
private const val H1_LINE_SP = 34f
private const val H2_SP = 22f
private const val H2_LINE_SP = 30f
private const val H3_SP = 19f
private const val H3_LINE_SP = 28f
private const val CHIP_HEIGHT_SP = 20
private const val BULLET = "•"
/** A no-break space: the number never wraps away from "p.". */
private const val PAGE_PREFIX = "p.\u00A0"
internal val PARAGRAPH_GAP = 16.dp
private val LIST_INDENT = 24.dp
private val LIST_BULLET_OFFSET = 8.dp
private val CHIP_MARGIN = 6.dp
private val CHIP_PADDING = 6.dp
private val CHIP_SLACK = 1.dp
private val CHIP_REACH = 8.dp
private val HIGHLIGHT_PAD = 2.dp
private val SIGN_SIZE = 14.dp
/** The sign of a box stands beside its first line. */
private val SIGN_BOX_LINE = 40.dp
private val HIGHLIGHT_RADIUS = 4.dp
/* the CSS margins collapse with the 16 dp paragraph gap before them: 48 / 32 / 24 in all */
private val H1_TOP = 32.dp
private val H2_TOP = 16.dp
private val H3_TOP = 8.dp
