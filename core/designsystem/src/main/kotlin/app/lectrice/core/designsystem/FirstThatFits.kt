package app.lectrice.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.TextStyle

/**
 * The first of the [texts] that has room without breaking a line; the last one is broken where it must be. So what matters less can be left out
 * whole instead of being cut. A text can have lines of its own ("\n").
 */
@Composable
fun FirstThatFits(texts: List<String>, modifier: Modifier = Modifier, style: TextStyle = LectriceTheme.type.body, color: Color = LectriceTheme.colors.fg) {
    Layout(content = { texts.forEach { Text(it, style = style, color = color) } }, modifier) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val chosen = measurables.firstOrNull { it.maxIntrinsicWidth(loose.maxHeight) <= loose.maxWidth } ?: measurables.last()
        val placed = chosen.measure(loose)
        layout(placed.width, placed.height) { placed.place(0, 0) }
    }
}
