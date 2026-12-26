package app.lectrice

import android.app.KeyguardManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.designsystem.MessageBar
import app.lectrice.core.designsystem.ScreenMessages
import app.lectrice.core.model.AppMessage
import app.lectrice.feature.reader.ReaderWish
import app.lectrice.feature.reader.watchKeyguard

/**
 * The one bar for [messages]: at the place that the screen names, else [bottom] above Android's own bar. [isFree]: nothing covers that place. It is
 * always there, so that TalkBack says each message.
 */
@Composable
internal fun BoxScope.FrameMessages(messages: MessageCenter, message: State<AppMessage?>, screen: ScreenMessages?, navigator: Navigator, isFree: Boolean, bottom: Dp) {
    TellIfInSight(messages, isFree)
    val hasOwn = screen?.hasOwn == true
    LaunchedEffect(messages, hasOwn) { messages.screenHasOwn(hasOwn) }
    // The screen's own is there a moment before [messages] knows.
    val notOverItsOwn = Modifier.drawWithContent { if (screen?.hasOwn != true) drawContent() }
    Box(
        Modifier.matchParentSize().then(notOverItsOwn).padding(screen?.place ?: aboveAndroidsBar(bottom)).semantics {
            isTraversalGroup = true
            // After the screen, before the small player.
            traversalIndex = 0.5f
        },
        contentAlignment = Alignment.BottomCenter,
    ) {
        MessageBar(
            message.value,
            onAction = { pressed ->
                messages.press(pressed)
                when (pressed) {
                    is AppMessage.Added -> navigator.showBook(pressed.documentId, ReaderWish.Look)
                    is AppMessage.AlreadyThere -> navigator.showBook(pressed.documentId, ReaderWish.Look)
                    else -> Unit
                }
            },
            onHold = messages::hold,
        )
    }
}

/** Not over the lock screen: a message can name another book, and its button changes what is heard. */
@Composable
private fun TellIfInSight(messages: MessageCenter, isFree: Boolean) {
    val context = LocalContext.current
    val keyguard = remember(context) { context.getSystemService(KeyguardManager::class.java) }
    var isLocked by remember { mutableStateOf(keyguard.isKeyguardLocked) }
    DisposableEffect(context) {
        val stop = watchKeyguard(context) { unlocked -> isLocked = !unlocked && keyguard.isKeyguardLocked }
        onDispose { stop() }
    }
    // Before the one below, which asks for it in the same moment.
    LifecycleResumeEffect(keyguard) {
        isLocked = keyguard.isKeyguardLocked
        onPauseOrDispose { }
    }
    LifecycleResumeEffect(messages, isFree, isLocked) {
        val isInSight = isFree && !isLocked
        if (isInSight) messages.comesInSight()
        onPauseOrDispose { if (isInSight) messages.goesOutOfSight() }
    }
}

@Composable
private fun aboveAndroidsBar(bottom: Dp): PaddingValues {
    val android = WindowInsets.navigationBars.union(WindowInsets.displayCutout).asPaddingValues()
    val direction = LocalLayoutDirection.current
    val side = LectriceTheme.space.l
    return PaddingValues(start = android.calculateStartPadding(direction) + side, end = android.calculateEndPadding(direction) + side, bottom = android.calculateBottomPadding() + bottom)
}
