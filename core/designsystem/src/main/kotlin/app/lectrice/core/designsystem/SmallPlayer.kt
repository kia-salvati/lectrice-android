package app.lectrice.core.designsystem

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lectrice.core.model.SmallPlayerWords
import app.lectrice.core.model.StatusPart
import app.lectrice.core.model.shortTitle

interface SmallPlayerActions {
    /** To the heard book, with its sentence in view. */
    fun openBook()

    /** Also "Start again". */
    fun playPause()
    fun previous()
    fun next()
    fun openLibrary()
}

/**
 * The player on every screen but the heard book's own, where the reader's pill stands: at the bottom of a box as wide as the screen.
 * [isInLibrary]: it leaves room for the round button at the right, and has no way to the library.
 */
@Composable
fun SmallPlayer(
    words: SmallPlayerWords,
    title: String,
    pageLabel: String,
    hasSleepTimer: Boolean,
    isInLibrary: Boolean,
    actions: SmallPlayerActions,
    modifier: Modifier = Modifier,
) {
    val c = LectriceTheme.colors
    val group = stringResource(R.string.player_group)
    // Android's bar at the side of a turned phone moves the round button, but not the reader's pill.
    val barAtTheSide = WindowInsets.navigationBars.asPaddingValues().calculateEndPadding(LocalLayoutDirection.current)
    // From the library to another screen it grows as that comes in.
    val end by animateDpAsState(if (isInLibrary) PillSizes.BESIDE_ROUND_BUTTON + barAtTheSide else PillSizes.SIDE, motionTween(LocalReducedMotion.current, SCREENS_MS), label = "smallPlayerEnd")
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
            .padding(start = PillSizes.SIDE, end = end, bottom = PillSizes.BOTTOM)
            .height(PillSizes.height())
            .clip(CircleShape)
            .background(c.bg2)
            .border(1.dp, c.line, CircleShape)
            // Nothing under it is pressed through it.
            .pointerInput(Unit) {}
            .semantics {
                isTraversalGroup = true
                traversalIndex = 1f
                contentDescription = group
            },
    ) {
        Spoken(words.text())
        val hasMoon = hasSleepTimer && maxWidth + PillSizes.SIDE + end >= PillSizes.WIDE_SCREEN
        val wanted = partWidths(words, pageLabel, hasMoon, isInLibrary)
        val parts = partsThatFit(wanted, room = constraints.maxWidth - fixedWidth(words), name = nameWidth(words, title))
        val givenUp = wanted.keys - parts
        Row(Modifier.fillMaxSize().padding(horizontal = PillSizes.PADDING), verticalAlignment = Alignment.CenterVertically) {
            PlayerButtons(words, parts, actions)
            PlayerWords(words, parts, givenUp, title, pageLabel, actions, Modifier.weight(1f))
            if (PlayerPart.ButtonWords in parts) LectriceTextButton(stringResource(R.string.player_start_again), actions::playPause, style = LectriceTheme.type.label)
            if (PlayerPart.Library in parts) LectriceTextButton(stringResource(R.string.player_library), actions::openLibrary, style = LectriceTheme.type.label)
        }
    }
}

@Composable
private fun PlayerButtons(words: SmallPlayerWords, parts: Set<PlayerPart>, actions: SmallPlayerActions) {
    if (words == SmallPlayerWords.Stopped || PlayerPart.ButtonWords in parts) return
    val label = when (words) {
        SmallPlayerWords.Paused -> R.string.player_play
        SmallPlayerWords.Finished -> R.string.player_start_again
        else -> R.string.player_pause
    }
    if (PlayerPart.Previous in parts) LectriceIconButton(LectriceIcons.SkipPrevious, stringResource(R.string.player_previous), actions::previous)
    PlayButton(
        playing = label == R.string.player_pause,
        onClick = actions::playPause,
        contentDescription = stringResource(label),
        size = PLAY_SIZE,
        discSize = 40.dp,
        preparing = words == SmallPlayerWords.Preparing,
    )
    if (PlayerPart.Next in parts) LectriceIconButton(LectriceIcons.SkipNext, stringResource(R.string.player_next), actions::next)
}

@Composable
private fun PlayerWords(words: SmallPlayerWords, parts: Set<PlayerPart>, givenUp: Set<PlayerPart>, title: String, pageLabel: String, actions: SmallPlayerActions, modifier: Modifier) {
    val back = stringResource(R.string.player_back_a11y, isolated(title), pageLabel)
    val label = if (PlayerPart.Moon in parts) stringResource(R.string.player_back_with_timer_a11y, back) else back
    // For TalkBack nothing has to give way.
    val hidden = listOfNotNull(
        hiddenAction(R.string.player_previous, PlayerPart.Previous in givenUp, actions::previous),
        hiddenAction(R.string.player_next, PlayerPart.Next in givenUp, actions::next),
        hiddenAction(R.string.player_library, PlayerPart.Library in givenUp, actions::openLibrary),
    )
    Row(
        modifier
            .height(LectriceTheme.size.touch)
            .clip(CircleShape)
            .clickable(interactionSource = null, indication = ripple(), role = Role.Button, onClick = actions::openBook)
            .padding(horizontal = WORDS_PADDING)
            .semantics(mergeDescendants = true) {
                contentDescription = label
                customActions = hidden
            },
        horizontalArrangement = Arrangement.spacedBy(MARK_GAP),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (PlayerPart.Bars in parts) {
            CompositionLocalProvider(LocalReducedMotion provides (LocalReducedMotion.current || words == SmallPlayerWords.InCall)) { Equalizer() }
        }
        if (PlayerPart.Moon in parts) LectriceIcon(LectriceIcons.Bedtime, null, size = MOON_SIZE)
        StatusLine(statusParts(words, parts, title, pageLabel), style = LectriceTheme.type.label, color = LectriceTheme.colors.fg)
    }
}

@Composable
private fun hiddenAction(@StringRes label: Int, isHidden: Boolean, action: () -> Unit): CustomAccessibilityAction? =
    if (isHidden) CustomAccessibilityAction(stringResource(label)) { action(); true } else null

@Composable
private fun statusParts(words: SmallPlayerWords, parts: Set<PlayerPart>, title: String, pageLabel: String): List<StatusPart> {
    val name = StatusPart(isolated(shortTitle(title)), shrinks = true)
    val hasStateWords = PlayerPart.StateWords in parts
    return when (words) {
        SmallPlayerWords.Plays, SmallPlayerWords.InCall -> if (PlayerPart.Page in parts) listOf(name, StatusPart(stringResource(R.string.player_page, pageLabel))) else listOf(name)
        SmallPlayerWords.Paused, SmallPlayerWords.Finished -> if (hasStateWords) listOf(StatusPart(words.text()), name) else listOf(name)
        SmallPlayerWords.Preparing -> listOf(StatusPart(if (hasStateWords) words.text() else stringResource(R.string.player_preparing_short), shrinks = true))
        SmallPlayerWords.Stopped -> listOf(StatusPart(words.text(), shrinks = true))
    }
}

/** What TalkBack hears when it changes, and what most states show. */
@Composable
private fun SmallPlayerWords.text(): String = stringResource(
    when (this) {
        SmallPlayerWords.Plays, SmallPlayerWords.InCall -> R.string.player_playing
        SmallPlayerWords.Paused -> R.string.player_paused
        SmallPlayerWords.Preparing -> R.string.player_preparing
        SmallPlayerWords.Finished -> R.string.player_finished
        SmallPlayerWords.Stopped -> R.string.player_stopped
    },
)

// ===== room =====

/** What stands beside the name. Where room is short the first one goes first. */
internal enum class PlayerPart {
    Bars, Page, Moon,

    /** "Start again" in words; else it is the round button. */
    ButtonWords,
    Library, Previous, Next,

    /** "Paused", "Finished", and the longer words for preparing: the play button says it, too. */
    StateWords,
}

internal fun partsThatFit(widths: Map<PlayerPart, Int>, room: Int, name: Int): Set<PlayerPart> {
    val parts = widths.keys.toSortedSet()
    while (parts.isNotEmpty() && room - parts.sumOf { widths.getValue(it) } < name) parts -= parts.first()
    return parts
}

/** The parts of this state, and what each takes. */
@Composable
private fun partWidths(words: SmallPlayerWords, pageLabel: String, hasMoon: Boolean, isInLibrary: Boolean): Map<PlayerPart, Int> {
    val separator = widthOf(SEPARATOR)
    val touch = LectriceTheme.size.touch.px()
    return buildMap {
        if (hasMoon) put(PlayerPart.Moon, (MOON_SIZE + MARK_GAP).px())
        when (words) {
            SmallPlayerWords.Plays, SmallPlayerWords.InCall -> {
                put(PlayerPart.Bars, (BARS_WIDTH + MARK_GAP).px())
                put(PlayerPart.Page, separator + widthOf(stringResource(R.string.player_page, pageLabel)))
            }
            SmallPlayerWords.Paused -> put(PlayerPart.StateWords, widthOf(words.text()) + separator)
            SmallPlayerWords.Preparing -> put(PlayerPart.StateWords, widthOf(words.text()) - widthOf(stringResource(R.string.player_preparing_short)))
            SmallPlayerWords.Finished -> {
                put(PlayerPart.StateWords, widthOf(words.text()) + separator)
                put(PlayerPart.ButtonWords, widthOf(stringResource(R.string.player_start_again)) + TEXT_BUTTON_PADDING.px() - PLAY_SIZE.px())
                if (!isInLibrary) put(PlayerPart.Library, widthOf(stringResource(R.string.player_library)) + TEXT_BUTTON_PADDING.px())
            }
            SmallPlayerWords.Stopped -> Unit
        }
        if (words != SmallPlayerWords.Finished && words != SmallPlayerWords.Stopped) {
            put(PlayerPart.Previous, touch)
            put(PlayerPart.Next, touch)
        }
    }
}

@Composable
private fun fixedWidth(words: SmallPlayerWords): Int =
    (PillSizes.PADDING * 2 + WORDS_PADDING * 2 + if (words == SmallPlayerWords.Stopped) 0.dp else PLAY_SIZE).px()

/** What the name needs, or the words that stand in its place. */
@Composable
private fun nameWidth(words: SmallPlayerWords, title: String): Int = when (words) {
    SmallPlayerWords.Preparing -> widthOf(stringResource(R.string.player_preparing_short))
    SmallPlayerWords.Stopped -> widthOf(words.text())
    else -> minOf(widthOf(shortTitle(title)), NAME_MIN_WIDTH.px())
}

@Composable
private fun widthOf(text: String): Int = rememberTextMeasurer().measure(text, LectriceTheme.type.label, maxLines = 1).size.width

@Composable
private fun Dp.px(): Int = with(LocalDensity.current) { roundToPx() }

private const val SEPARATOR = " · "
private val NAME_MIN_WIDTH = 120.dp
private val PLAY_SIZE = 48.dp
private val WORDS_PADDING = 8.dp
private val MARK_GAP = 6.dp
private val MOON_SIZE = 16.dp
private val BARS_WIDTH = 13.dp
private val TEXT_BUTTON_PADDING = 24.dp
