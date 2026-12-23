package app.lectrice.feature.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.designsystem.Text

/** One small button of a [ToolRow]: its caption, what TalkBack says, and the icon (or "1×") shown above or beside it. */
internal class Tool(val caption: String, val contentDescription: String, val onClick: () -> Unit, val top: @Composable () -> Unit)

/**
 * Up to four small buttons side by side, in the Listen view and in the player sheet. At 200 % font their captions don't fit
 * on any phone width: a grid of two columns with the icon beside the caption.
 */
@Composable
internal fun ToolRow(tools: List<Tool>, modifier: Modifier = Modifier) {
    if (LocalDensity.current.fontScale < TALL_FONT_SCALE) {
        Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) { tools.forEach { ToolButton(it) } }
        return
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TOOL_GRID_GAP)) {
        tools.chunked(TOOL_GRID_COLUMNS).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(TOOL_GRID_GAP)) { pair.forEach { ToolCell(it) } }
        }
    }
}

@Composable
private fun ToolButton(tool: Tool) {
    val c = LectriceTheme.colors
    Column(
        Modifier
            .width(TOOL_SIZE)
            .heightIn(min = TOOL_SIZE)
            .clip(RoundedCornerShape(12.dp))
            .clickable(interactionSource = null, indication = ripple(), role = Role.Button, onClick = tool.onClick)
            .semantics(mergeDescendants = true) { contentDescription = tool.contentDescription },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(LectriceTheme.space.xs, Alignment.CenterVertically),
    ) {
        tool.top()
        Text(tool.caption, style = LectriceTheme.type.caption, color = c.fg2, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
            .semantics(mergeDescendants = true) { contentDescription = tool.contentDescription }
            .padding(horizontal = LectriceTheme.space.s),
        horizontalArrangement = Arrangement.spacedBy(LectriceTheme.space.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tool.top()
        Text(tool.caption, style = LectriceTheme.type.caption, color = c.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private const val TOOL_GRID_COLUMNS = 2
private val TOOL_SIZE = 64.dp
private val TOOL_CELL_MIN_HEIGHT = 48.dp
private val TOOL_GRID_GAP = 8.dp
