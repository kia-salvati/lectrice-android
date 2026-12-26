package app.lectrice

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.lectrice.core.model.PendingRemoval
import app.lectrice.core.model.PlaybackController
import app.lectrice.feature.reader.ReaderWish
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * The screens that are open, with their view models. They stay when the Activity is made anew for another font size or language, and end when its
 * window is gone for good. After the app's process was ended they come back from what the Activity had [saved]: the same stack, and the book that was
 * heard, paused. [onNewStart]: nothing comes back, somebody starts the app anew.
 */
class OpenScreens(saved: Bundle?, start: () -> Screen, private val playback: PlaybackController, removed: Flow<List<PendingRemoval>>, onNewStart: () -> Unit) : ViewModel() {
    val navigator = Navigator(saved?.getStringArrayList(STACK_KEY)?.let(ScreenCodec::decode).orEmpty().ifEmpty { listOf(start()) })
    val stores = ScreenStores()

    /** The player doesn't have the book yet that was played before the restart. */
    private var isBringingBack = saved?.getBoolean(WAS_PLAYED_KEY) == true

    private var filesToAskAbout = 0

    /** Another app has sent a file, and the question about it isn't there yet. */
    val isAsking: Boolean get() = filesToAskAbout > 0

    init {
        if (saved == null) onNewStart()
        viewModelScope.launch {
            if (isBringingBack) playback.bringBack()
            isBringingBack = false
            navigator.lookIfNoneIsHeard()
        }
        viewModelScope.launch { removed.collect { books -> books.forEach { navigator.closeBook(it.documentId) } } }
    }

    fun save(state: Bundle) {
        state.putStringArrayList(STACK_KEY, ScreenCodec.encode(navigator.stack))
        state.putBoolean(WAS_PLAYED_KEY, isBringingBack || playback.state.value.wasPlayed)
    }

    /**
     * A file from another app. [offer] finds out what it is, which can take its sender a while, and says whether it waits for an answer now: the
     * library asks. An Activity that is made anew meanwhile doesn't lose the file.
     */
    fun ask(offer: suspend () -> Boolean) {
        filesToAskAbout++
        viewModelScope.launch {
            if (offer()) navigator.resetTo(Screen.Library)
            filesToAskAbout--
        }
    }

    /** What the reader of this book is to do now; told once. */
    fun takeWish(documentId: String): ReaderWish? =
        navigator.takeWish(documentId)?.takeUnless { it.isOnlyBack && playback.state.value.documentId != null }?.wish

    override fun onCleared() {
        stores.clear()
        playback.closed()
    }

    private companion object {
        const val STACK_KEY = "lectrice.stack"
        const val WAS_PLAYED_KEY = "lectrice.wasPlayed"
    }
}

/** Those of this Activity's task. In onCreate, after super. */
fun ComponentActivity.openScreens(saved: Bundle?, start: () -> Screen, playback: PlaybackController, removed: Flow<List<PendingRemoval>>, onNewStart: () -> Unit): OpenScreens =
    ViewModelProvider(this, viewModelFactory { initializer { OpenScreens(saved, start, playback, removed, onNewStart) } })[OpenScreens::class]

/** Tells the reader what its book was opened for, before it is drawn: a new one, and also one that has been there all the time. */
@Composable
fun OpenScreens.HandWish(documentId: String, open: (ReaderWish) -> Unit) {
    val wish = navigator.wish
    SideEffect { if (wish != null) takeWish(documentId)?.let(open) }
}
