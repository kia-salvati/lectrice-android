package app.lectrice

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.designsystem.LocalBottomRoom
import app.lectrice.core.designsystem.LocalScreenCover
import app.lectrice.core.designsystem.LocalScreenMessages
import app.lectrice.core.designsystem.PillSizes
import app.lectrice.core.designsystem.SCREENS_MS
import app.lectrice.core.designsystem.ScreenCover
import app.lectrice.core.designsystem.ScreenMessages
import app.lectrice.core.designsystem.SmallPlayer
import app.lectrice.core.designsystem.SmallPlayerActions
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.SleepTimer
import app.lectrice.core.model.SmallPlayerWords
import app.lectrice.feature.reader.ReaderWish
import app.lectrice.feature.reader.Stand
import app.lectrice.feature.reader.standOf

/**
 * The screens, one after the other, and above them the small player with the heard book and what the app has to say ([FrameMessages]). A screen
 * learns through [LocalBottomRoom] what the player takes of its bottom; the reader makes its own room and gets `isPlayerBelow` for that.
 * A book that was added can open here by itself ([ImportedBooks]).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppFrame(screens: OpenScreens, playback: PlaybackController, messages: MessageCenter, imported: ImportedBooks, content: @Composable (screen: Screen, isPlayerBelow: Boolean) -> Unit) {
    val navigator = screens.navigator
    val playing = playback.state.collectAsStateWithLifecycle()
    // Also while the app isn't seen: else a message from before would be drawn for a moment when it comes back, over the lock screen, too.
    val message = messages.seen.collectAsState()
    val messagesOf = remember { mutableStateMapOf<Screen, ScreenMessages>() }
    val cover = remember { ScreenCover() }
    val isKeyboardUp = WindowInsets.imeAnimationTarget.getBottom(LocalDensity.current) > 0
    val room = PillSizes.bottomRoom()
    val change = updateTransition(navigator.top, label = "screens")
    Box {
        change.AnimatedContent(
            transitionSpec = {
                val direction = if (navigator.lastWasBack) -1 else 1
                (slideInHorizontally(tween(SCREENS_MS)) { it * direction / SLIDE_DIVISOR } + fadeIn(tween(SCREENS_MS)))
                    .togetherWith(slideOutHorizontally(tween(SCREENS_MS)) { -it * direction / SLIDE_DIVISOR } + fadeOut(tween(SCREENS_MS)))
            },
        ) { screen ->
            val isPlayerBelow by rememberIsPlayerOn(screen, navigator, playing)
            // The keyboard covers the player's place. Under a sheet the page stays as it is, also while something is typed there.
            val takesRoom = isPlayerBelow && screen !is Screen.Reader && (!isKeyboardUp || cover.isCovered)
            val own = remember { ScreenMessages(message) }
            DisposableEffect(own) {
                messagesOf[screen] = own
                onDispose { messagesOf -= screen }
            }
            CompositionLocalProvider(LocalScreenCover provides cover, LocalScreenMessages provides own, LocalBottomRoom provides if (takesRoom) room else 0.dp) {
                // The outgoing screen of a transition stays out of the accessibility tree.
                Box((if (screen != navigator.top) Modifier.clearAndSetSemantics { } else Modifier).then(own.onScreen)) {
                    screens.stores.Scope(screen, navigator.stack) { content(screen, isPlayerBelow) }
                }
            }
        }

        imported.OpenIn(navigator) { cover.isInUse || isKeyboardUp || screens.isAsking }
        val isWanted by rememberIsPlayerOn(navigator.top, navigator, playing)
        val isBottomTaken = isWanted || navigator.top is Screen.Reader || navigator.top == Screen.Library
        FrameMessages(
            messages, message, messagesOf[navigator.top], navigator,
            isFree = !cover.isCovered && !isKeyboardUp && navigator.top != Screen.Welcome,
            bottom = if (isBottomTaken) room else LectriceTheme.space.l,
        )
        val book by remember { derivedStateOf { playing.value.heardBook() } }
        // Where the reader's own pill comes in its place, it stays until the new screen stands: else the place would be empty for a moment.
        val isChanging = change.currentState != change.targetState
        var last by remember { mutableStateOf<HeardBook?>(null) }
        val shown = if (isWanted) book else last.takeIf { isChanging }
        SideEffect { last = shown }
        if (shown != null && !cover.isCovered && !isKeyboardUp) {
            val actions = remember(navigator, playback) { PlayerActions(navigator, playback) }
            Box(Modifier.align(Alignment.BottomCenter).then(if (isWanted) Modifier else Modifier.clearAndSetSemantics { })) {
                SmallPlayer(shown.words, shown.title, shown.pageLabel, shown.hasSleepTimer, isInLibrary = navigator.top == Screen.Library, if (isWanted) actions else NothingToPress)
            }
        }
    }
}

@Composable
private fun rememberIsPlayerOn(screen: Screen, navigator: Navigator, playing: State<PlaybackState>): State<Boolean> = remember(screen, navigator, playing) {
    derivedStateOf { playing.value.hasSmallPlayerOn(screen, isJustOpened = screen is Screen.Reader && navigator.wish?.documentId == screen.documentId) }
}

/** [isJustOpened]: the player hasn't been asked yet whether the reader's book becomes the heard one. */
internal fun PlaybackState.hasSmallPlayerOn(screen: Screen, isJustOpened: Boolean): Boolean = wasPlayed && when (screen) {
    Screen.Welcome -> false
    is Screen.Reader -> standOf(screen.documentId, isDecided = !isJustOpened) == Stand.OnlyShown
    else -> true
}

/** What the small player shows of it. */
private data class HeardBook(val words: SmallPlayerWords, val title: String, val pageLabel: String, val hasSleepTimer: Boolean)

private fun PlaybackState.heardBook(): HeardBook? =
    SmallPlayerWords.of(this)?.let { HeardBook(it, title.orEmpty(), pageLabel.orEmpty(), hasSleepTimer = sleep != SleepTimer.Off) }

private class PlayerActions(private val navigator: Navigator, private val playback: PlaybackController) : SmallPlayerActions {
    override fun openBook() {
        playback.state.value.documentId?.let { navigator.showBook(it, ReaderWish.Look) }
    }

    override fun playPause() = playback.togglePlayPause()
    override fun previous() = playback.previous()
    override fun next() = playback.next()
    override fun openLibrary() = navigator.resetTo(Screen.Library)
}

/** For a player that is about to go. */
private object NothingToPress : SmallPlayerActions {
    override fun openBook() = Unit
    override fun playPause() = Unit
    override fun previous() = Unit
    override fun next() = Unit
    override fun openLibrary() = Unit
}

private const val SLIDE_DIVISOR = 6
