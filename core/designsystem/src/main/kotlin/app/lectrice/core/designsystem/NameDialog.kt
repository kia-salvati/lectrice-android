package app.lectrice.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** A pasted text is cut at [maxChars]; a letter too many isn't taken. What was longer from the start can still be made shorter. */
internal fun limited(before: TextFieldValue, typed: TextFieldValue, maxChars: Int): TextFieldValue = when {
    typed.text.length <= maxOf(maxChars, before.text.length) -> typed
    before.text.length < maxChars -> TextFieldValue(typed.text.take(maxChars), TextRange(maxChars))
    else -> before
}

/** Asks for one name. It is selected at first, so typing replaces it. An empty one is refused unless [mayBeEmpty]. */
@Composable
fun NameDialog(
    title: String,
    /** On the button that takes the name. */
    action: String,
    initialName: String,
    maxChars: Int,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
    placeholder: String = "",
    mayBeEmpty: Boolean = false,
    isSaving: Boolean = false,
    /** Why the last try didn't work. */
    problem: String? = null,
    /** Under the field: another way to a name. */
    extra: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val c = LectriceTheme.colors
    val shape = RoundedCornerShape(8.dp)
    var name by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(initialName, TextRange(0, initialName.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val canSave = !isSaving && (mayBeEmpty || name.text.isNotBlank())
    val fieldLabel = stringResource(R.string.designsystem_name)
    LectriceDialog(
        title,
        body = null,
        onDismiss = onDismiss,
        extra = {
            BasicTextField(
                value = name,
                onValueChange = { typed -> name = limited(name, typed, maxChars) },
                modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = fieldLabel },
                textStyle = LectriceTheme.type.body.copy(color = c.fg),
                singleLine = true,
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (canSave) onSave(name.text) }),
                decorationBox = { field ->
                    Box(
                        Modifier.heightIn(min = LectriceTheme.size.touch).background(c.bg, shape).border(1.dp, c.accent, shape).padding(LectriceTheme.space.m),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (name.text.isEmpty()) Text(placeholder, color = c.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        field()
                    }
                },
            )
            problem?.let { Text(it, Modifier.padding(top = LectriceTheme.space.s).semantics { liveRegion = LiveRegionMode.Assertive }, style = LectriceTheme.type.bodyS, color = c.errFg) }
            extra?.invoke(this)
        },
    ) {
        LectriceTextButton(stringResource(R.string.designsystem_cancel), onDismiss)
        LectriceTextButton(action, { onSave(name.text) }, enabled = canSave)
    }
}
