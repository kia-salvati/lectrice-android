package app.lectrice.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lectrice.core.model.shortTitle

/**
 * For a book that is only looked at: "Listen to …" and, beside it or above it where that doesn't fit, the round button for its chapters
 * and for finding words. [isOnItsWay]: it was pressed, and the book that is heard reads on until this one is ready.
 */
@Composable
fun ListenButton(title: String, isOnItsWay: Boolean, onListen: () -> Unit, onChapters: () -> Unit, modifier: Modifier = Modifier) {
    val c = LectriceTheme.colors
    val spoken = stringResource(R.string.listen_to, isolated(title))
    FlowRow(
        modifier.fillMaxWidth().padding(horizontal = LectriceTheme.space.l),
        horizontalArrangement = Arrangement.spacedBy(LectriceTheme.space.s, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(LectriceTheme.space.s),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        LectriceIconButton(LectriceIcons.Toc, stringResource(R.string.listen_chapters_and_find), onChapters, Modifier.clip(CircleShape).background(c.bg2).border(1.dp, c.line, CircleShape))
        Row(
            Modifier
                .heightIn(min = LectriceTheme.size.touch)
                .clip(CircleShape)
                .background(c.accent)
                .clickable(interactionSource = null, indication = ripple(color = c.onAccent), role = Role.Button, onClick = onListen)
                .semantics { contentDescription = spoken }
                .padding(start = LectriceTheme.space.l, end = LectriceTheme.space.xl, top = LectriceTheme.space.s, bottom = LectriceTheme.space.s),
            horizontalArrangement = Arrangement.spacedBy(LectriceTheme.space.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isOnItsWay) Spinner(size = LectriceTheme.size.iconL, color = c.onAccent) else LectriceIcon(LectriceIcons.PlayArrow, null, tint = c.onAccent)
            // The title comes last, so only the title can be cut off.
            Text(stringResource(R.string.listen_to, isolated(shortTitle(title))), style = LectriceTheme.type.labelL, color = c.onAccent, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
