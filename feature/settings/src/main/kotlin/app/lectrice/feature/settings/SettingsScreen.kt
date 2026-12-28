package app.lectrice.feature.settings

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lectrice.core.designsystem.BottomSheet
import app.lectrice.core.designsystem.ChevronRight
import app.lectrice.core.designsystem.Equalizer
import app.lectrice.core.designsystem.LectriceIcon
import app.lectrice.core.designsystem.LectriceIcons
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.designsystem.ListRow
import app.lectrice.core.designsystem.PageEnd
import app.lectrice.core.designsystem.PageLookControls
import app.lectrice.core.designsystem.RadioMark
import app.lectrice.core.designsystem.ReadingSample
import app.lectrice.core.designsystem.SectionHeader
import app.lectrice.core.designsystem.SheetBottomSpacer
import app.lectrice.core.designsystem.SheetHeader
import app.lectrice.core.designsystem.StatusBarScrim
import app.lectrice.core.designsystem.SpeedControl
import app.lectrice.core.designsystem.Spinner
import app.lectrice.core.designsystem.SwitchRow
import app.lectrice.core.designsystem.Text
import app.lectrice.core.designsystem.TopBar
import app.lectrice.core.designsystem.rememberReadingLetters
import app.lectrice.core.model.Lines
import app.lectrice.core.model.PageLook
import app.lectrice.core.model.PauseStyle
import app.lectrice.core.model.PlaybackSpeed
import app.lectrice.core.model.ReadAheadMinutes
import app.lectrice.core.model.TextSize
import app.lectrice.core.model.Voice
import app.lectrice.core.model.VoiceSampleState
import app.lectrice.core.model.Voices

private enum class SettingsSheet { None, Voice, Speed, Pauses, ReadAhead }

/** T1 (file 11 §3.1). Which sheet is open is screen state; every value comes from [state]. */
@Composable
fun SettingsScreen(state: SettingsUiState, actions: SettingsActions, onBack: () -> Unit, backup: BackupStep, hasOlderBackup: Boolean, waitingBooks: Int, backupActions: BackupActions, backupPickers: BackupPickers) {
    val c = LectriceTheme.colors
    var sheet by rememberSaveable { mutableStateOf(SettingsSheet.None) }
    BackHandler(enabled = sheet != SettingsSheet.None) { sheet = SettingsSheet.None }
    val settings = state.settings
    Box(Modifier.fillMaxSize().background(c.bg)) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            TopBar(stringResource(R.string.settings_title), onBack, stringResource(R.string.common_back))

            SectionHeader(stringResource(R.string.settings_listening))
            ListRow(stringResource(R.string.settings_default_voice), subtitle = state.defaultVoiceSummary, onClick = { sheet = SettingsSheet.Voice }, trailing = { ChevronRight() })
            ListRow(stringResource(R.string.settings_speed), subtitle = stringResource(R.string.settings_speed_value, settings.speed.label), onClick = { sheet = SettingsSheet.Speed }, trailing = { ChevronRight() })
            ListRow(
                stringResource(R.string.settings_pauses),
                subtitle = stringResource(R.string.settings_pauses_value, stringResource(settings.pauses.label)),
                onClick = { sheet = SettingsSheet.Pauses },
                trailing = { ChevronRight() },
            )
            SwitchRow(stringResource(R.string.settings_step_back), settings.stepBack, actions::setStepBack, subtitle = stringResource(R.string.settings_step_back_sub))
            SwitchRow(stringResource(R.string.settings_read_code), settings.readAloud.skippedBlocks, actions::setReadSkipped)
            SwitchRow(stringResource(R.string.settings_read_footnotes), settings.readAloud.footnotes, actions::setReadFootnotes)
            ListRow(stringResource(R.string.words_lectrice), subtitle = stringResource(R.string.settings_words_sub), onClick = actions::openWords, trailing = { ChevronRight() })
            ListRow(
                stringResource(R.string.settings_read_ahead),
                subtitle = stringResource(R.string.settings_read_ahead_value, settings.readAhead.minutes),
                onClick = { sheet = SettingsSheet.ReadAhead },
                trailing = { ChevronRight() },
            )
            SwitchRow(stringResource(R.string.settings_lock_sentence), settings.sentenceOnLockScreen, actions::setSentenceOnLockScreen, subtitle = stringResource(R.string.settings_lock_sentence_sub))
            SwitchRow(stringResource(R.string.settings_lock_stage), settings.listenOverLockScreen, actions::setListenOverLockScreen, subtitle = stringResource(R.string.settings_lock_stage_sub))

            SectionHeader(stringResource(R.string.settings_reading))
            PageLookControls(settings.textSize, settings.look, settings.keepScreenOn, actions)
            PagePreview(settings.textSize, settings.look)

            SectionHeader(stringResource(R.string.settings_voice_model))
            ListRow(state.modelSummary, subtitle = state.activeModel?.buildLine, onClick = actions::openModelPage, trailing = { ChevronRight() })

            SectionHeader(stringResource(R.string.settings_storage))
            ListRow(stringResource(R.string.settings_storage), subtitle = state.storageSummary ?: stringResource(R.string.common_loading), onClick = actions::openStorage, trailing = { ChevronRight() })

            BackupSection(backup, hasOlderBackup, waitingBooks, backupPickers, backupActions)

            SectionHeader(stringResource(R.string.helper_title))
            ListRow(stringResource(R.string.helper_title), subtitle = state.helperSummary, leadingIcon = LectriceIcons.Computer, onClick = actions::openComputerHelper, trailing = { ChevronRight() })

            SectionHeader(stringResource(R.string.settings_battery))
            ListRow(stringResource(R.string.settings_keep_exports), subtitle = stringResource(R.string.settings_keep_exports_sub), onClick = actions::openBatterySettings, trailing = { ChevronRight() })

            SectionHeader(stringResource(R.string.settings_about))
            val copyLabel = stringResource(R.string.settings_copy_version)
            ListRow(
                state.versionLine,
                onClick = {},
                onLongClick = actions::copyVersion,
                customActions = listOf(CustomAccessibilityAction(copyLabel) { actions.copyVersion(); true }),
            )
            ListRow(stringResource(R.string.settings_licenses), onClick = actions::openLicenses, trailing = { ChevronRight() })
            ListRow(stringResource(R.string.settings_source), onClick = actions::openSourceCode, trailing = { ChevronRight() })
            PageEnd()
        }
        StatusBarScrim(Modifier.align(Alignment.TopCenter))
        when (sheet) {
            SettingsSheet.None -> Unit
            SettingsSheet.Voice -> VoiceSheet(state.voices, state.activeModel?.title, Voices.usable(settings.voiceId, state.voices), state.voiceSample, onPick = { actions.setDefaultVoice(it); sheet = SettingsSheet.None }, onSample = actions::playVoiceSample, onLeave = actions::stopVoiceSample, onDismiss = { sheet = SettingsSheet.None })
            SettingsSheet.Speed -> SpeedSheet(settings.speed, actions::setSpeed, onDismiss = { sheet = SettingsSheet.None })
            SettingsSheet.Pauses -> PausesSheet(settings.pauses, state.voiceSample, onPick = { actions.setPauses(it); sheet = SettingsSheet.None }, onSample = actions::togglePausesSample, onLeave = actions::stopVoiceSample, onDismiss = { sheet = SettingsSheet.None })
            SettingsSheet.ReadAhead -> ReadAheadSheet(settings.readAhead, onPick = { actions.setReadAhead(it); sheet = SettingsSheet.None }, onDismiss = { sheet = SettingsSheet.None })
        }
        BackupDialogs(backup, backupActions)
    }
}

/** A line of a book in the chosen look: here no text stands behind the controls. */
@Composable
private fun PagePreview(size: TextSize, look: PageLook) {
    val sp = size.paragraphSp.sp
    ReadingSample(
        stringResource(R.string.settings_preview),
        rememberReadingLetters(look),
        LectriceTheme.type.serif(sp, sp * Lines.Usual.height),
        Modifier.padding(horizontal = look.width.marginDp.dp, vertical = 8.dp),
    )
}

@Composable
private fun VoiceSheet(voices: List<Voice>, modelTitle: String?, selectedId: String, sample: VoiceSampleState, onPick: (String) -> Unit, onSample: (String) -> Unit, onLeave: () -> Unit, onDismiss: () -> Unit) {
    val c = LectriceTheme.colors
    DisposableEffect(Unit) { onDispose(onLeave) }
    val title = stringResource(R.string.settings_default_voice)
    BottomSheet(onDismiss, contentDescription = title, fullHeight = true, halfDetent = true) {
        SheetHeader(title)
        LazyColumn(Modifier.fillMaxSize()) {
            modelTitle?.let { item("model") { Text(stringResource(R.string.settings_voice_model_in_use, it), Modifier.padding(horizontal = 16.dp), style = LectriceTheme.type.bodyS, color = c.fg2) } }
            voices.groupBy { it.longSummary }.forEach { (group, members) ->
                item(group) { SectionHeader(group) }
                items(members, key = { it.id }) { voice ->
                    SampleRow(voice.name, subtitle = null, isChosen = voice.id == selectedId, onPick = { onPick(voice.id) }) { tint ->
                        SampleButton(voice.name, sample.phaseOf(voice.id), tint) { onSample(voice.id) }
                    }
                }
            }
            item("bottom") { SheetBottomSpacer() }
        }
    }
}

@Composable
private fun PausesSheet(current: PauseStyle, sample: VoiceSampleState, onPick: (PauseStyle) -> Unit, onSample: (PauseStyle) -> Unit, onLeave: () -> Unit, onDismiss: () -> Unit) {
    DisposableEffect(Unit) { onDispose(onLeave) }
    val title = stringResource(R.string.settings_pauses)
    BottomSheet(onDismiss, contentDescription = title) {
        SheetHeader(title)
        // With large letters on a phone on its side there is no room for all of it.
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.settings_pauses_explain), Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp), style = LectriceTheme.type.bodyS, color = LectriceTheme.colors.fg2)
            PauseStyle.entries.forEach { style ->
                val name = stringResource(style.label)
                val phase = sample.phaseOf(style)
                SampleRow(name, stringResource(style.meaning), isChosen = style == current, onPick = { onPick(style) }) { tint ->
                    SampleButton(name, phase, tint, clickLabel = if (phase == VoiceSampleState.Phase.Idle) null else stringResource(R.string.settings_sample_stop)) { onSample(style) }
                }
            }
            SheetBottomSpacer()
        }
    }
}

private val PauseStyle.label: Int
    @StringRes get() = when (this) {
        PauseStyle.Short -> R.string.settings_pauses_short
        PauseStyle.Natural -> R.string.settings_pauses_natural
        PauseStyle.Long -> R.string.settings_pauses_long
    }

private val PauseStyle.meaning: Int
    @StringRes get() = when (this) {
        PauseStyle.Short -> R.string.settings_pauses_short_sub
        PauseStyle.Natural -> R.string.settings_pauses_natural_sub
        PauseStyle.Long -> R.string.settings_pauses_long_sub
    }

/** One choice of several, which can be heard before it is chosen. */
@Composable
private fun SampleRow(name: String, subtitle: String?, isChosen: Boolean, onPick: () -> Unit, sampleButton: @Composable (tint: Color) -> Unit) {
    val c = LectriceTheme.colors
    ListRow(
        name,
        modifier = Modifier.semantics { selected = isChosen }.then(if (isChosen) Modifier.background(c.accentContainer) else Modifier),
        subtitle = subtitle,
        titleColor = if (isChosen) c.onAccentContainer else c.fg,
        subtitleColor = if (isChosen) c.onAccentContainer else c.fg2,
        onClick = onPick,
        leading = { RadioMark(isChosen, selectedColor = if (isChosen) c.onAccentContainer else c.accent) },
        trailing = { sampleButton(if (isChosen) c.onAccentContainer else c.fg) },
    )
}

/** The 48 dp sample button (file 16): speaker when idle, a spinner while the clip is made, the equaliser while it plays; always tappable. */
@Composable
private fun SampleButton(name: String, phase: VoiceSampleState.Phase, tint: Color, clickLabel: String? = null, onClick: () -> Unit) {
    val description = when (phase) {
        VoiceSampleState.Phase.Idle -> stringResource(R.string.settings_hear_voice, name)
        VoiceSampleState.Phase.Loading -> stringResource(R.string.settings_voice_making, name)
        VoiceSampleState.Phase.Playing -> stringResource(R.string.settings_voice_playing, name)
    }
    Box(
        Modifier
            .size(SAMPLE_BUTTON)
            .clip(CircleShape)
            .clickable(interactionSource = null, indication = ripple(bounded = false, radius = SAMPLE_RIPPLE), onClickLabel = clickLabel, role = Role.Button, onClick = onClick)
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

@Composable
private fun SpeedSheet(speed: PlaybackSpeed, onChange: (PlaybackSpeed) -> Unit, onDismiss: () -> Unit) {
    val title = stringResource(R.string.settings_speed)
    BottomSheet(onDismiss, contentDescription = title) {
        SpeedControl(title, speed, onChange, Modifier.padding(horizontal = 16.dp), onShortcut = { onChange(it); onDismiss() })
        SheetBottomSpacer()
    }
}

@Composable
private fun ReadAheadSheet(current: ReadAheadMinutes, onPick: (ReadAheadMinutes) -> Unit, onDismiss: () -> Unit) {
    val title = stringResource(R.string.settings_read_ahead)
    BottomSheet(onDismiss, contentDescription = title) {
        SheetHeader(title)
        ReadAheadMinutes.entries.forEach { choice ->
            ListRow(
                stringResource(R.string.settings_read_ahead_value, choice.minutes),
                modifier = Modifier.semantics { selected = choice == current },
                onClick = { onPick(choice) },
                leading = { RadioMark(choice == current) },
            )
        }
        SheetBottomSpacer()
    }
}

private val SAMPLE_BUTTON = 48.dp
private val SAMPLE_RIPPLE = 20.dp
