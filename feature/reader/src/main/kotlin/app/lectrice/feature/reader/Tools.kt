package app.lectrice.feature.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.designsystem.Text

/**
 * One small button of a [ToolRow]: its caption, what TalkBack says, and the icon (or "1×") shown above or beside it. [state] is what
 * TalkBack says about one that switches something, and [isOn] that it is on.
 */
internal class Tool(val caption: String, val contentDescription: String, val onClick: () -> Unit, val state: String? = null, val isOn: Boolean = false, val top: @Composable () -> Unit)

/**
 * Up to four small buttons side by side, in the Listen view and in the player sheet. Where a caption doesn't fit its share of the
 * width (large letters): a grid of two columns with the icon beside the caption.
 */
@Composable
internal fun ToolRow(tools: List<Tool>, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val style = LectriceTheme.type.caption
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val share = constraints.maxWidth / tools.size
        val isTooNarrow = tools.any { measurer.measure(it.caption, style, maxLines = 1).size.width > share }
        if (LocalDensity.current.fontScale < TALL_FONT_SCALE && !isTooNarrow) {
            Row(Modifier.fillMaxWidth()) { tools.forEach { ToolButton(it) } }
            return@BoxWithConstraints
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TOOL_GRID_GAP)) {
            tools.chunked(TOOL_GRID_COLUMNS).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(TOOL_GRID_GAP)) { pair.forEach { ToolCell(it) } }
            }
        }
    }
}

private fun Modifier.toolSemantics(tool: Tool): Modifier = semantics(mergeDescendants = true) {
    contentDescription = tool.contentDescription
    tool.state?.let { stateDescription = it }
}

@Composable
private fun RowScope.ToolButton(tool: Tool) {
    val c = LectriceTheme.colors
    Column(
        Modifier
            .weight(1f)
            .heightIn(min = TOOL_SIZE)
            .clip(RoundedCornerShape(12.dp))
            .clickable(interactionSource = null, indication = ripple(), role = Role.Button, onClick = tool.onClick)
            .toolSemantics(tool),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(LectriceTheme.space.xs, Alignment.CenterVertically),
    ) {
        tool.top()
        Text(tool.caption, style = LectriceTheme.type.caption, color = if (tool.isOn) c.accent else c.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A grid cell of the 2 × 2 tools layout: equal width, min 48 dp high, icon left of the caption. */
@Composable
private fun RowScope.ToolCell(tool: Tool) {
    val c = LectriceTheme.colors
    Row(
        Modifier
            .weight(1f)
            .heightIn(min = TOOL_CELL_MIN_HEIGHT)
            .clip(RoundedCornerShape(12.dp))
            .clickable(interactionSource = null, indication = ripple(), role = Role.Button, onClick = tool.onClick)
            .toolSemantics(tool)
            .padding(horizontal = LectriceTheme.space.s),
        horizontalArrangement = Arrangement.spacedBy(LectriceTheme.space.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tool.top()
        Text(tool.caption, style = LectriceTheme.type.caption, color = if (tool.isOn) c.accent else c.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private const val TOOL_GRID_COLUMNS = 2
private val TOOL_SIZE = 64.dp
private val TOOL_CELL_MIN_HEIGHT = 48.dp
private val TOOL_GRID_GAP = 8.dp
