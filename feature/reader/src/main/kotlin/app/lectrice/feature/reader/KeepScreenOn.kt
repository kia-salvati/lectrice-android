package app.lectrice.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.LifecycleResumeEffect

/** The phone's screen stays on only while someone can be reading along. */
internal data class ReadingAlong(
    /** The switch in the page's sheet. */
    val isWanted: Boolean,
    /** The book on the screen is the one that is read, and nothing (a pause, a call, the sleep timer) holds it. */
    val isHeard: Boolean,
    val follows: Boolean,
    val isListenOpen: Boolean,
    val isLocked: Boolean,
) {
    val keepsScreenOn: Boolean get() = isWanted && isHeard && (follows || isListenOpen) && !isLocked
}

@Composable
internal fun KeepScreenOn(reading: ReadingAlong) {
    val view = LocalView.current
    var isInFront by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        isInFront = true
        onPauseOrDispose { isInFront = false }
    }
    val isOn = reading.keepsScreenOn && isInFront
    DisposableEffect(view, isOn) {
        view.keepScreenOn = isOn
        onDispose { view.keepScreenOn = false }
    }
}
