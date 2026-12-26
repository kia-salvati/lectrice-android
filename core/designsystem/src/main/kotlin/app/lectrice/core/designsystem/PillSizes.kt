package app.lectrice.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The reader's pill and the small player have the same place and size, so one can follow the other without a jump. */
object PillSizes {
    /** From the sides of the screen. */
    val SIDE = 12.dp

    /** From the bottom of the screen, above Android's own bar. */
    val BOTTOM = 12.dp

    /** At the right, where a round button stands beside the small player. */
    val BESIDE_ROUND_BUTTON = 84.dp

    /** Inside, before the first button and after the last one. */
    val PADDING = 8.dp

    /** From this width of the screen on there is room for more than the words. */
    val WIDE_SCREEN = 400.dp

    @Composable
    fun height(): Dp = if (LocalDensity.current.fontScale >= TALL_FONT_SCALE) 72.dp else 56.dp

    /** What a pill takes of a screen's bottom, with some air above it. */
    @Composable
    fun bottomRoom(): Dp = height() + 24.dp

    private const val TALL_FONT_SCALE = 2f
}
