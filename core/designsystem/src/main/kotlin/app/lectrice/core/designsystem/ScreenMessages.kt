package app.lectrice.core.designsystem

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lectrice.core.model.AppMessage

/**
 * What a screen and the app's [MessageBar] know of each other: whether the screen has a message of its own ([canSayOwnMessage]), and where messages
 * stand on a screen whose bottom the app's frame doesn't know ([MessagesStandHere]). [seen]: the bar's.
 */
@Stable
class ScreenMessages(private val seen: State<AppMessage?>) {
    private var own by mutableIntStateOf(0)
    private val places = mutableStateListOf<MutableState<PaddingValues?>>()
    private var screen: LayoutCoordinates? = null

    val hasOwn: Boolean get() = own > 0

    /** From the edges of the screen to the message; null: the screen doesn't say. */
    val place: PaddingValues? get() = places.lastOrNull()?.value

    val isBarUsed: Boolean get() = seen.value != null
    internal val isOwnFirst: Boolean get() = seen.value !is AppMessage.Waits

    /** For the box that the whole screen is in. */
    val onScreen: Modifier = Modifier.onPlaced { screen = it }

    internal fun addOwn() {
        own++
    }

    internal fun removeOwn() {
        own--
    }

    internal fun addPlace(place: MutableState<PaddingValues?>) {
        places += place
    }

    internal fun removePlace(place: MutableState<PaddingValues?>) {
        places -= place
    }

    /** Also while the screen slides in: measured from its own edges. */
    internal fun edgesTo(place: LayoutCoordinates, density: Density): PaddingValues? {
        val whole = screen?.takeIf { it.isAttached } ?: return null
        val start = whole.localPositionOf(place, Offset.Zero)
        val end = whole.localPositionOf(place, Offset(place.size.width.toFloat(), place.size.height.toFloat()))
        fun Float.edge() = with(density) { coerceAtLeast(0f).toDp() }
        return PaddingValues.Absolute(start.x.edge(), 0.dp, (whole.size.width - end.x).edge(), (whole.size.height - end.y).edge())
    }
}

/** Null where no frame is around the screen: it says everything itself. */
val LocalScreenMessages = staticCompositionLocalOf<ScreenMessages?> { null }

/** For a screen that draws messages of its own. False: not now, the book that waits for "Go back" goes first. */
@Composable
fun canSayOwnMessage(hasOne: Boolean): Boolean {
    val messages = LocalScreenMessages.current ?: return true
    if (hasOne) {
        DisposableEffect(messages) {
            messages.addOwn()
            onDispose { messages.removeOwn() }
        }
    }
    return messages.isOwnFirst
}

/** The app's messages stand on this line, as wide as it is. Of several the one that came last counts. */
@Composable
fun MessagesStandHere(modifier: Modifier = Modifier) {
    val messages = LocalScreenMessages.current ?: return
    val density = LocalDensity.current
    val place = remember { mutableStateOf<PaddingValues?>(null) }
    DisposableEffect(messages) {
        messages.addPlace(place)
        onDispose { messages.removePlace(place) }
    }
    Spacer(modifier.fillMaxWidth().onGloballyPositioned { place.value = messages.edgesTo(it, density) })
}
