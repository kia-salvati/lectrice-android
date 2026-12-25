package app.lectrice.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lectrice.core.model.ColumnWidth
import app.lectrice.core.model.Letters
import app.lectrice.core.model.Lines
import app.lectrice.core.model.PageLook
import app.lectrice.core.model.PageLookActions
import app.lectrice.core.model.Paper
import app.lectrice.core.model.ReadyPage
import app.lectrice.core.model.Spacing
import app.lectrice.core.model.TextSize
import kotlin.math.roundToInt

/** How the page looks: in the reader's sheet, where the text above it changes with every press, and in Settings. */
@Composable
fun PageLookControls(textSize: TextSize, look: PageLook, isScreenKeptOn: Boolean, actions: PageLookActions, modifier: Modifier = Modifier) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        ReadyPages(look, actions::setLook)
        TextSizeRow(textSize, actions::setTextSize)
        Papers(look.paper) { actions.setLook(look.copy(paper = it)) }
        ListRow(
            stringResource(R.string.look_single),
            onClick = { isOpen = !isOpen },
            trailing = { LectriceIcon(if (isOpen) LectriceIcons.ExpandLess else LectriceIcons.ExpandMore, null, tint = LectriceTheme.colors.fg2) },
        )
        if (isOpen) SingleThings(look, actions::setLook)
        SwitchRow(stringResource(R.string.look_quiet), look.quietOthers, { actions.setLook(look.copy(quietOthers = it)) })
        SwitchRow(stringResource(R.string.look_screen_on), isScreenKeptOn, actions::setKeepScreenOn, subtitle = stringResource(R.string.look_screen_on_sub))
    }
}

@Composable
private fun ReadyPages(look: PageLook, onChange: (PageLook) -> Unit) {
    val chosen = ReadyPage.of(look)
    val cards = @Composable { card: Modifier -> ReadyPage.entries.forEach { page -> ReadyPageCard(page, page == chosen, card) { onChange(page.on(look)) } } }
    val group = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).selectableGroup()
    // Three beside each other have no room for large letters.
    if (LocalDensity.current.fontScale >= STACKED_FONT_SCALE) {
        Column(group, verticalArrangement = Arrangement.spacedBy(8.dp)) { cards(Modifier.fillMaxWidth()) }
    } else {
        Row(group.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) { cards(Modifier.weight(1f).fillMaxHeight()) }
    }
}

/** Some words as the page would show them, and its name. */
@Composable
private fun ReadyPageCard(page: ReadyPage, isChosen: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = LectriceTheme.colors
    val shape = RoundedCornerShape(12.dp)
    val name = stringResource(
        when (page) {
            ReadyPage.Usual -> R.string.look_page_usual
            ReadyPage.Airy -> R.string.look_page_airy
            ReadyPage.ClearLetters -> R.string.look_page_clear
        },
    )
    val letters = rememberReadingLetters(page.on(PageLook()))
    Column(
        modifier
            .clip(shape)
            .background(if (isChosen) c.accentContainer else c.bg)
            .border(if (isChosen) 2.dp else 1.dp, if (isChosen) c.accent else c.line, shape)
            .selectable(isChosen, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        val color = if (isChosen) c.onAccentContainer else c.fg
        Text(stringResource(R.string.look_page_words), Modifier.clearAndSetSemantics { }, style = letters.of(LectriceTheme.type.serif(13.sp, 19.sp)), color = color, maxLines = 2)
        Text(name, Modifier.padding(top = 6.dp), style = LectriceTheme.type.label, color = color)
    }
}

/** − and + go one step. For TalkBack the value between them is a slider that says each new size. */
@Composable
private fun TextSizeRow(size: TextSize, onChange: (TextSize) -> Unit) {
    val label = stringResource(R.string.look_size)
    val value = stringResource(R.string.look_percent, size.percent)
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f).clearAndSetSemantics { }, style = LectriceTheme.type.labelL)
        LetterButton(LetterButtonSize.Small, stringResource(R.string.look_smaller), enabled = size != TextSize.entries.first()) { onChange(size.smaller()) }
        Text(
            value,
            Modifier.widthIn(min = 64.dp).clearAndSetSemantics {
                contentDescription = label
                stateDescription = value
                liveRegion = LiveRegionMode.Polite
                progressBarRangeInfo = ProgressBarRangeInfo(size.ordinal.toFloat(), 0f..TextSize.entries.lastIndex.toFloat(), TextSize.entries.size - 2)
                setProgress { step ->
                    val target = TextSize.entries[step.roundToInt().coerceIn(0, TextSize.entries.lastIndex)]
                    if (target != size) onChange(target)
                    target != size
                }
            },
            style = LectriceTheme.type.labelL,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
        LetterButton(LetterButtonSize.Large, stringResource(R.string.look_larger), enabled = size != TextSize.entries.last()) { onChange(size.larger()) }
    }
}

private enum class LetterButtonSize(val text: String, val dp: Int) { Small("A−", 14), Large("A+", 18) }

@Composable
private fun LetterButton(size: LetterButtonSize, description: String, enabled: Boolean, onClick: () -> Unit) {
    val c = LectriceTheme.colors
    // The ring has a fixed size, so its letter must not grow with the font scale.
    val textSize = (size.dp / LocalDensity.current.fontScale).sp
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(interactionSource = null, indication = ripple(bounded = false, radius = 20.dp), enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(c.bg).border(1.dp, c.line, CircleShape), contentAlignment = Alignment.Center) {
            Text(size.text, Modifier.clearAndSetSemantics { }, style = LectriceTheme.type.label.copy(fontSize = textSize, lineHeight = textSize), color = if (enabled) c.fg else c.fg2, maxLines = 1)
        }
    }
}

@Composable
private fun Papers(paper: Paper, onChange: (Paper) -> Unit) {
    val label = stringResource(R.string.look_paper)
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(label, Modifier.weight(1f), style = LectriceTheme.type.labelL)
        // Each paper says its own name below.
        Text(paper.label(), Modifier.clearAndSetSemantics { }, style = LectriceTheme.type.bodyS, color = LectriceTheme.colors.fg2)
    }
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp).selectableGroup().semantics { contentDescription = label }) {
        Paper.entries.forEach { PaperButton(it, it == paper) { onChange(it) } }
    }
}

/** The paper with a letter on it. The chosen one has a thick ring with a gap, so it isn't told by colour alone. */
@Composable
private fun PaperButton(paper: Paper, isChosen: Boolean, onClick: () -> Unit) {
    val c = LectriceTheme.colors
    val set = Tokens.of(paper, isSystemInDarkTheme())
    val name = paper.label()
    Box(
        Modifier
            .size(PAPER_TOUCH)
            .selectable(isChosen, interactionSource = null, indication = ripple(bounded = false, radius = 24.dp), role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        if (isChosen) Box(Modifier.size(PAPER_TOUCH).border(3.dp, c.accent, CircleShape))
        Box(Modifier.size(PAPER_DISC).clip(CircleShape).background(Color(set.bg)).border(1.dp, c.fg2, CircleShape), contentAlignment = Alignment.Center) {
            val isStrong = paper == Paper.Strong || paper == Paper.StrongDark
            val textSize = ((if (paper == Paper.System) 11 else 16) / LocalDensity.current.fontScale).sp
            Text(
                if (paper == Paper.System) SYSTEM_LETTERS else PAPER_LETTER,
                Modifier.clearAndSetSemantics { },
                style = LectriceTheme.type.label.copy(fontSize = textSize, lineHeight = textSize, fontWeight = if (isStrong) FontWeight.Black else FontWeight.Medium),
                color = Color(set.fg),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun Paper.label(): String = stringResource(
    when (this) {
        Paper.System -> R.string.look_paper_system
        Paper.Light -> R.string.look_paper_light
        Paper.Cream -> R.string.look_paper_cream
        Paper.Dark -> R.string.look_paper_dark
        Paper.Black -> R.string.look_paper_black
        Paper.Strong -> R.string.look_paper_strong
        Paper.StrongDark -> R.string.look_paper_strong_dark
    },
)

@Composable
private fun SingleThings(look: PageLook, onChange: (PageLook) -> Unit) {
    val usual = R.string.look_usual
    Choice(R.string.look_letters, listOf(Letters.Usual to usual, Letters.Clear to R.string.look_letters_clear, Letters.Dyslexic to R.string.look_letters_dyslexic), look.letters) { onChange(look.copy(letters = it)) }
    Choice(R.string.look_lines, listOf(Lines.Usual to usual, Lines.Wide to R.string.look_wide, Lines.Wider to R.string.look_wider), look.lines) { onChange(look.copy(lines = it)) }
    Choice(R.string.look_spacing, listOf(Spacing.Usual to usual, Spacing.Wide to R.string.look_wide, Spacing.Wider to R.string.look_wider), look.spacing) { onChange(look.copy(spacing = it)) }
    Choice(R.string.look_width, listOf(ColumnWidth.Narrow to R.string.look_narrow, ColumnWidth.Usual to usual, ColumnWidth.Wide to R.string.look_wide), look.width) { onChange(look.copy(width = it)) }
}

@Composable
private fun <T> Choice(title: Int, options: List<Pair<T, Int>>, chosen: T, onChoose: (T) -> Unit) {
    val name = stringResource(title)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(name, Modifier.clearAndSetSemantics { }, style = LectriceTheme.type.bodyS, color = LectriceTheme.colors.fg2)
        SegmentedControl(options.map { stringResource(it.second) }, options.indexOfFirst { it.first == chosen }, { onChoose(options[it].first) }, contentDescription = name)
    }
}

private const val STACKED_FONT_SCALE = 1.5f
private const val PAPER_LETTER = "A"
private const val SYSTEM_LETTERS = "Sys"
private val PAPER_TOUCH = 48.dp
private val PAPER_DISC = 38.dp
