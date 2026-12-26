package app.lectrice.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lectrice.core.designsystem.BottomSheet
import app.lectrice.core.designsystem.Divider
import app.lectrice.core.designsystem.LectriceIcon
import app.lectrice.core.designsystem.LectriceIconButton
import app.lectrice.core.designsystem.LectriceIcons
import app.lectrice.core.designsystem.LectriceMenu
import app.lectrice.core.designsystem.LectriceTextButton
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.designsystem.ListRow
import app.lectrice.core.designsystem.LocalReducedMotion
import app.lectrice.core.designsystem.MenuEntry
import app.lectrice.core.designsystem.SearchField
import app.lectrice.core.designsystem.SectionHeader
import app.lectrice.core.designsystem.SheetBottomSpacer
import app.lectrice.core.designsystem.SheetHeader
import app.lectrice.core.designsystem.Text
import app.lectrice.core.model.Folding
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** What the Chapters sheet asks of its host besides the search and the bookmarks. */
internal class ChaptersHandlers(
    val onPickChapter: (sentenceId: Int) -> Unit,
    /** It can be at any sentence of the shown text. */
    val onPickBookmark: (sentenceId: Int) -> Unit,
    /** Words that were found in the text. */
    val onPickPlace: (sentenceId: Int) -> Unit,
    /** "Note…" of a bookmark. */
    val onNote: (sentenceId: Int) -> Unit,
    val onBack: () -> Unit,
    val onDismiss: () -> Unit,
)

/**
 * R8 (file 07 §3.4) and "F5 A": one full-height list for finding things in the book. Bookmarks, then the outline, whose level-1 rows
 * stick while their children scroll and whose current path has the accent bar. While the field holds words, what they find takes
 * their place. [startsInField]: opened to look for something, with the words of the last time. Opened for the chapters, it shows them.
 */
@Composable
internal fun ChaptersSheet(state: ReaderUiState, actions: ReaderActions, startsInField: Boolean, handlers: ChaptersHandlers) {
    val title = stringResource(R.string.chapters_title)
    val outline = (state.content as? ReaderContent.Ready)?.outline.orEmpty()
    // The field's own copy: typing must not wait for the way through the state.
    var query by rememberSaveable { mutableStateOf(if (startsInField) state.find.query else "") }
    LaunchedEffect(query) { actions.find(query) }
    val fieldFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (startsInField) fieldFocus.requestFocus() }
    val isFinding = Folding.query(query).length >= BookFinder.MIN_QUERY_CHARS
    BottomSheet(handlers.onDismiss, contentDescription = title, fullHeight = true) {
        SheetHeader(title) { LectriceIconButton(LectriceIcons.Close, stringResource(R.string.common_close), handlers.onDismiss) }
        val label = stringResource(R.string.chapters_find)
        SearchField(
            value = query,
            onValueChange = { query = it.take(BookFinder.MAX_QUERY_CHARS) },
            placeholder = label,
            clearDescription = stringResource(R.string.chapters_clear),
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
            contentDescription = label,
            focusRequester = fieldFocus,
        )
        if (isFinding) {
            FoundList(state.find, actions, handlers)
        } else {
            // Above the list, which opens scrolled to the current chapter.
            state.back?.let { BackRow(it, handlers.onBack) }
            PlacesList(outline, state.bookmarks, actions, handlers)
        }
    }
}

/** The bookmarks above the chapters. */
@Composable
private fun PlacesList(outline: List<OutlineRow>, bookmarks: List<BookmarkRow>, actions: ReaderActions, handlers: ChaptersHandlers) {
    val c = LectriceTheme.colors
    var showsAll by rememberSaveable { mutableStateOf(false) }
    val shown = if (showsAll) bookmarks else bookmarks.take(BOOKMARKS_AT_FIRST)
    val hasFold = bookmarks.size > BOOKMARKS_AT_FIRST
    // The header, the lines, "Show all" and the header of the chapters.
    val rowsBeforeOutline = if (bookmarks.isEmpty()) 0 else shown.size + (if (hasFold) 1 else 0) + 2
    val sticky = remember(outline) { outline.any { it.level > 1 } }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val reduced = LocalReducedMotion.current
    HideKeyboardOnDrag(listState)

    // Opens at the current chapter; from the top when that is in view there, so the bookmarks are seen too.
    LaunchedEffect(Unit) {
        val current = outline.indexOfLast { it.onPath }.takeIf { it >= 0 } ?: return@LaunchedEffect
        val index = rowsBeforeOutline + current
        val layout = snapshotFlow { listState.layoutInfo }.first { it.totalItemsCount > 0 }
        val isInView = layout.visibleItemsInfo.any { it.index == index && it.offset + it.size <= layout.viewportEndOffset }
        if (!isInView) listState.scrollToItem(index, -(layout.viewportSize.height / 2 - CENTRE_ROW_GUESS))
    }
    val bookmarksAreAbove by remember(rowsBeforeOutline) { derivedStateOf { rowsBeforeOutline > 0 && listState.firstVisibleItemIndex >= rowsBeforeOutline - 1 } }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            if (bookmarks.isNotEmpty()) {
                bookmarkItems(bookmarks, shown, hasFold, showsAll, { showsAll = !showsAll }, actions, handlers)
                item("chaptersHeader") { SectionHeader(stringResource(R.string.chapters_title)) }
            }
            outlineItems(outline, sticky, handlers.onPickChapter)
            if (outline.isEmpty()) item("empty") { Note(stringResource(R.string.chapters_empty)) }
            item("bottom") { SheetBottomSpacer() }
        }
        if (bookmarksAreAbove) {
            FloatingChip(
                LectriceIcons.ArrowUpward,
                stringResource(R.string.bookmarks_title, bookmarks.count { !it.isDeleted }),
                stringResource(R.string.bookmarks_show_a11y),
                Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(LectriceTheme.space.l),
                tint = c.accent,
            ) { scope.launch { if (reduced) listState.scrollToItem(0) else listState.animateScrollToItem(0) } }
        }
    }
}

private fun LazyListScope.bookmarkItems(all: List<BookmarkRow>, shown: List<BookmarkRow>, hasFold: Boolean, showsAll: Boolean, onFold: () -> Unit, actions: ReaderActions, handlers: ChaptersHandlers) {
    item("bookmarksHeader") { SectionHeader(stringResource(R.string.bookmarks_title, all.count { !it.isDeleted })) }
    items(shown, key = { "bookmark-${it.sentenceId}" }) { row ->
        if (row.isDeleted) DeletedBookmarkLine(actions::undoDeleteBookmark) else BookmarkLine(row, onPick = { handlers.onPickBookmark(row.sentenceId) }, onNote = { handlers.onNote(row.sentenceId) }, onDelete = { actions.deleteBookmark(row.sentenceId) })
    }
    if (hasFold) {
        item("bookmarksFold") {
            LectriceTextButton(if (showsAll) stringResource(R.string.bookmarks_fewer) else stringResource(R.string.bookmarks_all, all.size), onFold, Modifier.padding(start = 4.dp), style = LectriceTheme.type.label)
        }
    }
}

/** A note comes first, the words of its sentence under it. */
@Composable
private fun BookmarkLine(row: BookmarkRow, onPick: () -> Unit, onNote: () -> Unit, onDelete: () -> Unit) {
    val c = LectriceTheme.colors
    var menuOpen by remember { mutableStateOf(false) }
    val words = row.firstWords.ifEmpty { stringResource(R.string.bookmark) }
    val label = row.note?.let { ReaderModel.firstWords(it, ReaderModel.BOOKMARK_WORDS_CHARS) } ?: words
    val spoken = if (row.note == null) words else stringResource(R.string.bookmark_row_note_a11y, label, words)
    val description = if (row.pageLabel == null) spoken else stringResource(R.string.chapters_row_a11y, spoken, row.pageLabel)
    val noteLabel = stringResource(R.string.note_open)
    val deleteLabel = stringResource(R.string.bookmark_delete)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .combinedClickable(role = Role.Button, onLongClick = { menuOpen = true }, onClick = onPick)
                .semantics(mergeDescendants = true) {
                    contentDescription = description
                    customActions = listOf(CustomAccessibilityAction(noteLabel) { onNote(); true }, CustomAccessibilityAction(deleteLabel) { onDelete(); true })
                }
                .padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LectriceIcon(if (row.note == null) LectriceIcons.Bookmark else LectriceIcons.BookmarkNote, null, tint = c.accent, size = LectriceTheme.size.icon)
            Column(Modifier.weight(1f)) {
                if (row.note == null) {
                    Text(words, style = LectriceTheme.type.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else {
                    Text(row.note, style = LectriceTheme.type.rowTitle.copy(fontWeight = FontWeight.SemiBold, textDirection = TextDirection.Content), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(words, style = LectriceTheme.type.bodyS, color = c.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            row.pageLabel?.let { Text(it, style = LectriceTheme.type.caption, color = c.fg2, maxLines = 1) }
        }
        Box {
            LectriceIconButton(LectriceIcons.MoreVert, stringResource(R.string.bookmark_more_a11y, label), { menuOpen = true }, tint = c.fg2, iconSize = LectriceTheme.size.icon)
            if (menuOpen) LectriceMenu(listOf(MenuEntry(noteLabel, LectriceIcons.Edit, onPick = onNote), MenuEntry(deleteLabel, LectriceIcons.Delete, isDestructive = true, onPick = onDelete)), onDismiss = { menuOpen = false })
        }
    }
}

/** In the place of the line that was deleted, for as long as it can be brought back. */
@Composable
private fun DeletedBookmarkLine(onUndo: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.bookmark_deleted), Modifier.weight(1f), style = LectriceTheme.type.body, color = LectriceTheme.colors.fg2)
        LectriceTextButton(stringResource(R.string.bookmark_undo), onUndo, style = LectriceTheme.type.label)
    }
}

/**
 * "F5 A": chapters by their title, bookmarks by their note, then places in the text, each in the order of the book. The first two do what
 * they do in their own lists.
 */
@Composable
private fun FoundList(find: FindUi, actions: ReaderActions, handlers: ChaptersHandlers) {
    val listState = rememberLazyListState()
    HideKeyboardOnDrag(listState)
    LaunchedEffect(find.foldedQuery) { listState.scrollToItem(0) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.let { (it.visibleItemsInfo.lastOrNull()?.index ?: 0) >= it.totalItemsCount - LOAD_MORE_AHEAD } to listState.layoutInfo.totalItemsCount }
            .distinctUntilChanged()
            .collect { (isNearEnd, _) -> if (isNearEnd) actions.loadMoreFound() }
    }
    val total = find.total?.let { if (find.isCountCut) stringResource(R.string.find_count_cut) else stringResource(R.string.find_count, it) }
    val spoken = when {
        find.isSearching || total == null -> ""
        find.isEmpty -> stringResource(R.string.find_none_a11y)
        else -> stringResource(R.string.find_result_a11y, find.chapters.size, find.notes.size, total)
    }
    Box(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = spoken })
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        if (find.chapters.isNotEmpty()) {
            item("chapters") { SectionHeader(stringResource(R.string.find_chapters, find.chapters.size)) }
            items(find.chapters) { FoundLine(it, handlers.onPickChapter) }
        }
        if (find.notes.isNotEmpty()) {
            item("notes") { SectionHeader(stringResource(R.string.find_notes, find.notes.size)) }
            items(find.notes) { FoundLine(it, handlers.onPickBookmark) }
        }
        if (find.places.isNotEmpty() && total != null) {
            item("text") { SectionHeader(stringResource(R.string.find_text, total)) }
            items(find.places) { FoundLine(it, handlers.onPickPlace) }
        }
        when {
            find.isFailed -> item("failed") {
                Column(Modifier.padding(top = 16.dp)) {
                    Text(stringResource(R.string.find_failed), Modifier.padding(horizontal = 16.dp), style = LectriceTheme.type.body, color = LectriceTheme.colors.errFg)
                    LectriceTextButton(stringResource(R.string.reader_try_again), actions::retryFind, Modifier.padding(start = 4.dp))
                }
            }
            find.isEmpty -> item("none") { Note(stringResource(R.string.find_none, find.query.trim())) }
            find.total == null && find.chapters.isEmpty() -> item("searching") { Note(stringResource(R.string.find_searching)) }
        }
        item("bottom") {
            SheetBottomSpacer()
            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.ime))
        }
    }
}

@Composable
private fun FoundLine(row: FoundRow, onPick: (sentenceId: Int) -> Unit) {
    val c = LectriceTheme.colors
    val description = stringResource(R.string.chapters_row_a11y, row.before + row.matched + row.after, row.pageLabel)
    val text = remember(row) {
        buildAnnotatedString {
            append(row.before)
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(row.matched) }
            append(row.after)
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button) { onPick(row.sentenceId) }
            .semantics(mergeDescendants = true) { contentDescription = description }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Large letters leave room for a few words only, so the found one may be on the second line.
        val lines = if (LocalDensity.current.fontScale < LARGE_FONT_SCALE) 1 else 2
        BasicText(text, Modifier.weight(1f), style = LectriceTheme.type.body.copy(color = c.fg), maxLines = lines, overflow = TextOverflow.Ellipsis)
        Text(row.pageLabel, style = LectriceTheme.type.caption, color = c.fg2, maxLines = 1)
    }
}

@Composable
private fun Note(text: String) = Text(text, Modifier.padding(horizontal = 16.dp, vertical = 24.dp), style = LectriceTheme.type.body, color = LectriceTheme.colors.fg2)

@Composable
private fun HideKeyboardOnDrag(listState: LazyListState) {
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { if (it is DragInteraction.Start) keyboard?.hide() }
    }
}

@Composable
private fun BackRow(back: BackUi, onBack: () -> Unit) {
    val spoken = back.spokenLabel()
    ListRow(
        stringResource(R.string.chapters_back),
        Modifier.semantics { contentDescription = spoken },
        leading = { LectriceIcon(LectriceIcons.Undo, null, tint = LectriceTheme.colors.accent) },
        onClick = onBack,
        trailing = { Text(stringResource(R.string.page_short, back.pageLabel), style = LectriceTheme.type.caption, color = LectriceTheme.colors.fg2, maxLines = 1) },
    )
    Divider(inset = 0.dp)
}

private fun LazyListScope.outlineItems(rows: List<OutlineRow>, sticky: Boolean, onPick: (sentenceId: Int) -> Unit) {
    rows.forEach { row ->
        if (sticky && row.level == 1) {
            stickyHeader(key = "chapter-${row.index}") { OutlineRowView(row, header = true, onPick = onPick) }
        } else {
            item(key = "chapter-${row.index}") { OutlineRowView(row, header = false, onPick = onPick) }
        }
    }
}

@Composable
private fun OutlineRowView(row: OutlineRow, header: Boolean, onPick: (sentenceId: Int) -> Unit) {
    val c = LectriceTheme.colors
    val type = LectriceTheme.type
    val style: TextStyle = when (row.level) {
        1 -> type.rowTitle
        2 -> type.body.copy(fontSize = 15.sp, lineHeight = 20.sp)
        else -> type.bodyS
    }
    val color = if (row.onPath) c.fg else if (row.level >= 3) c.fg2 else c.fg
    val indent = when (row.level) {
        1 -> 16.dp
        2 -> 32.dp
        else -> 48.dp
    }
    val description = stringResource(if (row.onPath) R.string.chapters_row_current_a11y else R.string.chapters_row_a11y, row.title, row.pageLabel)
    Box(
        Modifier
            .fillMaxWidth()
            .then(if (header) Modifier.background(c.bg2) else Modifier)
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button) { onPick(row.sentenceId) }
            .drawBehind { if (row.onPath) drawRect(c.accent, size = Size(PATH_BAR.toPx(), size.height)) }
            .semantics(mergeDescendants = true) {
                contentDescription = description
                if (row.level == 1) heading()
            },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = indent, end = 16.dp, top = if (row.level >= 3) 10.dp else 12.dp, bottom = if (row.level >= 3) 10.dp else 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                row.title,
                Modifier.weight(1f),
                style = style.copy(fontWeight = if (row.onPath) FontWeight.SemiBold else style.fontWeight),
                color = color,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(row.pageLabel, style = type.caption, color = c.fg2, maxLines = 1)
        }
        if (header) Divider(Modifier.align(Alignment.BottomCenter), inset = 0.dp)
    }
}

private const val CENTRE_ROW_GUESS = 24
private const val BOOKMARKS_AT_FIRST = 3
private const val LOAD_MORE_AHEAD = 5
private const val LARGE_FONT_SCALE = 1.5f
private val PATH_BAR = 3.dp
