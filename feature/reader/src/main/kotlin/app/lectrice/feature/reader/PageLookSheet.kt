package app.lectrice.feature.reader

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import app.lectrice.core.designsystem.BottomSheet
import app.lectrice.core.designsystem.PageLookControls
import app.lectrice.core.designsystem.SheetBottomSpacer
import app.lectrice.core.designsystem.SheetDetent
import app.lectrice.core.designsystem.SheetHeader

/** "The page". The text above it isn't darkened: it shows what each press does. */
@Composable
internal fun PageLookSheet(state: ReaderUiState, actions: ReaderActions, onDismiss: () -> Unit) {
    val title = stringResource(R.string.sheet_page_look)
    BottomSheet(onDismiss, contentDescription = title, fullHeight = true, halfDetent = true, halfHeight = ::lookHeight, initialDetent = SheetDetent.Half, darkensPage = false) {
        SheetHeader(title)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            PageLookControls(state.textSize, state.look, state.isScreenKeptOn, actions)
            SheetBottomSpacer()
        }
    }
}

/** The line that is read stands in the upper third. On a phone on its side there is no room for both, and the sheet can be pulled down. */
internal fun lookHeight(room: Dp): Dp = (room * SHARE).coerceAtLeast(MIN_HEIGHT)

private const val SHARE = 0.56f
private val MIN_HEIGHT = 240.dp
