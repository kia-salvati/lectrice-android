package app.lectrice.core.designsystem

import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lectrice.core.model.AppMessage
import app.lectrice.core.model.shortTitle
import app.lectrice.core.model.shownMs
import kotlinx.coroutines.delay

/**
 * The one place for what the app says on any screen. Always there, also without a [message]: so TalkBack says each one once.
 * [onHold]: its time stands still while a finger or the focus is on it, and for as long as Android's "time to take action" asks for more.
 */
@Composable
fun MessageBar(message: AppMessage?, onAction: (AppMessage) -> Unit, onHold: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Box(modifier) {
        Spoken(message?.spoken().orEmpty())
        if (message != null) key(message) { Message(message, onAction, onHold) }
    }
}

@Composable
private fun Message(message: AppMessage, onAction: (AppMessage) -> Unit, onHold: (Boolean) -> Unit) {
    val c = LectriceTheme.colors
    val shape = RoundedCornerShape(24.dp)
    val spoken = message.spoken()
    val button = message.button()
    var isTouched by remember { mutableStateOf(false) }
    var isFocused by remember { mutableStateOf(false) }
    HoldMessage(message, isTouched || isFocused, onHold)
    FlowRow(
        Modifier
            .clip(shape)
            .background(c.bg2)
            .border(1.dp, c.line, shape)
            .padding(start = LectriceTheme.space.l, end = LectriceTheme.space.s)
            .onFocusChanged { isFocused = it.hasFocus }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    isTouched = true
                    do { val event = awaitPointerEvent(PointerEventPass.Initial) } while (event.changes.any { it.pressed })
                    isTouched = false
                }
            },
        // Under the text, the button stands at the right.
        horizontalArrangement = Arrangement.End,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(message.text(), Modifier.padding(top = 14.dp, bottom = 14.dp, end = LectriceTheme.space.s).semantics { contentDescription = spoken }, style = LectriceTheme.type.label)
        if (button != null) {
            val label = message.spokenButton() ?: button
            LectriceTextButton(button, { onAction(message) }, Modifier.semantics { contentDescription = label }, style = LectriceTheme.type.label)
        }
    }
}

@Composable
private fun HoldMessage(message: AppMessage, isUsed: Boolean, onHold: (Boolean) -> Unit) {
    val context = LocalContext.current
    val hasButton = message.button() != null
    var hasExtraTime by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val content = if (hasButton) AccessibilityManager.FLAG_CONTENT_CONTROLS else AccessibilityManager.FLAG_CONTENT_TEXT
        val wanted = context.getSystemService(AccessibilityManager::class.java)?.getRecommendedTimeoutMillis(message.shownMs.toInt(), content) ?: return@LaunchedEffect
        if (wanted <= message.shownMs) return@LaunchedEffect
        hasExtraTime = true
        delay(wanted - message.shownMs)
        hasExtraTime = false
    }
    val hold by rememberUpdatedState(onHold)
    LaunchedEffect(isUsed, hasExtraTime) { hold(isUsed || hasExtraTime) }
    // Gone with the focus or a finger on it, it wouldn't say that it lost them.
    DisposableEffect(Unit) { onDispose { hold(false) } }
}

@Composable
private fun AppMessage.text(): String = when (this) {
    is AppMessage.Waits -> stringResource(R.string.message_waits, isolated(shortTitle(title)), pageLabel)
    is AppMessage.Added -> stringResource(R.string.message_added, isolated(shortTitle(fileName)))
    is AppMessage.AlreadyThere -> stringResource(R.string.message_already_there)
    is AppMessage.SeveralAdded -> pluralStringResource(R.plurals.message_several_added, count, count)
    AppMessage.SentenceLeftOut -> stringResource(R.string.message_sentence_left_out)
    AppMessage.ComputerLost -> stringResource(R.string.message_computer_lost)
    AppMessage.NotAdded -> stringResource(R.string.message_not_added)
    is AppMessage.PlaceNotSaved -> stringResource(if (isStorageFull) R.string.message_place_storage_full else R.string.message_place_not_saved)
    AppMessage.NoChapters -> stringResource(R.string.message_no_chapters)
    is AppMessage.NotOpened -> stringResource(R.string.message_not_opened, isolated(shortTitle(title)))
    is AppMessage.ModelNotLoaded -> stringResource(if (lowMemory) R.string.message_model_no_memory else R.string.message_model_not_loaded, wanted, used)
}

/** With the whole title. */
@Composable
private fun AppMessage.spoken(): String = when (this) {
    is AppMessage.Waits -> stringResource(R.string.message_waits_a11y, isolated(title), pageLabel)
    is AppMessage.Added -> stringResource(R.string.message_added, isolated(fileName))
    is AppMessage.NotOpened -> stringResource(R.string.message_not_opened, isolated(title))
    else -> text()
}

@Composable
private fun AppMessage.button(): String? = when (this) {
    is AppMessage.Waits -> stringResource(R.string.message_go_back)
    is AppMessage.Added, is AppMessage.AlreadyThere -> stringResource(R.string.message_open)
    is AppMessage.SeveralAdded, is AppMessage.Plain -> null
}

/** Null: the same as the button shows. */
@Composable
private fun AppMessage.spokenButton(): String? = when (this) {
    is AppMessage.Waits -> stringResource(R.string.message_go_back_a11y, isolated(title))
    is AppMessage.Added -> stringResource(R.string.message_open_a11y, isolated(fileName))
    else -> null
}
