package app.lectrice.feature.reader

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lectrice.core.designsystem.BookSlider
import app.lectrice.core.designsystem.BottomSheet
import app.lectrice.core.designsystem.ChoiceChip
import app.lectrice.core.designsystem.Divider
import app.lectrice.core.designsystem.Equalizer
import app.lectrice.core.designsystem.LectriceIcon
import app.lectrice.core.designsystem.LectriceIconButton
import app.lectrice.core.designsystem.LectriceIcons
import app.lectrice.core.designsystem.LectriceTextButton
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.designsystem.ListRow
import app.lectrice.core.designsystem.LocalReducedMotion
import app.lectrice.core.designsystem.PlayButton
import app.lectrice.core.designsystem.RadioMark
import app.lectrice.core.designsystem.SectionHeader
import app.lectrice.core.designsystem.SheetBottomSpacer
import app.lectrice.core.designsystem.SheetDetent
import app.lectrice.core.designsystem.SpeedControl
import app.lectrice.core.designsystem.Spinner
import app.lectrice.core.designsystem.SwitchRow
import app.lectrice.core.designsystem.Text
import app.lectrice.core.designsystem.motionSpring
import app.lectrice.core.model.BookmarkState
import app.lectrice.core.model.PlaybackSpeed
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.PrepareScope
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.SleepRules
import app.lectrice.core.model.SleepTimer
import app.lectrice.core.model.Voice
import app.lectrice.core.model.VoiceSampleState

/** Where the row under the chapter line leads, and "The page". */
internal class PlaceHandlers(val onChapters: () -> Unit, val onFind: () -> Unit, val onSeePage: () -> Unit, val onLook: () -> Unit)

/** R4 (file 05 §3.6). Opens at the half detent; the export page is pushed over it at the full detent. */
@Composable
internal fun PlayerSheet(
    state: ReaderUiState,
    actions: ReaderActions,
    scrubber: ScrubberState,
    exportOpen: Boolean,
    onOpenExport: () -> Unit,
    onCloseExport: () -> Unit,
    places: PlaceHandlers,
    onAudioSource: () -> Unit,
    onLibrary: () -> Unit,
    onDismiss: () -> Unit,
    exportPage: @Composable (onBack: () -> Unit) -> Unit,
) {
    val c = LectriceTheme.colors
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current
    val handlePx = with(density) { HANDLE_HEIGHT.roundToPx() }
    BottomSheet(
        onDismiss = onDismiss,
        contentDescription = stringResource(R.string.sheet_player_a11y),
        fullHeight = true,
        halfDetent = true,
        halfHeight = ::halfHeight,
        initialDetent = SheetDetent.Half,
        targetDetent = if (exportOpen) SheetDetent.Full else null,
    ) {
        val reveal by animateFloatAsState(if (exportOpen) 0f else 1f, motionSpring(reduced), label = "exportPage")
        Box(Modifier.weight(1f).fillMaxWidth()) {
            // Fully covered by the export page: out of the accessibility tree until the page leaves.
            val covered = exportOpen && reveal == 0f
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).then(if (covered) Modifier.clearAndSetSemantics { } else Modifier)) {
                PlayerContent(state, actions, scrubber, onOpenExport, places, onAudioSource, onLibrary)
            }
            // Slides in from the right over the sheet, covering its handle too (the mockup's `.page`).
            if (exportOpen || reveal < 1f) {
                Box(
                    Modifier
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints.copy(maxHeight = constraints.maxHeight + handlePx, minHeight = 0))
                            layout(placeable.width, constraints.maxHeight) { placeable.place(0, -handlePx) }
                        }
                        .graphicsLayer { translationX = size.width * reveal }
                        .fillMaxSize()
                        .background(c.bg2),
                ) { exportPage(onCloseExport) }
            }
        }
    }
}

/**
 * With Chapters and Find in view, also on a phone on its side, where that is as high as the sheet can be. Of the [room] there is, not
 * of Compose's window size: that can still be the one from before the phone was turned.
 */
internal fun halfHeight(room: Dp): Dp = (room * HALF_SHARE).coerceIn(HALF_MIN, HALF_MAX)

/** Design "P A": where you are, then how it sounds, then the book. */
@Composable
private fun ColumnScope.PlayerContent(state: ReaderUiState, actions: ReaderActions, scrubber: ScrubberState, onOpenExport: () -> Unit, places: PlaceHandlers, onAudioSource: () -> Unit, onLibrary: () -> Unit) {
    PlaceGroup(state, actions, scrubber, places)
    SoundGroup(state, actions, onAudioSource)
    BookGroup(state, actions, places.onLook, onOpenExport, onLibrary)
    SheetBottomSpacer()
}

@Composable
private fun PlaceGroup(state: ReaderUiState, actions: ReaderActions, scrubber: ScrubberState, places: PlaceHandlers) {
    val c = LectriceTheme.colors
    val player = state.player
    val enabled = player != null && player.status != PlaybackStatus.VoiceMissing && player.status != PlaybackStatus.VoiceFailed && !state.voiceMissing
    val playing = player?.isPlaying == true
    val preparing = player?.status == PlaybackStatus.Preparing || player?.status == PlaybackStatus.CatchingUp

    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
        LectriceIconButton(LectriceIcons.KeyboardDoubleArrowLeft, stringResource(R.string.sheet_previous_section), actions::previousSection, enabled = enabled && player.canPreviousSection)
        LectriceIconButton(LectriceIcons.SkipPrevious, stringResource(R.string.pill_previous), actions::previous, enabled = enabled)
        PlayButton(
            playing = playing,
            onClick = actions::playPause,
            contentDescription = stringResource(if (playing) R.string.pill_pause else R.string.pill_play),
            modifier = Modifier.longPressScrubber(scrubber, player?.speed ?: PlaybackSpeed.X1, actions::setSpeed),
            size = 64.dp,
            discSize = 56.dp,
            preparing = preparing,
        )
        LectriceIconButton(LectriceIcons.SkipNext, stringResource(R.string.pill_next), actions::next, enabled = enabled)
        LectriceIconButton(LectriceIcons.KeyboardDoubleArrowRight, stringResource(R.string.sheet_next_section), actions::nextSection, enabled = enabled && player.canNextSection)
    }

    if (player == null) return
    BookSlider(
        fraction = player.bookFraction,
        bufferedFraction = player.bufferedFraction,
        ticks = player.chapterTicks,
        label = actions::seekLabel,
        onSeek = actions::seekTo,
        contentDescription = stringResource(R.string.sheet_slider_a11y),
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp),
    )
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(player.sliderCaption, style = LectriceTheme.type.caption, color = c.fg2, maxLines = 1)
        Text(player.bookTimeLeft, style = LectriceTheme.type.caption, color = c.fg2, maxLines = 1)
    }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp).semantics(mergeDescendants = true) { }) {
        Text(player.chapterLineTitle, style = LectriceTheme.type.labelL, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(player.chapterLineDetail, style = LectriceTheme.type.bodyS, color = c.fg2, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    PlaceTools(state, actions, places)
}

@Composable
private fun PlaceTools(state: ReaderUiState, actions: ReaderActions, places: PlaceHandlers) {
    val c = LectriceTheme.colors
    val chapters = stringResource(R.string.sheet_chapters)
    val find = stringResource(R.string.sheet_find)
    val bookmark = stringResource(R.string.bookmark)
    val seePage = stringResource(R.string.see_page)
    val tools = listOf(
        Tool(chapters, chapters, places.onChapters) { LectriceIcon(LectriceIcons.Toc, null) },
        Tool(find, stringResource(R.string.sheet_find_a11y), places.onFind) { LectriceIcon(LectriceIcons.Search, null) },
        Tool(bookmark, state.bookmark.buttonLabel(), { actions.pressBookmark() }, isOn = state.bookmark != BookmarkState.Empty) {
            LectriceIcon(state.bookmark.icon(), null, tint = if (state.bookmark == BookmarkState.Empty) c.fg else c.accent)
        },
        Tool(seePage, stringResource(R.string.see_page_current_a11y), places.onSeePage) { LectriceIcon(LectriceIcons.Description, null) },
    )
    ToolRow(tools, Modifier.padding(horizontal = 8.dp))
}

@Composable
private fun SoundGroup(state: ReaderUiState, actions: ReaderActions, onAudioSource: () -> Unit) {
    val c = LectriceTheme.colors
    val player = state.player
    var voiceOpen by rememberSaveable { mutableStateOf(false) }
    var sleepOpen by rememberSaveable { mutableStateOf(false) }

    SpeedControl(stringResource(R.string.sheet_speed), player?.speed ?: PlaybackSpeed.X1, actions::setSpeed, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))

    val audiobook = player?.audiobook
    val fromFile = audiobook?.active == true
    val fromAudiobook = stringResource(R.string.sheet_from_audiobook)
    val voiceTitle = stringResource(R.string.sheet_voice)
    if (fromFile) {
        ListRow(voiceTitle, Modifier.alpha(DISABLED_ALPHA), subtitle = fromAudiobook, leadingIcon = LectriceIcons.RecordVoiceOver, trailing = { ExpandIcon(false) })
    } else {
        ListRow(voiceTitle, subtitle = player?.voice?.summary, leadingIcon = LectriceIcons.RecordVoiceOver, onClick = { voiceOpen = !voiceOpen }, trailing = { ExpandIcon(voiceOpen) })
    }
    if (voiceOpen && !fromFile) {
        if (state.voices.isEmpty()) {
            Text(stringResource(R.string.sheet_voice_none), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = LectriceTheme.type.bodyS, color = c.fg2)
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { LectriceTextButton(stringResource(R.string.sheet_voice_download), actions::openModelSetup) }
        } else {
            state.voiceModel?.let { Text(stringResource(R.string.sheet_voice_model, it), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = LectriceTheme.type.bodyS, color = c.fg2) }
            VoiceRows(state.voices, player?.voice?.id, state.voiceSample, onPick = { actions.setVoice(it); voiceOpen = false }, onSample = actions::playVoiceSample, onLeave = actions::stopVoiceSample)
        }
    }
    Divider(inset = 0.dp)

    if (audiobook != null) {
        ListRow(
            stringResource(R.string.sheet_audio),
            subtitle = if (audiobook.active) stringResource(R.string.sheet_audio_file, audiobook.followsText()) else stringResource(R.string.audio_source_generated),
            leadingIcon = LectriceIcons.Headphones,
            onClick = onAudioSource,
            trailing = { LectriceIcon(LectriceIcons.ChevronRight, null, tint = c.fg2) },
        )
        Divider(inset = 0.dp)
    }

    state.helper?.let { helper ->
        ListRow(
            stringResource(R.string.sheet_helper),
            subtitle = helper.text,
            leadingIcon = LectriceIcons.Computer,
            subtitleColor = if (helper.needsAttention) c.warnFg else c.fg2,
            onClick = if (helper.needsAttention) null else actions::openComputerHelper,
            trailing = {
                if (helper.needsAttention) {
                    LectriceTextButton(stringResource(R.string.sheet_helper_fix), actions::openComputerHelper, style = LectriceTheme.type.label)
                } else {
                    LectriceIcon(LectriceIcons.ChevronRight, null, tint = c.fg2)
                }
            },
        )
        Divider(inset = 0.dp)
    }

    ListRow(stringResource(R.string.sheet_sleep), subtitle = player?.sleepSummary, leadingIcon = LectriceIcons.Bedtime, onClick = { sleepOpen = !sleepOpen }, trailing = { ExpandIcon(sleepOpen) })
    if (sleepOpen && player != null) SleepChips(player.sleep, player.hasToc, actions::setSleep, Modifier.padding(horizontal = 16.dp))
    Divider(inset = 0.dp)
}

@Composable
private fun BookGroup(state: ReaderUiState, actions: ReaderActions, onLook: () -> Unit, onOpenExport: () -> Unit, onLibrary: () -> Unit) {
    val c = LectriceTheme.colors
    var prepareOpen by rememberSaveable { mutableStateOf(false) }

    ListRow(stringResource(R.string.sheet_page_look), subtitle = stringResource(R.string.sheet_page_look_sub), leadingIcon = LectriceIcons.TextFields, onClick = onLook, trailing = { LectriceIcon(LectriceIcons.ChevronRight, null, tint = c.fg2) })
    Divider(inset = 0.dp)

    ReadAloudRows(state.player, actions)
    Divider(inset = 0.dp)

    state.prepare?.let { prepare ->
        ListRow(
            prepare.onComputer?.let { stringResource(R.string.sheet_prepare_on, it) } ?: stringResource(R.string.sheet_prepare),
            subtitle = prepare.summary.text(),
            leadingIcon = if (prepare.onComputer != null) LectriceIcons.Bolt else LectriceIcons.BatteryFull,
            onClick = { prepareOpen = !prepareOpen },
            trailing = { ExpandIcon(prepareOpen) },
        )
        if (prepareOpen) {
            FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (prepare.active) {
                    LectriceTextButton(stringResource(R.string.sheet_prepare_cancel), { actions.cancelPrepare(); prepareOpen = false })
                } else {
                    ChoiceChip(stringResource(R.string.sheet_prepare_this_chapter), false, { actions.prepare(PrepareScope.ThisChapter); prepareOpen = false })
                    ChoiceChip(stringResource(R.string.sheet_prepare_next_three), false, { actions.prepare(PrepareScope.NextThreeChapters); prepareOpen = false })
                    ChoiceChip(stringResource(R.string.sheet_prepare_as_much), false, { actions.prepare(PrepareScope.AsMuchAsFits); prepareOpen = false })
                }
            }
        }
        Divider(inset = 0.dp)
    }

    val exportEnabled = !state.voiceMissing
    ListRow(
        stringResource(R.string.sheet_export),
        subtitle = stringResource(if (exportEnabled) R.string.sheet_export_sub else R.string.sheet_export_needs_voice),
        leadingIcon = LectriceIcons.Download,
        titleColor = if (exportEnabled) c.fg else c.fg2,
        onClick = if (exportEnabled) onOpenExport else null,
        trailing = { LectriceIcon(LectriceIcons.ChevronRight, null, tint = c.fg2) },
    )
    Divider(inset = 0.dp)
    ListRow(stringResource(R.string.sheet_library), leadingIcon = LectriceIcons.MenuBook, onClick = onLibrary, trailing = { LectriceIcon(LectriceIcons.ChevronRight, null, tint = c.fg2) })
}

/** The two switches share one line, which opens them. The audiobook file says itself what it reads. */
@Composable
private fun ReadAloudRows(player: PlayerInfo?, actions: ReaderActions) {
    var open by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(R.string.sheet_read_aloud)
    if (player?.audiobook?.active == true) {
        ListRow(title, Modifier.alpha(DISABLED_ALPHA), subtitle = stringResource(R.string.sheet_from_audiobook), leadingIcon = LectriceIcons.VolumeUp, trailing = { ExpandIcon(false) })
        return
    }
    val readAloud = player?.readAloud ?: ReadAloud()
    ListRow(title, subtitle = readAloud.summary(), leadingIcon = LectriceIcons.VolumeUp, onClick = { open = !open }, trailing = { ExpandIcon(open) })
    if (!open) return
    SwitchRow(stringResource(R.string.sheet_read_footnotes), readAloud.footnotes, actions::setReadFootnotes, Modifier.padding(start = SUB_ROW_INDENT))
    SwitchRow(stringResource(R.string.sheet_read_code), readAloud.skippedBlocks, actions::setReadSkipped, Modifier.padding(start = SUB_ROW_INDENT))
}

@Composable
internal fun ExpandIcon(open: Boolean) {
    LectriceIcon(if (open) LectriceIcons.ExpandLess else LectriceIcons.ExpandMore, null, tint = LectriceTheme.colors.fg2)
}

/**
 * File 16 §2: the current voice first, then the rest of its group, then "All N voices" expands to every voice grouped
 * by language and gender. Each row has a 48 dp sample button. [onLeave]: the list is closed, or the screen with it.
 */
@Composable
internal fun VoiceRows(voices: List<Voice>, selectedId: String?, sample: VoiceSampleState, onPick: (String) -> Unit, onSample: (String) -> Unit, onLeave: () -> Unit) {
    DisposableEffect(Unit) { onDispose(onLeave) }
    var all by rememberSaveable { mutableStateOf(false) }
    val current = voices.firstOrNull { it.id == selectedId } ?: voices.first()
    if (all) {
        voices.groupBy { it.longSummary }.forEach { (group, members) ->
            SectionHeader(group)
            members.forEach { VoiceRow(it, it.id == current.id, sample.phaseOf(it.id), onPick, onSample) }
        }
    } else {
        val shown = listOf(current) + voices.filter { it.longSummary == current.longSummary && it.id != current.id }.take(GROUP_PREVIEW - 1)
        shown.forEach { VoiceRow(it, it.id == current.id, sample.phaseOf(it.id), onPick, onSample) }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            LectriceTextButton(stringResource(R.string.sheet_voice_all, voices.size), { all = true })
        }
    }
}

@Composable
private fun VoiceRow(voice: Voice, selected: Boolean, samplePhase: VoiceSampleState.Phase, onPick: (String) -> Unit, onSample: (String) -> Unit) {
    val c = LectriceTheme.colors
    val color = if (selected) c.onAccentContainer else c.fg
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (selected) Modifier.background(c.accentContainer) else Modifier)
            .heightIn(min = 48.dp)
            .padding(start = 16.dp, end = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clickable(role = Role.RadioButton) { onPick(voice.id) }
                .semantics { contentDescription = voice.longSummary.let { "${voice.name}, $it" } },
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioMark(selected, selectedColor = if (selected) c.onAccentContainer else c.accent)
            Text(voice.name, style = LectriceTheme.type.body, color = color, maxLines = 1)
            Text(voice.longSummary, Modifier.weight(1f, fill = false), style = LectriceTheme.type.rowMeta, color = if (selected) c.onAccentContainer else c.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        SampleButton(voice, samplePhase, color) { onSample(voice.id) }
    }
}

/** The 48 dp sample button (file 16): speaker when idle, a spinner while the clip is made, the equaliser while it plays; always tappable. */
@Composable
private fun SampleButton(voice: Voice, phase: VoiceSampleState.Phase, tint: Color, onClick: () -> Unit) {
    val description = when (phase) {
        VoiceSampleState.Phase.Idle -> stringResource(R.string.sheet_voice_hear, voice.name)
        VoiceSampleState.Phase.Loading -> stringResource(R.string.sheet_voice_making, voice.name)
        VoiceSampleState.Phase.Playing -> stringResource(R.string.sheet_voice_playing, voice.name)
    }
    Box(
        Modifier
            .size(SAMPLE_BUTTON)
            .clip(CircleShape)
            .clickable(interactionSource = null, indication = ripple(bounded = false, radius = SAMPLE_RIPPLE), role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        when (phase) {
            VoiceSampleState.Phase.Idle -> LectriceIcon(LectriceIcons.VolumeUp, null, tint = tint)
            VoiceSampleState.Phase.Loading -> Spinner(color = tint)
            VoiceSampleState.Phase.Playing -> Equalizer(tint = tint)
        }
    }
}

/** File 15: Off · 15 min · 30 min · 45 min · 1 h · End of chapter (disabled without a TOC). */
@Composable
internal fun SleepChips(sleep: SleepTimer, hasToc: Boolean, onSet: (SleepTimer) -> Unit, modifier: Modifier = Modifier) {
    val selectedMinutes = (sleep as? SleepTimer.Minutes)?.totalMinutes
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ChoiceChip(stringResource(R.string.sleep_off), sleep == SleepTimer.Off, { onSet(SleepTimer.Off) })
        SleepRules.MINUTES.forEach { minutes ->
            val label = if (minutes == MINUTES_PER_HOUR) stringResource(R.string.sleep_hour) else stringResource(R.string.sleep_minutes, minutes)
            ChoiceChip(label, selectedMinutes == minutes, { onSet(SleepRules.ofMinutes(minutes)) })
        }
        ChoiceChip(stringResource(R.string.sleep_end_of_chapter), sleep == SleepTimer.EndOfChapter, { onSet(SleepTimer.EndOfChapter) }, enabled = hasToc)
    }
}

private const val MINUTES_PER_HOUR = 60
private const val GROUP_PREVIEW = 6
private const val HALF_SHARE = 0.7f
private const val DISABLED_ALPHA = 0.6f
private val HALF_MIN = 480.dp
private val HALF_MAX = 600.dp
/** A row under another one starts where that one's title does. */
private val SUB_ROW_INDENT = 40.dp
private val HANDLE_HEIGHT = 48.dp
private val SAMPLE_BUTTON = 48.dp
private val SAMPLE_RIPPLE = 20.dp
