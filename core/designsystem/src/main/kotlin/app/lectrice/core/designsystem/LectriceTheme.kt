package app.lectrice.core.designsystem

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.View
import android.view.WindowInsetsController
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lectrice.core.model.Paper

/**
 * The only file with colour values (README §4.3; v2 brief §4). Kept as ARGB `Long`s so the JVM contrast test can read
 * them without Android.
 */
@Immutable
data class TokenSet(
    val bg: Long,
    val bg2: Long,
    val fg: Long,
    val fg2: Long,
    /** The paragraphs that aren't read, when the reader wants them paler. */
    val quiet: Long,
    val line: Long,
    val accent: Long,
    val onAccent: Long,
    val hl: Long,
    val hlFg: Long,
    val errBg: Long,
    val errFg: Long,
    val accentContainer: Long,
    val onAccentContainer: Long,
    val warnBg: Long,
    val warnFg: Long,
    val okFg: Long,
    val inverseBg: Long,
    val inverseFg: Long,
    val scrim: Long,
    /** Cover tile hues 0–5, background and text (first brief §9.1). */
    val tiles: List<Long>,
    val onTiles: List<Long>,
    val isDark: Boolean,
    /** Around sheets, dialogs, banners and boxes of code on papers where they have the page's own colour; else nothing. */
    val edge: Long = 0x00000000,
    /** Figures: the paper under a picture and the viewer's backdrop, text and Close button. The same in every theme. */
    val figurePaper: Long = 0xFFFFFFFF,
    val viewerBackdrop: Long = 0xE0000000,
    val viewerFg: Long = 0xFFE8E6E1,
    val viewerControl: Long = 0x66000000,
    val viewerControlLine: Long = 0x66FFFFFF,
)

object Tokens {
    val light = TokenSet(
        bg = 0xFFFFFFFF, bg2 = 0xFFF3F3EF, fg = 0xFF1C1F24, fg2 = 0xFF5B636D, quiet = 0xFF686F78, line = 0xFFD3D3CD,
        accent = 0xFF1D5FAE, onAccent = 0xFFFFFFFF, hl = 0xFFFFE58F, hlFg = 0xFF1C1F24,
        errBg = 0xFFFBE7E5, errFg = 0xFF8B1A12, accentContainer = 0xFFDCE8F7, onAccentContainer = 0xFF0E3A6E,
        warnBg = 0xFFFFF1D0, warnFg = 0xFF6B4A00, okFg = 0xFF1E6B35, inverseBg = 0xFF1C1F24, inverseFg = 0xFFFFFFFF,
        scrim = 0x521C1F24,
        tiles = listOf(0xFFDCE8F7, 0xFFE5F0DC, 0xFFF6E3D3, 0xFFEADFF3, 0xFFDCEFEF, 0xFFF3E6C4),
        onTiles = listOf(0xFF0E3A6E, 0xFF22461A, 0xFF5A2E0B, 0xFF3D2257, 0xFF0F4444, 0xFF4F3A00),
        isDark = false,
    )

    val dark = TokenSet(
        bg = 0xFF121417, bg2 = 0xFF1C1F24, fg = 0xFFE8E6E1, fg2 = 0xFFA8ADB5, quiet = 0xFF82878F, line = 0xFF363A41,
        accent = 0xFF8AB8FF, onAccent = 0xFF0B1A33, hl = 0xFF4D4214, hlFg = 0xFFFFF6D8,
        errBg = 0xFF44181A, errFg = 0xFFF4B1AD, accentContainer = 0xFF22344F, onAccentContainer = 0xFFD6E6FF,
        warnBg = 0xFF3A2E0E, warnFg = 0xFFF5D27A, okFg = 0xFF8FD6A3, inverseBg = 0xFFE8E6E1, inverseFg = 0xFF121417,
        scrim = 0x80000000,
        tiles = listOf(0xFF22344F, 0xFF25361E, 0xFF40291A, 0xFF33264A, 0xFF163838, 0xFF3B2F10),
        onTiles = listOf(0xFFD6E6FF, 0xFFCDE8BF, 0xFFF6D5BC, 0xFFE6D6F5, 0xFFBFE6E6, 0xFFF1DFA8),
        isDark = true,
    )

    /** True black for OLED: its own base values, the rest from dark. */
    val black = dark.copy(
        bg = 0xFF000000, bg2 = 0xFF121212, fg = 0xFFE6E3DD, fg2 = 0xFFA3A3A3, line = 0xFF2A2A2A,
        hl = 0xFF3D3410, hlFg = 0xFFFFF3CC,
    )

    /** Warm and calm: its own base values, the rest from light. */
    val cream = light.copy(
        bg = 0xFFF8F1E1, bg2 = 0xFFEFE6D2, fg = 0xFF2B2620, fg2 = 0xFF5F5748, quiet = 0xFF6D6452, line = 0xFFD3C7AC,
        accent = 0xFF1B5798, hl = 0xFFFFE08A, hlFg = 0xFF2B2620,
    )

    /** Every text at least 7:1. Messages and covers are black and white, so what is what must be told by words, signs and lines. */
    val strong = light.copy(
        bg = 0xFFFFFFFF, bg2 = 0xFFFFFFFF, fg = 0xFF000000, fg2 = 0xFF333333, quiet = 0xFF444444, line = 0xFF767676,
        accent = 0xFF003C8F, hl = 0xFFFFE600, hlFg = 0xFF000000,
        errBg = 0xFFFFFFFF, errFg = 0xFF000000, accentContainer = 0xFFD9D9D9, onAccentContainer = 0xFF000000,
        warnBg = 0xFFFFFFFF, warnFg = 0xFF000000, okFg = 0xFF000000, inverseBg = 0xFF000000, inverseFg = 0xFFFFFFFF,
        tiles = List(6) { 0xFF000000 }, onTiles = List(6) { 0xFFFFFFFF }, edge = 0xFF000000,
    )

    val strongDark = dark.copy(
        bg = 0xFF000000, bg2 = 0xFF000000, fg = 0xFFFFFFFF, fg2 = 0xFFD9D9D9, quiet = 0xFFB8B8B8, line = 0xFF949494,
        accent = 0xFF9CC8FF, onAccent = 0xFF000000, hl = 0xFF3A3400, hlFg = 0xFFFFFFFF,
        errBg = 0xFF000000, errFg = 0xFFFFFFFF, accentContainer = 0xFF404040, onAccentContainer = 0xFFFFFFFF,
        warnBg = 0xFF000000, warnFg = 0xFFFFFFFF, okFg = 0xFFFFFFFF, inverseBg = 0xFFFFFFFF, inverseFg = 0xFF000000,
        tiles = List(6) { 0xFFFFFFFF }, onTiles = List(6) { 0xFF000000 }, edge = 0xFFFFFFFF,
    )

    /** System follows the phone and uses dark (not black). */
    fun of(paper: Paper, isSystemDark: Boolean): TokenSet = when (paper) {
        Paper.System -> if (isSystemDark) dark else light
        Paper.Light -> light
        Paper.Cream -> cream
        Paper.Dark -> dark
        Paper.Black -> black
        Paper.Strong -> strong
        Paper.StrongDark -> strongDark
    }

    /** The text/background pairs the design brief §9.2 measured; every one must stay ≥ 4.5:1. */
    fun textPairs(set: TokenSet): List<Pair<Long, Long>> = listOf(
        set.fg to set.bg, set.fg to set.bg2, set.fg2 to set.bg, set.fg2 to set.bg2, set.quiet to set.bg, set.quiet to set.bg2,
        // The held sentence, also of a footnote or a caption. It is never quiet.
        set.fg to set.accentContainer, set.fg2 to set.accentContainer,
        set.accent to set.bg, set.accent to set.bg2, set.onAccent to set.accent,
        set.hlFg to set.hl, set.errFg to set.errBg, set.errFg to set.bg, set.errFg to set.bg2,
        set.onAccentContainer to set.accentContainer, set.warnFg to set.warnBg, set.okFg to set.bg, set.okFg to set.bg2,
        set.inverseFg to set.inverseBg,
    ) + set.onTiles.zip(set.tiles)
}

@Immutable
class LectriceColors(set: TokenSet) {
    val bg = Color(set.bg)
    val bg2 = Color(set.bg2)
    val fg = Color(set.fg)
    val fg2 = Color(set.fg2)
    val quiet = Color(set.quiet)
    val line = Color(set.line)
    val accent = Color(set.accent)
    val onAccent = Color(set.onAccent)
    val hl = Color(set.hl)
    val hlFg = Color(set.hlFg)
    val errBg = Color(set.errBg)
    val errFg = Color(set.errFg)
    val accentContainer = Color(set.accentContainer)
    val onAccentContainer = Color(set.onAccentContainer)
    val warnBg = Color(set.warnBg)
    val warnFg = Color(set.warnFg)
    val okFg = Color(set.okFg)
    val inverseBg = Color(set.inverseBg)
    val inverseFg = Color(set.inverseFg)
    val scrim = Color(set.scrim)
    val tiles = set.tiles.map(::Color)
    val onTiles = set.onTiles.map(::Color)
    val isDark = set.isDark
    val edge = Color(set.edge)
    val figurePaper = Color(set.figurePaper)
    val viewerBackdrop = Color(set.viewerBackdrop)
    val viewerFg = Color(set.viewerFg)
    val viewerControl = Color(set.viewerControl)
    val viewerControlLine = Color(set.viewerControlLine)

    fun tile(hue: Int): Color = tiles[hue.mod(tiles.size)]

    fun onTile(hue: Int): Color = onTiles[hue.mod(onTiles.size)]
}

/** The spacing steps screens lay out with. */
@Immutable
data class LectriceSpace(val xs: Dp = 4.dp, val s: Dp = 8.dp, val m: Dp = 12.dp, val l: Dp = 16.dp, val xl: Dp = 24.dp)

/** The smallest touch target and the three icon sizes. */
@Immutable
data class LectriceSize(val touch: Dp = 48.dp, val iconS: Dp = 16.dp, val icon: Dp = 20.dp, val iconL: Dp = 24.dp)

private val lightColors = LectriceColors(Tokens.light)
private val defaultType = LectriceType()
private val defaultSpace = LectriceSpace()
private val defaultSize = LectriceSize()

val LocalLectriceColors = staticCompositionLocalOf { lightColors }
val LocalLectriceType = staticCompositionLocalOf { defaultType }
val LocalLectriceSpace = staticCompositionLocalOf { defaultSpace }
val LocalLectriceSize = staticCompositionLocalOf { defaultSize }

object LectriceTheme {
    val colors: LectriceColors
        @Composable get() = LocalLectriceColors.current
    val type: LectriceType
        @Composable get() = LocalLectriceType.current
    val space: LectriceSpace
        @Composable get() = LocalLectriceSpace.current
    val size: LectriceSize
        @Composable get() = LocalLectriceSize.current
}

/** Also sets the status/navigation bar icon colours. */
@Composable
fun LectriceTheme(paper: Paper, content: @Composable () -> Unit) {
    val set = Tokens.of(paper, isSystemInDarkTheme())
    val colors = remember(set) { LectriceColors(set) }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect { setSystemBarIconsLight(view, lightIcons = set.isDark) }
    }
    CompositionLocalProvider(
        LocalLectriceColors provides colors,
        LocalLectriceType provides defaultType,
        LocalLectriceSpace provides defaultSpace,
        LocalLectriceSize provides defaultSize,
        LocalReducedMotion provides rememberReducedMotion(),
        LocalContentColor provides colors.fg,
        LocalIndication provides ripple(),
        content = content,
    )
}

private fun setSystemBarIconsLight(view: View, lightIcons: Boolean) {
    val window = view.context.findActivity()?.window ?: return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (lightIcons) 0 else mask, mask)
    } else {
        @Suppress("DEPRECATION")
        val flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR

        @Suppress("DEPRECATION")
        view.systemUiVisibility = if (lightIcons) view.systemUiVisibility and flags.inv() else view.systemUiVisibility or flags
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
