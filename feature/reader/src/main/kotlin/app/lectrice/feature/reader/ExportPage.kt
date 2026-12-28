package app.lectrice.feature.reader

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lectrice.core.designsystem.Banner
import app.lectrice.core.designsystem.BannerKind
import app.lectrice.core.designsystem.BottomSheet
import app.lectrice.core.designsystem.Divider
import app.lectrice.core.designsystem.LectriceDialog
import app.lectrice.core.designsystem.LectriceIcon
import app.lectrice.core.designsystem.LectriceIconButton
import app.lectrice.core.designsystem.BesideOrStacked
import app.lectrice.core.designsystem.LectriceIcons
import app.lectrice.core.designsystem.LectriceSnackbar
import app.lectrice.core.designsystem.LectriceTextButton
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.designsystem.LinearProgress
import app.lectrice.core.designsystem.LocalBottomRoom
import app.lectrice.core.designsystem.PageEnd
import app.lectrice.core.designsystem.PrimaryButton
import app.lectrice.core.designsystem.MobileDataDialog
import app.lectrice.core.designsystem.RadioMark
import app.lectrice.core.designsystem.SaysOwnMessage
import app.lectrice.core.designsystem.SecondaryButton
import app.lectrice.core.designsystem.SpeedControl
import app.lectrice.core.designsystem.SheetBottomSpacer
import app.lectrice.core.designsystem.SheetHeader
import app.lectrice.core.designsystem.Spinner
import app.lectrice.core.designsystem.SwitchMark
import app.lectrice.core.designsystem.Text
import app.lectrice.core.designsystem.UsesScreen
import app.lectrice.core.designsystem.switchable
import app.lectrice.core.model.Document
import app.lectrice.core.model.PauseStyle
import app.lectrice.core.model.PlaybackSpeed
import app.lectrice.core.model.Sizes
import kotlinx.coroutines.delay

private enum class RangeEnd { From, To }

/**
 * E1–E7 (file 10, v2 brief §5.4): a header, a scrolling body and, on E1/E7, the pinned footer. Pushed inside the player sheet, where [book] is null,
 * or in an [ExportScreen], where it is the title of its book: no reader around it shows which one it is.
 */
@Composable
fun ExportPage(state: ExportUiState, actions: ExportActions, onBack: () -> Unit, onSaveAs: () -> Unit, book: String? = null) {
    val c = LectriceTheme.colors
    var list by rememberSaveable { mutableStateOf<RangeEnd?>(null) }
    var wholeNeeded by remember { mutableStateOf<Long?>(null) }
    if (state.page is ExportPage.Choose) state.footer?.let { wholeNeeded = it.neededBytes }
    val page = state.page
    BackHandler {
        when {
            state.askMobileData != null -> actions.dismissMobileData()
            list != null -> list = null
            page is ExportPage.Part -> actions.backToChoose()
            else -> onBack()
        }
    }
    LaunchedEffect(Unit) { actions.pageOpened() }
    val message = state.message
    // The sheet covers the app's messages.
    if (message != null && book != null) SaysOwnMessage()
    LaunchedEffect(message) {
        if (message != null) {
            delay(SNACK_MS)
            actions.messageShown()
        }
    }
    val summary = remember(state.voices, state.voiceId, state.quality, state.modelId, state.speed) {
        val voice = state.voices.firstOrNull { it.id == state.voiceId }?.name ?: state.voiceId
        val model = state.quality.firstOrNull { it.modelId == state.modelId }?.name
        listOfNotNull(voice, model, state.speed.label).joinToString(SEPARATOR)
    }
    Box(Modifier.fillMaxSize().background(c.bg2)) {
        PageColumn(isOwnScreen = book != null) {
            when (page) {
                ExportPage.Loading -> {
                    PageHeader(stringResource(R.string.export_title), onBack, book)
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner() }
                }
                ExportPage.Choose -> {
                    PageHeader(stringResource(R.string.export_title), onBack, book)
                    BodyAndFooter(isOwnScreen = book != null, footer = { state.footer?.let { ChooseFooter(it, state, actions) } }) { ChooseBody(state, actions) }
                }
                ExportPage.Part -> {
                    PageHeader(stringResource(R.string.export_part), actions::backToChoose, book)
                    Text(summary, Modifier.padding(horizontal = LectriceTheme.space.l), style = LectriceTheme.type.bodyS, color = c.fg2)
                    state.footer?.let { footer ->
                        Text(
                            stringResource(R.string.export_part_free_line, Sizes.format(footer.freeBytes), Sizes.format(wholeNeeded ?: footer.neededBytes)),
                            Modifier.padding(start = LectriceTheme.space.l, top = LectriceTheme.space.xs, end = LectriceTheme.space.l),
                            style = LectriceTheme.type.bodyS,
                            color = c.fg2,
                        )
                    }
                    BodyAndFooter(isOwnScreen = book != null, footer = { state.footer?.let { PartFooter(it, actions) } }) {
                        Spacer(Modifier.height(LectriceTheme.space.l))
                        RangeRow(stringResource(R.string.export_from), state.rangeChoices.getOrNull(state.rangeFrom)?.title.orEmpty()) { list = RangeEnd.From }
                        Spacer(Modifier.height(LectriceTheme.space.s))
                        RangeRow(stringResource(R.string.export_to), state.rangeChoices.getOrNull(state.rangeTo)?.title.orEmpty()) { list = RangeEnd.To }
                    }
                }
                is ExportPage.Progress -> {
                    PageHeader(stringResource(R.string.export_title), onBack, book)
                    Text(page.summary, Modifier.padding(horizontal = LectriceTheme.space.l), style = LectriceTheme.type.bodyS, color = c.fg2)
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = LectriceTheme.space.l, top = LectriceTheme.space.s, end = LectriceTheme.space.l)) { ProgressBody(page, actions) }
                }
                is ExportPage.Done -> {
                    PageHeader(stringResource(R.string.export_title), onBack, book)
                    Text(page.made, Modifier.padding(horizontal = LectriceTheme.space.l), style = LectriceTheme.type.bodyS, color = c.fg2)
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = LectriceTheme.space.l, top = LectriceTheme.space.s, end = LectriceTheme.space.l)) {
                        if (page.isFileGone) FileGoneBody(page, state.isListeningFromFile, actions) else DoneBody(page, actions, onSaveAs)
                    }
                }
            }
        }
        message?.let { LectriceSnackbar(it.text(), Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = LectriceTheme.space.l, end = LectriceTheme.space.l, bottom = 40.dp + LocalBottomRoom.current)) }
        list?.let { end ->
            RangeListSheet(
                title = stringResource(if (end == RangeEnd.From) R.string.export_from else R.string.export_to),
                choices = state.rangeChoices,
                selected = if (end == RangeEnd.From) state.rangeFrom else state.rangeTo,
                onPick = { index ->
                    if (end == RangeEnd.From) actions.setRange(index, maxOf(index, state.rangeTo)) else actions.setRange(minOf(index, state.rangeFrom), index)
                    list = null
                },
                onDismiss = { list = null },
            )
        }
        state.askMobileData?.let { MobileDataDialog(it.modelTitle, it.bytes, onAnswer = actions::confirmMobileData, onDismiss = actions::dismissMobileData) }
        if (state.confirmCancel) {
            LectriceDialog(stringResource(R.string.export_cancel_title), stringResource(R.string.export_cancel_body), onDismiss = actions::dismissCancel) {
                LectriceTextButton(stringResource(R.string.export_cancel_keep), actions::dismissCancel)
                LectriceTextButton(stringResource(R.string.export_cancel), actions::confirmCancel, color = c.errFg)
            }
        }
    }
}

/** The export page as a screen of its own, for a book that needn't be open. Until [book] was read there is only the way back; then [page] has the rest. */
@Composable
fun ExportScreen(book: ExportBookState, onBack: () -> Unit, page: @Composable (Document) -> Unit) {
    UsesScreen()
    val document = book.document
    if (document != null) return page(document)
    Box(Modifier.fillMaxSize().background(LectriceTheme.colors.bg2)) {
        PageColumn(isOwnScreen = true) {
            PageHeader(stringResource(R.string.export_title), onBack, book.title.orEmpty())
            Column(
                Modifier.fillMaxSize().padding(LectriceTheme.space.xl),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(LectriceTheme.space.l, Alignment.CenterVertically),
            ) {
                Spinner()
                if (book.isUpdating) Text(stringResource(R.string.reader_recleaning), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = LectriceTheme.type.body, color = LectriceTheme.colors.fg2, textAlign = TextAlign.Center)
            }
        }
    }
}

/** [isOwnScreen]: it begins below the status bar, and stays free of Android's bar and of the camera at the side of a turned phone. */
@Composable
private fun PageColumn(isOwnScreen: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val sides = WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal)
    Column(if (isOwnScreen) Modifier.fillMaxSize().statusBarsPadding().windowInsetsPadding(sides) else Modifier.fillMaxSize(), content = content)
}

/**
 * The body scrolls above the pinned footer. As a screen of its own the page can have so little room, with large letters and the small player on a
 * small phone, that the footer would be cut off and hide the body: then it stands at the end of the body and scrolls along.
 */
@Composable
private fun ColumnScope.BodyAndFooter(isOwnScreen: Boolean, footer: @Composable () -> Unit, body: @Composable ColumnScope.() -> Unit) {
    var footerPx by remember { mutableIntStateOf(0) }
    val scroll = rememberScrollState()
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        val isPinned = !isOwnScreen || maxHeight - with(LocalDensity.current) { footerPx.toDp() } >= LEAST_BODY
        Column(if (isPinned) Modifier.fillMaxSize() else Modifier.fillMaxSize().verticalScroll(scroll)) {
            Column((if (isPinned) Modifier.weight(1f).verticalScroll(scroll) else Modifier).fillMaxWidth().padding(horizontal = LectriceTheme.space.l), content = body)
            Box(Modifier.onSizeChanged { footerPx = it.height }) { footer() }
        }
    }
}

/** [book]: a line with its title. */
@Composable
private fun PageHeader(title: String, onBack: () -> Unit, book: String?) {
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = LectriceTheme.space.l), horizontalArrangement = Arrangement.spacedBy(LectriceTheme.space.s), verticalAlignment = Alignment.CenterVertically) {
        LectriceIconButton(LectriceIcons.ArrowBack, stringResource(R.string.common_back), onBack)
        Text(title, Modifier.weight(1f).semantics { heading() }, style = LectriceTheme.type.titleM, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (book != null) Text(book, Modifier.padding(start = LectriceTheme.space.l, end = LectriceTheme.space.l, bottom = LectriceTheme.space.xs), style = LectriceTheme.type.labelL, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun GroupHeader(text: String) {
    Text(text, Modifier.padding(top = LectriceTheme.space.l, bottom = LectriceTheme.space.s).semantics { heading() }, style = LectriceTheme.type.sectionHeader, color = LectriceTheme.colors.fg)
}

@Composable
private fun ChooseBody(state: ExportUiState, actions: ExportActions) {
    val c = LectriceTheme.colors
    var voiceOpen by rememberSaveable { mutableStateOf(false) }
    val voice = state.voices.firstOrNull { it.id == state.voiceId }

    GroupHeader(stringResource(R.string.export_voice))
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(c.bg)
            .clickable(role = Role.Button) { voiceOpen = !voiceOpen }
            .heightIn(min = 56.dp)
            .padding(horizontal = LectriceTheme.space.m, vertical = LectriceTheme.space.s),
        horizontalArrangement = Arrangement.spacedBy(LectriceTheme.space.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LectriceIcon(LectriceIcons.RecordVoiceOver, null)
        Column(Modifier.weight(1f)) {
            Text(voice?.name ?: state.voiceId, style = LectriceTheme.type.body.copy(fontWeight = FontWeight.Medium))
            voice?.let { Text(it.longSummary, style = LectriceTheme.type.bodyS, color = c.fg2) }
        }
        ExpandIcon(voiceOpen)
    }
    if (voiceOpen && state.voices.isNotEmpty()) {
        VoiceRows(state.voices, state.voiceId, state.voiceSample, onPick = { actions.setVoice(it); voiceOpen = false }, onSample = actions::playSample, onLeave = actions::stopSample)
    }

    GroupHeader(stringResource(R.string.export_quality))
    state.quality.forEachIndexed { index, row ->
        if (index > 0) Divider(inset = 0.dp)
        QualityRowView(row, selected = row.modelId == state.modelId, onSelect = { actions.setModel(row.modelId) }, onDownload = { actions.downloadModel(row.modelId) })
    }
    state.qualityNote?.let { note ->
        Row(Modifier.padding(top = LectriceTheme.space.s), horizontalArrangement = Arrangement.spacedBy(LectriceTheme.space.s)) {
            LectriceIcon(LectriceIcons.Info, null, Modifier.padding(top = 2.dp), tint = c.fg2, size = LectriceTheme.size.icon)
            Text(note, style = LectriceTheme.type.bodyS, color = c.fg2)
        }
    }

    SpeedControl(stringResource(R.string.export_speed), state.speed, actions::setSpeed, Modifier.padding(top = LectriceTheme.space.s))
    Text(
        if (state.speed == PlaybackSpeed.X1) stringResource(R.string.export_speed_note_1x) else stringResource(R.string.export_speed_note, state.speed.label),
        Modifier.padding(top = LectriceTheme.space.s),
        style = LectriceTheme.type.bodyS,
        color = c.fg2,
    )
    if (!state.goesOnWithFile) {
        Text(stringResource(R.string.export_pauses, stringResource(state.pauses.label)), Modifier.padding(top = LectriceTheme.space.xs), style = LectriceTheme.type.bodyS, color = c.fg2)
    }

    ExportSwitchRow(LectriceIcons.MenuBook, stringResource(R.string.sheet_read_code), state.readAloud.skippedBlocks, actions::setReadSkipped)
    ExportSwitchRow(LectriceIcons.Description, stringResource(R.string.sheet_read_footnotes), state.readAloud.footnotes, actions::setReadFootnotes)

    Row(Modifier.fillMaxWidth().padding(top = LectriceTheme.space.s, bottom = LectriceTheme.space.l).clip(RoundedCornerShape(12.dp)).background(c.bg).padding(horizontal = LectriceTheme.space.l, vertical = LectriceTheme.space.m), horizontalArrangement = Arrangement.spacedBy(LectriceTheme.space.m)) {
        LectriceIcon(LectriceIcons.Info, null, Modifier.padding(top = 2.dp), size = LectriceTheme.size.icon)
        Text(stringResource(R.string.export_reassure), style = LectriceTheme.type.body)
    }
}

@Composable
private fun QualityRowView(row: QualityRow, selected: Boolean, onSelect: () -> Unit, onDownload: () -> Unit) {
    val c = LectriceTheme.colors
    val choice: @Composable () -> Unit = {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = LectriceTheme.size.touch)
                .selectable(selected = selected, enabled = row.installed, role = Role.RadioButton, onClick = onSelect),
            horizontalArrangement = Arrangement.spacedBy(LectriceTheme.space.l),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioMark(selected, enabled = row.installed)
            Column(Modifier.weight(1f)) {
                Text(row.name, style = LectriceTheme.type.rowTitle)
                Text(row.buildLine, Modifier.padding(top = 2.dp), style = LectriceTheme.type.rowMeta, color = c.fg2)
                Text(row.subtitle, Modifier.padding(top = 2.dp), style = LectriceTheme.type.rowMeta, color = c.fg2)
                row.downloadPercent?.let { LinearProgress(it / PERCENT, Modifier.padding(top = 6.dp)) }
            }
        }
    }
    BesideOrStacked(
        start = choice,
        end = { row.downloadLabel?.let { LectriceTextButton(it, onDownload) } },
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = LectriceTheme.space.s),
        gap = LectriceTheme.space.s,
        minStart = with(LocalDensity.current) { MIN_QUALITY_TEXT.toDp() },
    )
}

@Composable
private fun ChooseFooter(footer: ExportFooter, state: ExportUiState, actions: ExportActions) {
    val c = LectriceTheme.colors
    val installed = state.quality.firstOrNull { it.modelId == state.modelId }?.installed == true
    FooterFrame {
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            Text(footer.summary, style = LectriceTheme.type.labelL)
            if (footer.fits) {
                Text(footer.makeTime, style = LectriceTheme.type.bodyS, color = c.fg2)
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(top = LectriceTheme.space.s).clip(RoundedCornerShape(12.dp)).background(c.warnBg).padding(horizontal = LectriceTheme.space.l, vertical = LectriceTheme.space.m),
                    horizontalArrangement = Arrangement.spacedBy(LectriceTheme.space.m),
                ) {
                    LectriceIcon(LectriceIcons.SdCardAlert, null, Modifier.padding(top = 2.dp), tint = c.warnFg, size = LectriceTheme.size.icon)
                    Column {
                        Text(stringResource(R.string.export_space_title), style = LectriceTheme.type.labelL, color = c.warnFg)
                        Text(stringResource(R.string.export_space_needs, Sizes.format(footer.neededBytes), Sizes.format(footer.freeBytes)), Modifier.padding(top = 2.dp), style = LectriceTheme.type.bodyS, color = c.warnFg)
                        if (!footer.canExportPart) {
                            Text(stringResource(R.string.export_space_none, Sizes.format((footer.neededBytes - footer.freeBytes).coerceAtLeast(0))), Modifier.padding(top = 2.dp), style = LectriceTheme.type.bodyS, color = c.warnFg)
                        }
                    }
                }
            }
        }
        when {
            footer.fits -> PrimaryButton(footer.startLabel, actions::start, Modifier.padding(top = LectriceTheme.space.s), enabled = installed)
            footer.canExportPart -> {
                PrimaryButton(stringResource(R.string.export_part), actions::openPart, Modifier.padding(top = LectriceTheme.space.s))
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { LectriceTextButton(stringResource(R.string.export_free_up), actions::freeUpSpace) }
            }
            else -> PrimaryButton(stringResource(R.string.export_free_up), actions::freeUpSpace, Modifier.padding(top = LectriceTheme.space.s))
        }
    }
}

@Composable
private fun PartFooter(footer: ExportFooter, actions: ExportActions) {
    val c = LectriceTheme.colors
    FooterFrame {
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            Text(footer.summary, style = LectriceTheme.type.labelL)
            if (footer.fits) {
                Text(footer.makeTime, style = LectriceTheme.type.bodyS, color = c.fg2)
            } else {
                Text(stringResource(R.string.export_no_fit, Sizes.format(footer.neededBytes), Sizes.format(footer.freeBytes)), style = LectriceTheme.type.bodyS, color = c.warnFg)
            }
        }
        PrimaryButton(footer.startLabel, actions::start, Modifier.padding(top = LectriceTheme.space.s), enabled = footer.fits)
        if (!footer.fits) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { LectriceTextButton(stringResource(R.string.export_pick_fits), actions::pickWhatFits) }
    }
}

/** The pinned footer: `bg2`, 1 dp `line` on top, padding 12 16 (+ the gesture inset and the small player). */
@Composable
private fun FooterFrame(content: @Composable ColumnScope.() -> Unit) {
    val c = LectriceTheme.colors
    Column(Modifier.fillMaxWidth().background(c.bg2)) {
        Divider(inset = 0.dp)
        Column(Modifier.padding(horizontal = LectriceTheme.space.l, vertical = LectriceTheme.space.m).navigationBarsPadding().padding(bottom = LocalBottomRoom.current), content = content)
    }
}

@Composable
private fun RangeRow(caption: String, value: String, onClick: () -> Unit) {
    val c = LectriceTheme.colors
    val description = stringResource(R.string.export_range_a11y, caption, value)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(c.bg)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = LectriceTheme.space.m, vertical = LectriceTheme.space.s)
            .semantics(mergeDescendants = true) { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(LectriceTheme.space.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(caption, style = LectriceTheme.type.caption, color = c.fg2)
            Text(value, style = LectriceTheme.type.body.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        ExpandIcon(false)
    }
}

/** E7f / E7t: every chapter choice with its length and size; the picked one carries a check and is centred on open. */
@Composable
private fun RangeListSheet(title: String, choices: List<RangeChoice>, selected: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val c = LectriceTheme.colors
    val listState = rememberLazyListState()
    LaunchedEffect(Unit) {
        val viewport = listState.layoutInfo.viewportSize.height
        listState.scrollToItem(selected.coerceIn(0, choices.lastIndex.coerceAtLeast(0)), -(viewport / 2 - CENTRE_ROW_GUESS))
    }
    BottomSheet(onDismiss, contentDescription = title, fullHeight = true) {
        SheetHeader(title) { LectriceIconButton(LectriceIcons.Close, stringResource(R.string.common_close), onDismiss) }
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            itemsIndexed(choices, key = { _, choice -> choice.index }) { index, choice ->
                val on = index == selected
                Row(
                    Modifier
                        .fillMaxWidth()
                        .then(if (on) Modifier.background(c.accentContainer) else Modifier)
                        .selectable(selected = on, role = Role.RadioButton) { onPick(index) }
                        .heightIn(min = 56.dp)
                        .padding(horizontal = LectriceTheme.space.l, vertical = LectriceTheme.space.s),
                    horizontalArrangement = Arrangement.spacedBy(LectriceTheme.space.l),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(choice.title, style = LectriceTheme.type.rowTitle, color = if (on) c.onAccentContainer else c.fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(choice.meta, Modifier.padding(top = 2.dp), style = LectriceTheme.type.rowMeta, color = if (on) c.onAccentContainer else c.fg2)
                    }
                    if (on) LectriceIcon(LectriceIcons.Check, null, tint = c.onAccentContainer)
                }
            }
            item("bottom") { SheetBottomSpacer() }
        }
    }
}

@Composable
private fun ProgressBody(page: ExportPage.Progress, actions: ExportActions) {
    val c = LectriceTheme.colors
    val context = LocalContext.current
    val export = page.export
    val percent = export.percent
    val kind = page.kind
    when (kind) {
        ProgressKind.PausedTimeLimit -> StateBanner(BannerKind.Warn, LectriceIcons.Warning, stringResource(R.string.export_paused_android))
        ProgressKind.PausedHeat -> StateBanner(BannerKind.Warn, LectriceIcons.Thermostat, stringResource(R.string.export_paused_heat))
        ProgressKind.PausedBattery -> StateBanner(BannerKind.Warn, LectriceIcons.BatterySaver, stringResource(R.string.export_paused_battery))
        ProgressKind.PausedUnreadable -> StateBanner(BannerKind.Warn, LectriceIcons.Warning, stringResource(R.string.export_paused_unreadable))
        ProgressKind.PausedNoVoice -> StateBanner(BannerKind.Warn, LectriceIcons.Warning, stringResource(R.string.export_paused_no_voice))
        ProgressKind.OutOfSpaceParts -> StateBanner(BannerKind.Err, LectriceIcons.Error, stringResource(R.string.export_space_parts, export.partsDone, export.partsTotal))
        ProgressKind.OutOfSpaceAssemble -> StateBanner(BannerKind.Err, LectriceIcons.Error, stringResource(R.string.export_space_assemble, export.partsTotal, Sizes.format(((page.neededBytes ?: 0) - (page.freeBytes ?: 0)).coerceAtLeast(0))))
        ProgressKind.Failed -> StateBanner(BannerKind.Err, LectriceIcons.Error, stringResource(R.string.export_failed))
        else -> Unit
    }
    val outOfSpace = kind == ProgressKind.OutOfSpaceParts || kind == ProgressKind.OutOfSpaceAssemble
    if (outOfSpace && page.neededBytes != null && page.freeBytes != null) {
        Text(stringResource(R.string.export_space_line, Sizes.format(page.neededBytes), Sizes.format(page.freeBytes)), Modifier.padding(top = LectriceTheme.space.s), style = LectriceTheme.type.bodyS)
    }
    if (kind != ProgressKind.Failed) {
        LinearProgress(percent / PERCENT, Modifier.padding(top = LectriceTheme.space.l), big = true)
        val label = when (kind) {
            ProgressKind.WaitingOtherExport -> stringResource(R.string.export_waiting_other)
            ProgressKind.WaitingEngine -> stringResource(R.string.export_waiting_engine)
            ProgressKind.PausedNoVoice -> stringResource(R.string.export_waiting_voice, percent)
            ProgressKind.Running -> stringResource(R.string.export_exporting, percent)
            else -> stringResource(R.string.export_paused, percent)
        }
        Text(label, Modifier.padding(top = LectriceTheme.space.m), style = LectriceTheme.type.labelL)
        // The others say how far it is in the line above.
        if (kind in setOf(ProgressKind.Running, ProgressKind.WaitingOtherExport, ProgressKind.WaitingEngine)) {
            Text(page.detail, Modifier.padding(top = LectriceTheme.space.xs), style = LectriceTheme.type.bodyS, color = c.fg2)
        }
        if (kind == ProgressKind.Running || kind == ProgressKind.PausedByUser || outOfSpace) {
            Text(stringResource(R.string.export_note), Modifier.padding(top = LectriceTheme.space.l), style = LectriceTheme.type.body)
        }
    }
    Spacer(Modifier.height(LectriceTheme.space.xl))
    when (kind) {
        ProgressKind.Running, ProgressKind.WaitingOtherExport, ProgressKind.WaitingEngine -> WithCancel(actions) { SecondaryButton(stringResource(R.string.export_pause), actions::pause) }
        ProgressKind.PausedByUser, ProgressKind.PausedUnreadable -> WithCancel(actions) { PrimaryButton(stringResource(R.string.export_continue), actions::resume) }
        ProgressKind.PausedTimeLimit -> {
            WithCancel(actions) { PrimaryButton(stringResource(R.string.export_continue_now), actions::resume) }
            Box(Modifier.fillMaxWidth().padding(top = LectriceTheme.space.s), contentAlignment = Alignment.Center) {
                LectriceTextButton(stringResource(R.string.export_battery), { runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } })
            }
        }
        ProgressKind.PausedHeat, ProgressKind.PausedBattery, ProgressKind.PausedNoVoice -> WithCancel(actions) { PrimaryButton(stringResource(R.string.export_continue_now), actions::resume) }
        ProgressKind.OutOfSpaceParts, ProgressKind.OutOfSpaceAssemble -> {
            val fits = (page.neededBytes ?: 0) <= (page.freeBytes ?: 0)
            PrimaryButton(stringResource(R.string.export_continue), actions::resume, enabled = fits)
            Box(Modifier.fillMaxWidth().padding(top = LectriceTheme.space.s), contentAlignment = Alignment.Center) { LectriceTextButton(stringResource(R.string.export_free_up), actions::freeUpSpace) }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { LectriceTextButton(stringResource(R.string.export_cancel), actions::askCancel) }
        }
        ProgressKind.Failed -> PrimaryButton(stringResource(R.string.export_start_again), actions::makeAnother)
    }
    PageEnd(air = LectriceTheme.space.xl)
}

@Composable
private fun WithCancel(actions: ExportActions, button: @Composable () -> Unit) =
    BesideOrStacked(button, { LectriceTextButton(stringResource(R.string.export_cancel), actions::askCancel) }, Modifier.fillMaxWidth(), gap = LectriceTheme.space.s)

private val PauseStyle.label: Int
    @StringRes get() = when (this) {
        PauseStyle.Short -> R.string.export_pauses_short
        PauseStyle.Natural -> R.string.export_pauses_natural
        PauseStyle.Long -> R.string.export_pauses_long
    }

@Composable
private fun StateBanner(kind: BannerKind, icon: ImageVector, text: String) {
    Banner(kind, icon, text, Modifier.padding(top = LectriceTheme.space.l))
}

@Composable
private fun FileGoneBody(page: ExportPage.Done, isListeningFromFile: Boolean, actions: ExportActions) {
    StateBanner(BannerKind.Warn, LectriceIcons.Info, stringResource(if (page.saved) R.string.export_gone_saved else R.string.export_gone))
    PrimaryButton(stringResource(R.string.export_another), actions::makeAnother, Modifier.padding(top = LectriceTheme.space.xl))
    if (isListeningFromFile) SecondaryButton(stringResource(R.string.audiobook_use_phone_voice), actions::usePhoneVoice, Modifier.padding(top = LectriceTheme.space.m))
    PageEnd(air = LectriceTheme.space.xl)
}

@Composable
private fun DoneBody(page: ExportPage.Done, actions: ExportActions, onSaveAs: () -> Unit) {
    val c = LectriceTheme.colors
    Column(Modifier.fillMaxWidth().padding(top = LectriceTheme.space.xl), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(LectriceTheme.space.l)) {
        LectriceIcon(LectriceIcons.CheckCircle, null, Modifier.size(48.dp), tint = c.okFg, size = 48.dp)
        Text(stringResource(R.string.export_done_title), style = LectriceTheme.type.titleM, textAlign = TextAlign.Center)
        Text(page.summary, style = LectriceTheme.type.body, textAlign = TextAlign.Center)
        val leftOut = page.export.sentencesLeftOut
        if (leftOut > 0) Text(pluralStringResource(R.plurals.export_left_out, leftOut, leftOut), style = LectriceTheme.type.body, textAlign = TextAlign.Center)
    }
    ListenFromFileButton(actions::listenFromFile, Modifier.padding(top = LectriceTheme.space.xl))
    Text(stringResource(R.string.export_listen_caption), Modifier.fillMaxWidth().padding(top = LectriceTheme.space.xs), style = LectriceTheme.type.caption, color = c.fg2, textAlign = TextAlign.Center)
    if (page.saved) {
        PrimaryButton(stringResource(R.string.export_saved), {}, Modifier.padding(top = LectriceTheme.space.m), enabled = false, icon = LectriceIcons.Check)
    } else {
        PrimaryButton(stringResource(R.string.export_save), actions::saveToAudiobooks, Modifier.padding(top = LectriceTheme.space.m))
    }
    Text(stringResource(R.string.export_save_caption), Modifier.fillMaxWidth().padding(top = LectriceTheme.space.xs), style = LectriceTheme.type.caption, color = c.fg2, textAlign = TextAlign.Center)
    SecondaryButton(stringResource(R.string.export_save_as), onSaveAs, Modifier.padding(top = LectriceTheme.space.m))
    Box(Modifier.fillMaxWidth().padding(top = LectriceTheme.space.s), contentAlignment = Alignment.Center) {
        LectriceTextButton(stringResource(R.string.export_share), actions::share, leading = { LectriceIcon(LectriceIcons.IosShare, null, tint = c.accent) })
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { LectriceTextButton(stringResource(R.string.export_another), actions::makeAnother) }
    Text(stringResource(R.string.export_keeps_pauses), Modifier.fillMaxWidth().padding(top = LectriceTheme.space.s), style = LectriceTheme.type.caption, color = c.fg2, textAlign = TextAlign.Center)
    PageEnd(air = LectriceTheme.space.xl)
}

/** This page's rows bring no margin of their own, so it isn't a `SwitchRow`. */
@Composable
private fun ExportSwitchRow(icon: ImageVector, title: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = LectriceTheme.space.s).switchable(checked, onCheckedChange).heightIn(min = LectriceTheme.size.touch),
        horizontalArrangement = Arrangement.spacedBy(LectriceTheme.space.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LectriceIcon(icon, null)
        Text(title, Modifier.weight(1f), style = LectriceTheme.type.rowTitle)
        SwitchMark(checked)
    }
}

/** S1 (file 23): the tonal button on E4, `accentContainer` with the headphones mark. */
@Composable
private fun ListenFromFileButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = LectriceTheme.colors
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(CircleShape)
            .background(c.accentContainer)
            .clickable(interactionSource = null, indication = ripple(color = c.onAccentContainer), role = Role.Button, onClick = onClick)
            .padding(horizontal = LectriceTheme.space.xl, vertical = LectriceTheme.space.s),
        horizontalArrangement = Arrangement.spacedBy(LectriceTheme.space.s, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LectriceIcon(LectriceIcons.Headphones, null, tint = c.onAccentContainer)
        Text(stringResource(R.string.export_listen_from_file), Modifier.weight(1f, fill = false), style = LectriceTheme.type.labelL, color = c.onAccentContainer)
    }
}

private const val SNACK_MS = 4_000L
private const val PERCENT = 100f
private const val CENTRE_ROW_GUESS = 28
/** What is seen of the body at least, else its footer isn't pinned. */
private val LEAST_BODY = 96.dp
/** The radio mark and about ten letters: with less room than this, the download button goes under the text. */
private val MIN_QUALITY_TEXT = 140.sp
private const val SEPARATOR = " · "
