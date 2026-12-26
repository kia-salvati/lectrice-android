package app.lectrice.core.designsystem

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** How much of the screen's bottom the small player takes, without Android's own bar ([PillSizes.bottomRoom]); 0 without a player. */
val LocalBottomRoom = compositionLocalOf { 0.dp }

/** The end of a page that scrolls: its last line comes free of Android's own bar and of the small player, with [air] below it. */
@Composable
fun PageEnd(air: Dp = 48.dp) = Spacer(Modifier.navigationBarsPadding().height(air + LocalBottomRoom.current))

/**
 * Sheets, questions and viewers are drawn inside the screens, so below the small player and the messages. What covers a screen says so
 * here ([CoversScreen]), and those two stay away.
 */
class ScreenCover {
    private var covers by mutableIntStateOf(0)
    val isCovered: Boolean get() = covers > 0

    internal fun add() {
        covers++
    }

    internal fun remove() {
        covers--
    }
}

/** Null where nothing is drawn over the screens. */
val LocalScreenCover = staticCompositionLocalOf<ScreenCover?> { null }

/** Whatever calls this covers the screen for as long as it is there. */
@Composable
fun CoversScreen() {
    val cover = LocalScreenCover.current ?: return
    DisposableEffect(cover) {
        cover.add()
        onDispose { cover.remove() }
    }
}
