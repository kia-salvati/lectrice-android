package app.lectrice.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

class MenuEntry(val text: String, val icon: ImageVector, val isDestructive: Boolean = false, val onPick: () -> Unit)

/**
 * A few things to do, in a small card at [at] (a place in the window) or at the right end of what it is placed in. Back and a tap
 * beside it close it, and TalkBack stays inside while it is open. [onDismiss] is also called before what was picked runs.
 */
@Composable
fun LectriceMenu(entries: List<MenuEntry>, onDismiss: () -> Unit, at: IntOffset? = null) {
    val c = LectriceTheme.colors
    val shape = RoundedCornerShape(12.dp)
    val density = LocalDensity.current
    Popup(remember(at, density) { MenuPosition(at, density) }, onDismiss, PopupProperties(focusable = true)) {
        Column(
            Modifier
                .width(IntrinsicSize.Max)
                .widthIn(min = MIN_WIDTH)
                .clip(shape)
                .background(c.bg)
                .border(1.dp, c.line, shape)
                .padding(vertical = LectriceTheme.space.xs),
        ) {
            entries.forEach { entry ->
                val color: Color = if (entry.isDestructive) c.errFg else c.fg
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = LectriceTheme.size.touch)
                        .clickable(role = Role.Button) { onDismiss(); entry.onPick() }
                        .padding(horizontal = LectriceTheme.space.l, vertical = LectriceTheme.space.s),
                    horizontalArrangement = Arrangement.spacedBy(LectriceTheme.space.m),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LectriceIcon(entry.icon, null, tint = color, size = LectriceTheme.size.icon)
                    Text(entry.text, style = LectriceTheme.type.body, color = color)
                }
            }
        }
    }
}

/** Under the finger, or above it where there is no room below; never past the window's edges. */
private class MenuPosition(private val at: IntOffset?, private val density: Density) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val gap = with(density) { GAP.roundToPx() }
        val left = at?.let { it.x - popupContentSize.width / 2 } ?: (anchorBounds.right - popupContentSize.width)
        val below = (at?.y ?: (anchorBounds.bottom - gap)) + gap
        val top = if (below + popupContentSize.height + gap <= windowSize.height) below else (at?.y ?: anchorBounds.top) - gap - popupContentSize.height
        fun inside(value: Int, size: Int, room: Int) = value.coerceIn(gap, maxOf(gap, room - size - gap))
        return IntOffset(inside(left, popupContentSize.width, windowSize.width), inside(top, popupContentSize.height, windowSize.height))
    }
}

private val MIN_WIDTH = 200.dp
private val GAP = 8.dp
