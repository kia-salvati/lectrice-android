package app.lectrice.feature.library

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.lectrice.core.designsystem.Banner
import app.lectrice.core.designsystem.BannerAction
import app.lectrice.core.designsystem.BannerKind
import app.lectrice.core.designsystem.BottomSheet
import app.lectrice.core.designsystem.CheckboxRow
import app.lectrice.core.designsystem.CoverTile
import app.lectrice.core.designsystem.Divider
import app.lectrice.core.designsystem.Equalizer
import app.lectrice.core.designsystem.FirstThatFits
import app.lectrice.core.designsystem.LectriceCard
import app.lectrice.core.designsystem.LectriceDialog
import app.lectrice.core.designsystem.LectriceIcon
import app.lectrice.core.designsystem.LectriceIconButton
import app.lectrice.core.designsystem.LectriceIcons
import app.lectrice.core.designsystem.LectriceSnackbar
import app.lectrice.core.designsystem.LectriceTextButton
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.designsystem.LinearProgress
import app.lectrice.core.designsystem.ListRow
import app.lectrice.core.designsystem.LocalBottomRoom
import app.lectrice.core.designsystem.MessagesStandHere
import app.lectrice.core.designsystem.NameDialog
import app.lectrice.core.designsystem.PlaceholderBlock
import app.lectrice.core.designsystem.PlayButton
import app.lectrice.core.designsystem.PrimaryButton
import app.lectrice.core.designsystem.ProgressBarSmall
import app.lectrice.core.designsystem.SaysOwnMessage
import app.lectrice.core.designsystem.SheetBottomSpacer
import app.lectrice.core.designsystem.StatusLine
import app.lectrice.core.designsystem.StatusBarScrim
import app.lectrice.core.designsystem.Text
import app.lectrice.core.designsystem.UsesScreen
import app.lectrice.core.model.BookNames
import app.lectrice.core.model.BookProgress
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.Progress
import app.lectrice.core.model.Sizes
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged

/** L1–L7 (files 02, 03 §3.6, 21). Business state comes from [state]; only the remove checkbox is screen-local. */
@Composable
fun LibraryScreen(state: LibraryUiState, actions: LibraryActions, onPickPdf: () -> Unit, onPickAudiobook: () -> Unit = {}) {
    val c = LectriceTheme.colors
    var importMenuOpen by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = importMenuOpen || state.rename != null || state.removeConfirm != null || state.bookSheet != null || state.importErrors.isNotEmpty() || state.audiobookBookMissing != null) {
        when {
            importMenuOpen -> importMenuOpen = false
            state.rename != null -> actions.cancelRename()
            state.removeConfirm != null -> actions.cancelRemove()
            state.bookSheet != null -> actions.closeBookSheet()
            state.importErrors.isNotEmpty() -> actions.dismissImportErrors()
            else -> actions.dismissBookMissing()
        }
    }
    Box(Modifier.fillMaxSize().background(c.bg)) {
        if (state.isEmpty) EmptyLibrary(state.damaged, state.waitingBooks, actions::openSettings) else LibraryList(state, actions)
        StatusBarScrim(Modifier.align(Alignment.TopCenter))
        if (importMenuOpen) {
            UsesScreen()
            Box(Modifier.fillMaxSize().clickable(interactionSource = null, indication = null) { importMenuOpen = false })
            ImportMenu(
                onPdf = { importMenuOpen = false; onPickPdf() },
                onAudiobook = { importMenuOpen = false; onPickAudiobook() },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
        OpenPdfButton({ importMenuOpen = !importMenuOpen }, Modifier.align(Alignment.BottomEnd))
        state.snackbar?.let { LibrarySnackbarHost(it, actions, Modifier.align(Alignment.BottomCenter)) }
        state.bookSheet?.let { BookSheet(it, canExport = !state.isVoiceMissing, actions) }
        state.rename?.let { RenameDialog(it, actions) }
        state.removeConfirm?.let { RemoveDialog(it, stopsVoice = it.documentId == state.listenedToId, actions) }
        state.incomingConfirm?.let { IncomingDialog(it, actions) } ?: FileMessages(state, actions, onPickPdf)
    }
}

/** What went wrong with an earlier file. It waits while the question about the next one is open, so it counts as seen only when it was. */
@Composable
private fun FileMessages(state: LibraryUiState, actions: LibraryActions, onPickPdf: () -> Unit) {
    if (state.importErrors.isNotEmpty()) ImportErrorSheet(state.importErrors, actions::dismissImportErrors)
    state.audiobookBookMissing?.let { AudiobookBookMissingSheet(onOpenPdf = { actions.dismissBookMissing(); onPickPdf() }, onNotNow = actions::dismissBookMissing) }
    if (state.importErrors.isEmpty() && state.audiobookBookMissing == null) return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, state.importErrors, state.audiobookBookMissing) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(MESSAGE_READ_MS)
            actions.messageSeen()
        }
    }
}

/** A file from another app: asked before anything is copied or read. Tapping outside is "Not now". */
@Composable
private fun IncomingDialog(confirm: IncomingConfirm, actions: LibraryActions) {
    BackHandler { actions.declineIncoming(confirm.key) }
    LectriceDialog(
        title = stringResource(if (confirm.isAudiobook) R.string.incoming_title_audiobook else R.string.incoming_title_pdf, confirm.displayName),
        body = stringResource(if (confirm.isAudiobook) R.string.incoming_body_audiobook else R.string.incoming_body_pdf),
        onDismiss = { actions.declineIncoming(confirm.key) },
    ) {
        LectriceTextButton(stringResource(R.string.incoming_not_now), { actions.declineIncoming(confirm.key) })
        LectriceTextButton(stringResource(if (confirm.isAudiobook) R.string.incoming_link else R.string.incoming_import), { actions.acceptIncoming(confirm.key) })
    }
}

@Composable
private fun LibraryHeader(onSettings: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 56.dp).padding(start = LectriceTheme.space.l, end = LectriceTheme.space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.library_title), Modifier.weight(1f).semantics { heading() }, style = LectriceTheme.type.libraryTitle)
        LectriceIconButton(LectriceIcons.Settings, stringResource(R.string.library_settings), onSettings)
    }
}

@Composable
private fun LibraryList(state: LibraryUiState, actions: LibraryActions) {
    val listState = rememberLazyListState()
    var showPlaceholders by remember { mutableStateOf(false) }
    LaunchedEffect(state.loading) {
        showPlaceholders = false
        if (state.loading) {
            delay(PLACEHOLDER_DELAY_MS)
            showPlaceholders = true
        }
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index to listState.layoutInfo.totalItemsCount }
            .distinctUntilChanged()
            .collect { (last, total) -> if (last != null && last >= total - 1 - LOAD_MORE_AHEAD) actions.loadMore() }
    }
    LaunchedEffect(listState) {
        snapshotFlow { if (listState.isScrollInProgress) emptySet() else listState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String }.toSet() }
            .distinctUntilChanged()
            .collect(actions::rowsSeen)
    }
    DisposableEffect(actions) { onDispose { actions.rowsSeen(emptySet()) } }
    KeepRowsInPlace(listState, state)
    val stacked = LocalDensity.current.fontScale >= STACK_FONT_SCALE
    val canExport = !state.isVoiceMissing
    val bottomSpace = maxOf(LIST_BOTTOM_SPACE, WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + LocalBottomRoom.current)
    LazyColumn(state = listState, contentPadding = PaddingValues(bottom = bottomSpace), modifier = Modifier.fillMaxSize()) {
        item("header") { LibraryHeader(actions::openSettings) }
        if (state.listFailed) {
            item("listFailed") {
                Banner(BannerKind.Err, LectriceIcons.Error, stringResource(R.string.library_list_failed), Modifier.padding(start = LectriceTheme.space.l, end = LectriceTheme.space.l, bottom = LectriceTheme.space.l)) {
                    BannerAction(stringResource(R.string.library_banner_try_again), BannerKind.Err, actions::retryList)
                }
            }
        }
        state.banner?.let { banner -> item("banner") { LibraryBannerView(banner, actions::bannerAction, Modifier.padding(start = LectriceTheme.space.l, end = LectriceTheme.space.l, bottom = LectriceTheme.space.l)) } }
        state.continueCard?.let { card -> item("card") { ContinueCardView(card, canExport, actions, stacked) } }
        item("recent") {
            Text(stringResource(R.string.library_recent), Modifier.padding(start = LectriceTheme.space.l, top = LectriceTheme.space.xl, end = LectriceTheme.space.l).semantics { heading() }, style = LectriceTheme.type.sectionHeader)
        }
        state.damaged?.let { damaged -> item("damaged") { DamagedText(damaged, Modifier.padding(horizontal = LectriceTheme.space.l, vertical = LectriceTheme.space.s)) } }
        itemsIndexed(state.imports, key = { _, row -> "import-${row.key}" }) { _, row ->
            ImportRowView(row, stacked, onCancel = { actions.cancelImport(row.key) })
            Divider(inset = 72.dp)
        }
        itemsIndexed(state.recent, key = { _, row -> row.documentId }) { index, row ->
            RecentRowView(row, canExport, actions, stacked)
            if (index < state.recent.lastIndex) Divider(inset = 72.dp)
        }
        if (showPlaceholders && state.loading) {
            items(PLACEHOLDER_ROWS) { PlaceholderRow() }
        }
    }
}

/**
 * Another book can come to the top while somebody looks further down: "Go back" is pressed, or Play on a headset. The rows that he sees stay where
 * they are. Left alone, the list would follow the row that goes up, or move by the height of the card.
 */
@Composable
private fun KeepRowsInPlace(listState: LazyListState, state: LibraryUiState) {
    val onTop = listOf(state.continueCard?.documentId, state.recent.firstOrNull()?.takeIf { it.inPlayer != null }?.documentId)
    val before = remember { arrayOf(onTop) }
    // After the change is known, and before the list is laid out with it.
    SideEffect {
        if (before[0] == onTop) return@SideEffect
        val moved = before[0] + onTop
        before[0] = onTop
        if (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) return@SideEffect
        val (place, row) = listState.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull { item ->
            state.recent.indexOfFirst { it.documentId == item.key && it.documentId !in moved }.takeIf { it >= 0 }?.let { item.offset to it }
        } ?: return@SideEffect
        listState.requestScrollToItem(state.itemsAboveBooks() + row, -place)
    }
}

/** As [LibraryList] puts them: the header, "Recent", and what is there now and then. */
private fun LibraryUiState.itemsAboveBooks(): Int = 2 + listOf(listFailed, banner != null, continueCard != null, damaged != null).count { it } + imports.size

@Composable
private fun LibraryBannerView(banner: LibraryBanner, onAction: () -> Unit, modifier: Modifier) {
    when (banner) {
        LibraryBanner.VoiceNotInstalled -> Banner(BannerKind.Warn, LectriceIcons.Warning, stringResource(R.string.library_banner_voice_missing), modifier) {
            BannerAction(stringResource(R.string.library_banner_download), BannerKind.Warn, onAction)
        }
        is LibraryBanner.Downloading -> Banner(
            BannerKind.Warn,
            LectriceIcons.Download,
            stringResource(if (banner.paused) R.string.library_banner_paused else R.string.library_banner_downloading, banner.modelTitle, banner.percent),
            modifier,
            extra = { LinearProgress(banner.percent / PERCENT, Modifier.padding(top = LectriceTheme.space.s)) },
        ) { BannerAction(stringResource(R.string.library_banner_details), BannerKind.Warn, onAction) }
        is LibraryBanner.EngineFailed -> Banner(BannerKind.Err, LectriceIcons.Error, stringResource(if (banner.lowMemory) R.string.library_banner_low_memory else R.string.library_banner_engine_failed), modifier) {
            BannerAction(stringResource(R.string.library_banner_try_again), BannerKind.Err, onAction)
        }
    }
}

@Composable
private fun ContinueCardView(card: ContinueCard, canExport: Boolean, actions: LibraryActions, stacked: Boolean) {
    val c = LectriceTheme.colors
    val bookActions = bookActions(card.documentId, canExport, actions)
    LectriceCard(
        Modifier
            .padding(horizontal = LectriceTheme.space.l)
            .fillMaxWidth()
            .combinedClickable(interactionSource = null, indication = ripple(), onClick = { actions.openBook(card.documentId) }, onLongClick = { actions.openBookSheet(card.documentId) })
            .semantics { customActions = bookActions },
        padding = 0.dp,
    ) {
        Box {
            Box(Modifier.matchParentSize().padding(vertical = LectriceTheme.space.l)) {
                Box(Modifier.width(ACCENT_BAR).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(c.accent))
            }
            val text: @Composable () -> Unit = {
                Column {
                    Text(stringResource(if (card.progress == BookProgress.Finished) R.string.library_finished else R.string.library_continue), style = LectriceTheme.type.caption.copy(fontWeight = FontWeight.Medium), color = c.fg2)
                    Text(card.title, Modifier.padding(top = LectriceTheme.space.xs), style = LectriceTheme.type.titleM, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    card.location?.let { StatusLine(it) }
                    LinearProgress(card.progress.percent / PERCENT, Modifier.padding(top = LectriceTheme.space.m))
                    Text(listOfNotNull(Progress.percentText(card.progress.percent), card.timeLeft).joinToString(" · "), Modifier.padding(top = LectriceTheme.space.xs), style = LectriceTheme.type.caption, color = c.fg2)
                }
            }
            val playLabel = when (val label = card.playLabel) {
                is CardPlayLabel.Book -> stringResource(R.string.library_card_play, label.title)
                is CardPlayLabel.FromPage -> stringResource(R.string.library_card_play_from_page, label.title, label.page)
                is CardPlayLabel.Again -> stringResource(R.string.library_card_play_again, label.title)
            }
            val play: @Composable () -> Unit = { PlayButton(playing = false, { actions.listenTo(card.documentId) }, playLabel) }
            if (stacked) {
                Column(Modifier.padding(LectriceTheme.space.l), horizontalAlignment = Alignment.End) {
                    text()
                    Spacer(Modifier.height(LectriceTheme.space.s))
                    play()
                }
            } else {
                Row(Modifier.padding(LectriceTheme.space.l), horizontalArrangement = Arrangement.spacedBy(LectriceTheme.space.l), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { text() }
                    play()
                }
            }
        }
    }
}

/** At [stacked] font sizes "34 %" moves under the title, start-aligned, so the text keeps the full width. */
@Composable
private fun RecentRowView(row: RecentRow, canExport: Boolean, actions: LibraryActions, stacked: Boolean) {
    val c = LectriceTheme.colors
    val action: @Composable (Modifier, Alignment.Horizontal) -> Unit = { modifier, align ->
        Column(modifier, horizontalAlignment = align, verticalArrangement = Arrangement.spacedBy(LectriceTheme.space.xs)) {
            if (row.inPlayer == null) Text(row.progress.text(), style = LectriceTheme.type.label, color = c.accent) else Equalizer(tint = c.accent, still = row.inPlayer == InPlayer.Silent)
            ProgressBarSmall(row.progress.percent / PERCENT)
        }
    }
    BoxWithConstraints {
        val trailingMax = maxWidth * TRAILING_MAX_SHARE
        ListRow(
            title = row.title,
            minHeight = 72.dp,
            titleMaxLines = 1,
            onClick = { actions.openBook(row.documentId) },
            onLongClick = { actions.openBookSheet(row.documentId) },
            contentDescription = row.spoken(),
            customActions = bookActions(row.documentId, canExport, actions),
            leading = { CoverTile(row.initials, row.hue) },
            extra = {
                FirstThatFits(factLines(row.pages, row.time?.shown, row.opened), style = LectriceTheme.type.rowMeta, color = c.fg2)
                if (stacked) action(Modifier.padding(top = LectriceTheme.space.s), Alignment.Start)
            },
            trailing = if (stacked) null else ({ action(Modifier.widthIn(max = trailingMax), Alignment.End) }),
        )
    }
}

@Composable
private fun BookProgress.text(): String = when (this) {
    BookProgress.New -> stringResource(R.string.library_row_new)
    is BookProgress.Started -> stringResource(R.string.library_row_percent, percent)
    BookProgress.Finished -> stringResource(R.string.library_row_finished)
}

/** "Harbour Notes, 34 percent read, 3 hours 55 minutes left, 589 pages, opened yesterday" */
@Composable
private fun RecentRow.spoken(): String {
    val stands = when (val progress = progress) {
        BookProgress.New -> stringResource(R.string.library_row_a11y_new)
        is BookProgress.Started -> stringResource(R.string.library_row_a11y_started, progress.percent)
        BookProgress.Finished -> stringResource(R.string.library_row_a11y_finished)
    }
    val player = if (inPlayer != null) stringResource(R.string.library_row_a11y_in_player) else null
    return listOfNotNull(title, player, stands, time?.spoken, pages, opened).joinToString(", ")
}

/** Where room is short the date goes first, and then the rest stands in two lines. Without a time the date stays. */
private fun factLines(pages: String, time: String?, opened: String): List<String> =
    if (time == null) listOf("$pages · $opened", "$pages\n$opened") else listOf("$pages · $time · $opened", "$pages · $time", "$pages\n$time")

/** What holding a book offers, for TalkBack. */
@Composable
private fun bookActions(documentId: String, canExport: Boolean, actions: LibraryActions): List<CustomAccessibilityAction> = listOfNotNull(
    if (canExport) CustomAccessibilityAction(stringResource(R.string.book_sheet_export)) { actions.exportBook(documentId); true } else null,
    CustomAccessibilityAction(stringResource(R.string.book_sheet_rename)) { actions.askRename(documentId); true },
    CustomAccessibilityAction(stringResource(R.string.book_sheet_remove)) { actions.askRemove(documentId); true },
)

@Composable
private fun ImportRowView(row: ImportRow, stacked: Boolean, onCancel: () -> Unit) {
    val c = LectriceTheme.colors
    val cancelLabel = stringResource(R.string.library_import_cancel_a11y, row.displayName)
    val cancel: @Composable () -> Unit = {
        LectriceTextButton(stringResource(R.string.library_import_cancel), onCancel, Modifier.semantics { contentDescription = cancelLabel })
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(horizontal = LectriceTheme.space.l, vertical = LectriceTheme.space.s),
        horizontalArrangement = Arrangement.spacedBy(LectriceTheme.space.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp, 56.dp).clip(RoundedCornerShape(8.dp)).background(c.line))
        Column(Modifier.weight(1f)) {
            Text(row.displayName, style = LectriceTheme.type.rowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Column(Modifier.padding(top = LectriceTheme.space.xs), verticalArrangement = Arrangement.spacedBy(LectriceTheme.space.xs)) {
                if (row.running) LinearProgress(null, Modifier.width(IMPORT_BAR_WIDTH))
                Text(stringResource(if (row.running) R.string.library_import_reading else R.string.library_import_waiting), style = LectriceTheme.type.rowMeta, color = c.fg2)
            }
            if (stacked) cancel()
        }
        if (!stacked) cancel()
    }
}

@Composable
private fun PlaceholderRow() {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(horizontal = LectriceTheme.space.l, vertical = LectriceTheme.space.s),
        horizontalArrangement = Arrangement.spacedBy(LectriceTheme.space.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlaceholderBlock(Modifier.size(40.dp, 56.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(LectriceTheme.space.s)) {
            PlaceholderBlock(Modifier.fillMaxWidth(PLACEHOLDER_TITLE_SHARE).height(16.dp))
            PlaceholderBlock(Modifier.fillMaxWidth(PLACEHOLDER_META_SHARE).height(12.dp))
        }
    }
}

/** One quiet line for all the books whose saved data is damaged. */
@Composable
private fun DamagedText(damaged: DamagedLine, modifier: Modifier, textAlign: TextAlign = TextAlign.Start) {
    val files = damaged.fileNames
    val named = files.map { stringResource(R.string.library_damaged_file, it) }.joinToString(", ")
    val text = when {
        damaged.count > 1 && files.isEmpty() -> stringResource(R.string.library_damaged_many)
        damaged.count > files.size && files.isNotEmpty() -> stringResource(R.string.library_damaged_many_more, named)
        damaged.count > 1 -> stringResource(R.string.library_damaged_many_files, named)
        damaged.title != null && files.isNotEmpty() -> stringResource(R.string.library_damaged, damaged.title, files.single())
        damaged.title != null -> stringResource(R.string.library_damaged_no_file, damaged.title)
        files.isNotEmpty() -> stringResource(R.string.library_damaged_no_title, files.single())
        else -> stringResource(R.string.library_damaged_nameless)
    }
    Text(text, modifier, style = LectriceTheme.type.bodyS, color = LectriceTheme.colors.fg2, textAlign = textAlign)
}

@Composable
private fun EmptyLibrary(damaged: DamagedLine?, waitingBooks: Int, onSettings: () -> Unit) {
    val c = LectriceTheme.colors
    Column(Modifier.fillMaxSize()) {
        LibraryHeader(onSettings)
        val bars = WindowInsets.navigationBars.asPaddingValues()
        val besideFab = bars.calculateEndPadding(LocalLayoutDirection.current) + ABOVE_FAB
        val aboveFab = bars.calculateBottomPadding() + maxOf(ABOVE_FAB, LocalBottomRoom.current)
        val atBottom = bars.calculateBottomPadding() + LectriceTheme.space.l
        BoxWithConstraints(Modifier.weight(1f)) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).heightIn(min = maxHeight).fillMaxWidth().inTheMiddle(besideFab, aboveFab, atBottom).padding(horizontal = LectriceTheme.space.l),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(R.string.library_empty_title), style = LectriceTheme.type.titleL, textAlign = TextAlign.Center)
                Text(stringResource(R.string.library_empty_body), Modifier.padding(top = LectriceTheme.space.s).width(EMPTY_TEXT_WIDTH), style = LectriceTheme.type.body, color = c.fg2, textAlign = TextAlign.Center)
                Text(stringResource(R.string.library_empty_limits), Modifier.padding(top = LectriceTheme.space.m), style = LectriceTheme.type.caption, color = c.fg2, textAlign = TextAlign.Center)
                damaged?.let { DamagedText(it, Modifier.padding(top = LectriceTheme.space.xl), TextAlign.Center) }
                if (waitingBooks > 0) {
                    val waiting = pluralStringResource(R.plurals.library_waiting_books, waitingBooks, waitingBooks)
                    Text(waiting, Modifier.padding(top = LectriceTheme.space.xl), style = LectriceTheme.type.bodyS, color = c.fg2, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

/**
 * In the middle of the least height, or higher where it would reach under the round button: [besideFab] and [aboveFab] is the room that this one
 * takes. Where all that doesn't fit it is higher than the screen, and scrolls; [atBottom] is left under it at least.
 */
private fun Modifier.inTheMiddle(besideFab: Dp, aboveFab: Dp, atBottom: Dp): Modifier = layout { measurable, constraints ->
    val content = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
    val width = constraints.maxWidth
    val below = (if ((width + content.width) / 2 > width - besideFab.roundToPx()) aboveFab else atBottom).roundToPx()
    val height = maxOf(constraints.minHeight, content.height + below)
    layout(width, height) { content.place((width - content.width) / 2, minOf((height - content.height) / 2, height - content.height - below)) }
}

@Composable
private fun OpenPdfButton(onClick: () -> Unit, modifier: Modifier) {
    val c = LectriceTheme.colors
    val label = stringResource(R.string.library_open_pdf)
    Box(
        modifier
            .navigationBarsPadding()
            .padding(end = LectriceTheme.space.l, bottom = LectriceTheme.space.l)
            .size(56.dp)
            .border(1.dp, c.bg, CircleShape)
            .clip(CircleShape)
            .background(c.accent)
            .clickable(interactionSource = null, indication = ripple(color = c.onAccent), role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        LectriceIcon(LectriceIcons.NoteAdd, null, tint = c.onAccent)
    }
}

/** S2 (file 23): the two import choices, right-aligned just above the round button. The app's messages stand above them. */
@Composable
private fun ImportMenu(onPdf: () -> Unit, onAudiobook: () -> Unit, modifier: Modifier) {
    Column(
        modifier
            .navigationBarsPadding()
            .padding(start = LectriceTheme.space.l, end = LectriceTheme.space.l, bottom = maxOf(ABOVE_FAB, LocalBottomRoom.current))
            .fillMaxWidth(),
        horizontalAlignment = Alignment.End,
    ) {
        MessagesStandHere(Modifier.padding(bottom = LectriceTheme.space.m))
        LectriceCard(Modifier.widthIn(max = MENU_MAX_WIDTH), radius = 12.dp, padding = 0.dp) {
            Column(Modifier.padding(vertical = LectriceTheme.space.s)) {
                ListRow(stringResource(R.string.library_import_pdf), leadingIcon = LectriceIcons.PictureAsPdf, onClick = onPdf)
                ListRow(stringResource(R.string.library_import_audiobook), leadingIcon = LectriceIcons.Headphones, onClick = onAudiobook)
            }
        }
    }
}

@Composable
private fun LibrarySnackbarHost(snackbar: LibrarySnackbar, actions: LibraryActions, modifier: Modifier) {
    SaysOwnMessage()
    LaunchedEffect(snackbar) {
        delay(if (snackbar is LibrarySnackbar.Removed) UNDO_MS else SNACK_MS)
        actions.snackbarDismissed()
    }
    val text = when (snackbar) {
        is LibrarySnackbar.Removed -> removedText(snackbar.titles)
        is LibrarySnackbar.Renamed -> stringResource(R.string.library_snack_renamed, snackbar.title)
        is LibrarySnackbar.Error -> stringResource(snackbarText(snackbar.name))
        is LibrarySnackbar.AudiobookLinked -> stringResource(R.string.library_snack_audiobook_linked, snackbar.title)
        LibrarySnackbar.AudiobookForeign -> stringResource(R.string.library_snack_audiobook_foreign)
        LibrarySnackbar.ImportsFull -> stringResource(R.string.library_snack_imports_full)
        LibrarySnackbar.BookGone -> stringResource(R.string.library_snack_book_gone)
        LibrarySnackbar.BookDamaged -> stringResource(R.string.library_snack_book_damaged)
        LibrarySnackbar.NoteNotSaved -> stringResource(R.string.library_snack_note_not_saved)
    }
    val action: Pair<String, () -> Unit>? = when (snackbar) {
        is LibrarySnackbar.Removed -> stringResource(if (snackbar.titles.size == 1) R.string.library_snack_undo else R.string.library_snack_undo_all) to actions::undoRemove
        is LibrarySnackbar.AudiobookLinked -> stringResource(R.string.library_snack_listen) to { actions.listenToLinked(snackbar.documentId) }
        else -> null
    }
    LectriceSnackbar(
        text,
        modifier.navigationBarsPadding().padding(start = LectriceTheme.space.l, end = LectriceTheme.space.l, bottom = maxOf(ABOVE_FAB, LocalBottomRoom.current)),
        actionLabel = action?.first,
        onAction = action?.second,
    )
}

@Composable
private fun removedText(titles: List<String>): String =
    titles.singleOrNull()?.let { stringResource(R.string.library_snack_removed, it) } ?: pluralStringResource(R.plurals.library_snack_removed_many, titles.size, titles.size)

@StringRes
internal fun snackbarText(name: ErrorName): Int = when (name) {
    ErrorName.StorageFull -> R.string.library_snack_storage_full
    ErrorName.DocumentDamaged -> R.string.library_snack_book_damaged
    ErrorName.AudiobookUnreadable -> R.string.library_snack_audiobook_unreadable
    ErrorName.AudiobookOtherBook -> R.string.library_snack_audiobook_other_book
    // Only a file that was picked or sent can be unreadable or too large here: an audiobook.
    ErrorName.FileUnreadable -> R.string.library_snack_file_unreadable
    ErrorName.UploadTooLarge -> R.string.library_snack_file_too_large
    else -> R.string.library_error_other
}

/** S4 (file 23): the audiobook's map names a book that isn't in the library. */
@Composable
private fun AudiobookBookMissingSheet(onOpenPdf: () -> Unit, onNotNow: () -> Unit) {
    val title = stringResource(R.string.audiobook_missing_title)
    BottomSheet(onNotNow, contentDescription = title) {
        Column(Modifier.padding(horizontal = LectriceTheme.space.l)) {
            Text(title, Modifier.semantics { heading() }, style = LectriceTheme.type.titleM)
            Text(stringResource(R.string.audiobook_missing_body), Modifier.padding(top = LectriceTheme.space.m), style = LectriceTheme.type.body)
            PrimaryButton(stringResource(R.string.audiobook_missing_open), onOpenPdf, Modifier.padding(top = LectriceTheme.space.xl))
            Box(Modifier.fillMaxWidth().padding(top = LectriceTheme.space.xs), contentAlignment = Alignment.Center) {
                LectriceTextButton(stringResource(R.string.audiobook_missing_not_now), onNotNow)
            }
            SheetBottomSpacer()
        }
    }
}

@Composable
private fun ImportErrorSheet(errors: List<ImportError>, onDismiss: () -> Unit) {
    val c = LectriceTheme.colors
    val title = stringResource(if (errors.size == 1) R.string.library_error_title else R.string.library_error_title_several)
    BottomSheet(onDismiss, contentDescription = title) {
        Column(Modifier.padding(horizontal = LectriceTheme.space.l)) {
            Row(horizontalArrangement = Arrangement.spacedBy(LectriceTheme.space.m), verticalAlignment = Alignment.CenterVertically) {
                LectriceIcon(LectriceIcons.Error, null, tint = c.errFg)
                Text(title, style = LectriceTheme.type.titleM)
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                errors.forEach { Text(importErrorText(it), Modifier.padding(top = LectriceTheme.space.m), style = LectriceTheme.type.body) }
            }
            PrimaryButton(stringResource(R.string.library_error_ok), onDismiss, Modifier.padding(top = LectriceTheme.space.xl))
            SheetBottomSpacer()
        }
    }
}

@Composable
private fun importErrorText(error: ImportError): String = when (error.name) {
    ErrorName.PdfNoText -> stringResource(R.string.library_error_no_text, error.displayName)
    ErrorName.PdfEncrypted -> stringResource(R.string.library_error_encrypted, error.displayName)
    ErrorName.UploadTooLarge -> error.bytes?.let { stringResource(R.string.library_error_too_large, error.displayName, Sizes.format(it)) }
        ?: stringResource(R.string.library_error_too_large_unknown, error.displayName)
    ErrorName.PdfInvalid -> stringResource(R.string.library_error_invalid, error.displayName)
    ErrorName.UploadMissingFile -> stringResource(R.string.library_error_empty, error.displayName)
    ErrorName.PdfTooComplex -> stringResource(R.string.library_error_too_complex, error.displayName)
    ErrorName.PdfReadFailed -> stringResource(R.string.library_error_read_failed, error.displayName)
    ErrorName.PdfReaderMissing -> stringResource(R.string.library_error_reader_missing)
    ErrorName.NotEnoughMemory -> stringResource(R.string.library_error_memory, error.displayName)
    ErrorName.StorageFull -> error.bytes?.let { stringResource(R.string.library_error_storage_full, Sizes.format(it)) }
        ?: stringResource(R.string.library_error_storage_full_unknown)
    ErrorName.FileUnreadable -> stringResource(R.string.library_error_unreadable, error.displayName)
    else -> stringResource(R.string.library_error_other)
}

/** L7: the long-press sheet (file 21 §2). Also drawn by the Storage screen with its own actions. */
@Composable
private fun BookSheet(sheet: BookSheet, canExport: Boolean, actions: LibraryActions) {
    val c = LectriceTheme.colors
    val meta = when {
        sheet.libraryBytes == null -> stringResource(R.string.book_sheet_meta_loading)
        sheet.audioBytes != null && sheet.audioBytes > 0 -> stringResource(R.string.book_sheet_meta, Sizes.format(sheet.libraryBytes), Sizes.format(sheet.audioBytes))
        else -> stringResource(R.string.book_sheet_meta_no_audio, Sizes.format(sheet.libraryBytes))
    }
    BottomSheet(actions::closeBookSheet, contentDescription = stringResource(R.string.book_sheet_a11y)) {
        Row(Modifier.padding(start = LectriceTheme.space.l, end = LectriceTheme.space.l, bottom = LectriceTheme.space.m), horizontalArrangement = Arrangement.spacedBy(LectriceTheme.space.l), verticalAlignment = Alignment.CenterVertically) {
            CoverTile(sheet.initials, sheet.hue)
            Column(Modifier.weight(1f)) {
                Text(sheet.title, style = LectriceTheme.type.titleM, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(meta, Modifier.padding(top = LectriceTheme.space.xs), style = LectriceTheme.type.bodyS, color = c.fg2)
            }
        }
        Divider(inset = 0.dp)
        // The same line as in the player's sheet of the reader.
        ListRow(
            stringResource(R.string.book_sheet_export),
            subtitle = stringResource(if (canExport) R.string.book_sheet_export_sub else R.string.book_sheet_export_needs_voice),
            leadingIcon = LectriceIcons.Download,
            titleColor = if (canExport) c.fg else c.fg2,
            minHeight = 56.dp,
            onClick = if (canExport) ({ actions.exportBook(sheet.documentId) }) else null,
        )
        ListRow(stringResource(R.string.book_sheet_rename), leadingIcon = LectriceIcons.Edit, minHeight = 56.dp, onClick = { actions.askRename(sheet.documentId) })
        if (sheet.audioBytes == null || sheet.audioBytes > 0) {
            val clear = sheet.audioBytes?.let { stringResource(R.string.book_sheet_clear_size, Sizes.format(it)) } ?: stringResource(R.string.book_sheet_clear)
            ListRow(clear, leadingIcon = LectriceIcons.DeleteSweep, minHeight = 56.dp, onClick = { actions.clearBookAudio(sheet.documentId) })
        }
        ListRow(stringResource(R.string.book_sheet_remove), leadingIcon = LectriceIcons.Delete, titleColor = c.errFg, minHeight = 56.dp, onClick = { actions.askRemove(sheet.documentId) })
        SheetBottomSpacer()
    }
}

/** "F15 A". */
@Composable
private fun RenameDialog(book: RenameBook, actions: LibraryActions) {
    NameDialog(
        title = stringResource(R.string.rename_title),
        action = stringResource(R.string.rename_confirm),
        initialName = book.title,
        maxChars = BookNames.MAX_CHARS,
        onSave = actions::rename,
        onDismiss = actions::cancelRename,
        isSaving = book.isSaving,
        problem = book.problem?.let { stringResource(renameProblem(it)) },
        extra = book.pdfName?.let { name ->
            {
                Column(Modifier.fillMaxWidth().padding(top = LectriceTheme.space.s).clickable(enabled = !book.isSaving, role = Role.Button, onClick = actions::usePdfName).heightIn(min = LectriceTheme.size.touch).padding(vertical = LectriceTheme.space.s), verticalArrangement = Arrangement.Center) {
                    Text(stringResource(R.string.rename_use_pdf_name), style = LectriceTheme.type.label, color = LectriceTheme.colors.accent)
                    Text(name, style = LectriceTheme.type.rowMeta, color = LectriceTheme.colors.fg2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        },
    )
}

@StringRes
private fun renameProblem(name: ErrorName): Int = when (name) {
    ErrorName.RequestInvalid -> R.string.rename_error_invisible
    ErrorName.StorageFull -> R.string.rename_error_space
    ErrorName.DocumentNotFound -> R.string.library_snack_book_gone
    ErrorName.DocumentDamaged -> R.string.library_snack_book_damaged
    else -> R.string.library_error_other
}

/** L7c (file 21 §3.1). [stopsVoice]: also that of a book that waits for the end of a voice sample. */
@Composable
private fun RemoveDialog(confirm: RemoveConfirm, stopsVoice: Boolean, actions: LibraryActions) {
    val c = LectriceTheme.colors
    var deleteExports by rememberSaveable(confirm.documentId) { mutableStateOf(false) }
    val frees = confirm.freesBytes?.let(Sizes::format) ?: stringResource(R.string.book_sheet_meta_loading)
    LectriceDialog(
        title = stringResource(R.string.remove_title, confirm.title),
        body = stringResource(R.string.remove_body, frees),
        onDismiss = actions::cancelRemove,
        extra = {
            if (confirm.hasRunningExport) Text(stringResource(R.string.remove_export_cancelled), Modifier.padding(top = LectriceTheme.space.s), style = LectriceTheme.type.body)
            if (stopsVoice) Text(stringResource(R.string.remove_voice_stops), Modifier.padding(top = LectriceTheme.space.s), style = LectriceTheme.type.body)
            if (confirm.exportCount > 0) {
                val size = Sizes.format(confirm.exportBytes)
                val label = if (confirm.exportCount == 1) stringResource(R.string.remove_also_one, size) else stringResource(R.string.remove_also_many, confirm.exportCount, size)
                val note = stringResource(if (confirm.exportCount == 1) R.string.remove_exports_stay_one else R.string.remove_exports_stay_many)
                CheckboxRow(deleteExports, label, { deleteExports = it }, Modifier.padding(top = LectriceTheme.space.m), note = note)
            }
        },
    ) {
        LectriceTextButton(stringResource(R.string.remove_cancel), actions::cancelRemove)
        LectriceTextButton(stringResource(R.string.remove_confirm), { actions.confirmRemove(deleteExports) }, color = c.errFg)
    }
}

private const val PLACEHOLDER_DELAY_MS = 150L
private const val PLACEHOLDER_ROWS = 3
private const val LOAD_MORE_AHEAD = 5
private const val PERCENT = 100f
private const val STACK_FONT_SCALE = 2f
private const val TRAILING_MAX_SHARE = 0.4f
private const val UNDO_MS = 8_000L
private const val SNACK_MS = 4_000L
private const val MESSAGE_READ_MS = 1_500L
private const val PLACEHOLDER_TITLE_SHARE = 0.6f
private const val PLACEHOLDER_META_SHARE = 0.4f
private val LIST_BOTTOM_SPACE = 120.dp
private val IMPORT_BAR_WIDTH = 160.dp
private val EMPTY_TEXT_WIDTH = 320.dp
private val ACCENT_BAR = 3.dp
/** Where the menu and the messages stand: above the round button and the small player beside it. */
private val ABOVE_FAB = 80.dp
private val MENU_MAX_WIDTH = 280.dp
