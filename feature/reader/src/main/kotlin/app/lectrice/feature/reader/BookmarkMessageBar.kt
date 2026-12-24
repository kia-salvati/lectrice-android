package app.lectrice.feature.reader

import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lectrice.core.designsystem.LectriceTextButton
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.designsystem.Text
import kotlinx.coroutines.delay

/** What the message's buttons do. The Listen view asks to unlock first where that is needed. */
internal class BookmarkMessageHandlers(val onAddNote: () -> Unit, val onUndo: () -> Unit)

/** "Bookmarked · Add a note · Undo", for some seconds. TalkBack hears it from [BookmarkNotice]. */
@Composable
internal fun BookmarkMessageBar(message: BookmarkMessage, handlers: BookmarkMessageHandlers, onFocused: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val c = LectriceTheme.colors
    val shape = RoundedCornerShape(24.dp)
    val text = when (message) {
        is BookmarkMessage.Added -> R.string.bookmark_on
        is BookmarkMessage.NoteSaved -> R.string.note_saved
        is BookmarkMessage.Deleted -> R.string.bookmark_deleted
    }
    // Gone with the focus on it, it wouldn't say that it lost it.
    DisposableEffect(Unit) { onDispose { onFocused(false) } }
    FlowRow(
        modifier.clip(shape).background(c.bg2).border(1.dp, c.line, shape).padding(start = LectriceTheme.space.l, end = LectriceTheme.space.xs).onFocusChanged { onFocused(it.hasFocus) },
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(text), Modifier.padding(top = LectriceTheme.space.m, bottom = LectriceTheme.space.m, end = LectriceTheme.space.xs), style = LectriceTheme.type.label)
        if (message is BookmarkMessage.Added) LectriceTextButton(stringResource(R.string.note_add), handlers.onAddNote, style = LectriceTheme.type.label)
        LectriceTextButton(stringResource(R.string.bookmark_undo), handlers.onUndo, style = LectriceTheme.type.label)
    }
}

/** The message's time stands still while nobody can see it ([isCovered]) or a keyboard is on it, and for as long as Android's "time to take action" asks for more. */
@Composable
internal fun HoldBookmarkMessage(message: BookmarkMessage?, isCovered: Boolean, onHold: (Boolean) -> Unit) {
    val context = LocalContext.current
    var hasExtraTime by remember(message) { mutableStateOf(false) }
    LaunchedEffect(message) {
        if (message == null) return@LaunchedEffect
        val wanted = context.getSystemService(AccessibilityManager::class.java)?.getRecommendedTimeoutMillis(message.durationMs.toInt(), AccessibilityManager.FLAG_CONTENT_CONTROLS) ?: return@LaunchedEffect
        if (wanted <= message.durationMs) return@LaunchedEffect
        hasExtraTime = true
        delay(wanted - message.durationMs)
        hasExtraTime = false
    }
    val hold by rememberUpdatedState(onHold)
    LaunchedEffect(isCovered, hasExtraTime) { hold(isCovered || hasExtraTime) }
}
