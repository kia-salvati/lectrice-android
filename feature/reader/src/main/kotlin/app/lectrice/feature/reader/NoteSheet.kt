package app.lectrice.feature.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lectrice.core.designsystem.BesideOrStacked
import app.lectrice.core.designsystem.BottomSheet
import app.lectrice.core.designsystem.LOW_ROOM
import app.lectrice.core.designsystem.LectriceIcon
import app.lectrice.core.designsystem.LectriceIconButton
import app.lectrice.core.designsystem.LectriceIcons
import app.lectrice.core.designsystem.LectriceTextButton
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.designsystem.PrimaryButton
import app.lectrice.core.designsystem.Text
import app.lectrice.core.model.NoteText

/**
 * "B4.1 A": a bookmark's note, to read or to write, on a sheet that stands on the keyboard. However it is closed, the note is saved.
 * With large letters the first words of the sentence go. On a phone on its side only the field and "Done" fit above the keyboard.
 */
@Composable
internal fun NoteSheet(note: NoteUi, actions: NoteActions) {
    val density = LocalDensity.current
    val room = with(density) { (LocalWindowInfo.current.containerSize.height - WindowInsets.ime.getBottom(density)).toDp() }
    val isLow = room < LOW_ROOM
    val isLarge = density.fontScale >= LARGE_FONT_SCALE
    // Another opening is another sheet: the one before has slid down already.
    key(note.sentenceId, note.opening) {
        BackHandler(onBack = actions::closeNote)
        BottomSheet(actions::closeNote, contentDescription = stringResource(R.string.note_sheet_a11y, note.pageLabel), aboveKeyboard = true) {
            Row(
                Modifier.weight(1f, fill = false).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).padding(horizontal = LectriceTheme.space.l),
                horizontalArrangement = Arrangement.spacedBy(LectriceTheme.space.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    if (!isLow) NoteHeader(note, isLarge, actions::closeNote)
                    NoteBody(note, actions, showsWords = !isLow && !isLarge, minLines = if (isLow || isLarge) 2 else 3, Modifier.weight(1f, fill = false))
                    if (!isLow) {
                        BesideOrStacked(
                            start = { LectriceTextButton(stringResource(R.string.bookmark_remove), actions::removeNotedBookmark, color = LectriceTheme.colors.errFg, style = LectriceTheme.type.label) },
                            end = { MainButton(note, actions) },
                            modifier = Modifier.fillMaxWidth().padding(top = LectriceTheme.space.s),
                            gap = LectriceTheme.space.s,
                        )
                    }
                }
                if (isLow) MainButton(note, actions)
            }
            Spacer(Modifier.padding(bottom = LectriceTheme.space.s).windowInsetsBottomHeight(WindowInsets.navigationBars.exclude(WindowInsets.ime)))
        }
    }
}

@Composable
private fun NoteHeader(note: NoteUi, isLarge: Boolean, onClose: () -> Unit) {
    val title = stringResource(if (isLarge) R.string.reader_page_a11y else R.string.note_title, note.pageLabel)
    Row(horizontalArrangement = Arrangement.spacedBy(LectriceTheme.space.s), verticalAlignment = Alignment.CenterVertically) {
        LectriceIcon(if (note.note == null) LectriceIcons.Bookmark else LectriceIcons.BookmarkNote, null, tint = LectriceTheme.colors.accent, size = LectriceTheme.size.iconL)
        Text(title, Modifier.weight(1f).semantics { heading() }, style = LectriceTheme.type.titleM, maxLines = 1, overflow = TextOverflow.Ellipsis)
        LectriceIconButton(LectriceIcons.Close, stringResource(R.string.common_close), onClose)
    }
}

/** What scrolls when it is too long for the room: the words of the sentence, a problem, and the note. */
@Composable
private fun NoteBody(note: NoteUi, actions: NoteActions, showsWords: Boolean, minLines: Int, modifier: Modifier) {
    val c = LectriceTheme.colors
    val scroll = rememberScrollState()
    // Not from the state, which doesn't follow each letter: the sheet can come up again in the middle of writing.
    val startText = remember(note.isWriting) { actions.keptNote()?.text.orEmpty() }
    var text by remember(startText) { mutableStateOf(startText) }
    LaunchedEffect(note.problem) { if (note.problem != null) scroll.animateScrollTo(0) }
    Column(modifier.verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(LectriceTheme.space.s)) {
        if (showsWords && note.firstWords.isNotEmpty()) Text(note.firstWords, style = LectriceTheme.type.bodyS, color = c.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        note.problem?.let { Text(stringResource(it.noteMessage()), Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, style = LectriceTheme.type.bodyS, color = c.errFg) }
        if (note.isWriting) {
            NoteField(startText, note.maxChars, minLines, actions::writingNote) {
                text = it
                actions.writeNote(it)
            }
        } else {
            Text(note.note.orEmpty(), Modifier.fillMaxWidth().padding(vertical = LectriceTheme.space.s), style = LectriceTheme.type.body.copy(textDirection = TextDirection.Content))
        }
    }
    if (note.isWriting) NoteText.roomLeft(text, note.maxChars)?.let { RoomLeft(it, note.maxChars) }
}

/** Said aloud only when the note is full: at each letter it would be too much. */
@Composable
private fun RoomLeft(left: Int, maxChars: Int) {
    val text = if (left == 0) stringResource(R.string.note_full, maxChars) else pluralStringResource(R.plurals.note_room_left, left, left)
    Text(
        text,
        Modifier.padding(top = LectriceTheme.space.xs).semantics { if (left == 0) liveRegion = LiveRegionMode.Polite },
        style = LectriceTheme.type.caption,
        color = LectriceTheme.colors.fg2,
    )
}

/** Opens with the cursor at the end. It keeps its text itself, so a letter waits for nobody. */
@Composable
private fun NoteField(startText: String, maxChars: Int, minLines: Int, onWriting: () -> Unit, onWrite: (String) -> Unit) {
    val c = LectriceTheme.colors
    val shape = RoundedCornerShape(8.dp)
    var field by remember { mutableStateOf(TextFieldValue(startText, TextRange(startText.length))) }
    val focus = remember { FocusRequester() }
    val presses = remember { MutableInteractionSource() }
    val label = stringResource(R.string.note)
    LaunchedEffect(Unit) { focus.requestFocus() }
    // A press goes on writing also where the field has kept the focus.
    LaunchedEffect(presses) { presses.interactions.collect { if (it is PressInteraction.Press) onWriting() } }
    BasicTextField(
        value = field,
        onValueChange = { typed ->
            val fitted = NoteText.fit(typed.text, typed.selection.end, maxChars)
            val isChanged = fitted.text != field.text
            field = if (fitted.text == typed.text) typed else TextFieldValue(fitted.text, TextRange(fitted.caret))
            if (isChanged) onWrite(fitted.text)
        },
        modifier = Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { if (it.isFocused) onWriting() }.semantics { contentDescription = label },
        textStyle = LectriceTheme.type.body.copy(color = c.fg, textDirection = TextDirection.Content),
        minLines = minLines,
        cursorBrush = SolidColor(c.accent),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        interactionSource = presses,
        decorationBox = { inner ->
            Box(Modifier.heightIn(min = LectriceTheme.size.touch).background(c.bg, shape).border(1.dp, c.accent, shape).padding(LectriceTheme.space.m)) {
                if (field.text.isEmpty()) Text(stringResource(R.string.note_placeholder), color = c.fg2)
                inner()
            }
        },
    )
}

@Composable
private fun MainButton(note: NoteUi, actions: NoteActions) {
    val width = Modifier.width(IntrinsicSize.Max)
    if (note.isWriting) {
        PrimaryButton(stringResource(R.string.note_done), actions::closeNote, width, minHeight = LectriceTheme.size.touch)
    } else {
        LectriceTextButton(stringResource(R.string.note_edit), actions::editNote, width)
    }
}

private const val LARGE_FONT_SCALE = 1.5f
