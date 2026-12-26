package app.lectrice.feature.reader

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lectrice.core.designsystem.LocalReducedMotion
import app.lectrice.core.designsystem.motionSpring
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * [Find] is the Chapters sheet, opened in its field. [isForListening]: also over the lock screen (file 06 §3.6). [isOfVoice]: it is about
 * the heard book's sound, so a book that is only shown hasn't got it.
 */
internal enum class ReaderSheet(val isForListening: Boolean = false, val isOfVoice: Boolean = false) {
    None(isForListening = true),
    Player(isOfVoice = true),
    Chapters,
    Find,
    Look,
    Speed(isForListening = true, isOfVoice = true),
    Sleep(isForListening = true, isOfVoice = true),
    AudioSource(isOfVoice = true),
}

/** The menu of a held sentence, at a place in the window. */
internal class HeldSentence(val sentenceId: Int, val at: Offset)

/**
 * The reader's screen state: which sheet or figure is open, follow-scroll, the collapsed pill and the Listen view. The values
 * handed in are saved with the screen, so the reader and the Listen view come back after the process was killed.
 */
@Stable
internal class ReaderScreenState(
    sheet: MutableState<ReaderSheet>,
    exportOpen: MutableState<Boolean>,
    listenOpen: MutableState<Boolean>,
    collapsed: MutableState<Boolean>,
    follow: MutableState<Boolean>,
    bannerHidden: MutableState<Boolean>,
    hintShown: MutableState<Boolean>,
    openFigure: MutableState<Int?>,
    openPage: MutableState<Int?>,
    private val scope: CoroutineScope,
    private val reducedMotion: State<Boolean>,
) {
    var sheet by sheet
    var exportOpen by exportOpen
    var listenOpen by listenOpen
        private set
    var collapsed by collapsed
    var follow by follow
    var bannerHidden by bannerHidden
    var hintShown by hintShown

    /** The block id of the figure the viewer shows, if any. */
    var openFigure by openFigure

    /** The PDF page the page viewer shows, if any. */
    var openPage by openPage

    /** A picture or a page is over everything else. */
    val isViewerOpen: Boolean get() = this.openFigure != null || this.openPage != null

    // A restored screen comes back with the Listen view already open, so it starts fully open instead of at the pill.
    val listenProgress = Animatable(if (listenOpen.value) 1f else 0f)

    /** The Listen view has finished opening and hides everything under it. */
    val listenFullyOpen by derivedStateOf { this.listenOpen && listenProgress.value >= 1f }

    /** On the screen is only what a locked phone may offer. A sheet or a viewer left open is more than that. */
    val showsOnlyListening: Boolean get() = listenFullyOpen && sheet.isForListening && !isViewerOpen && held == null

    var origin by mutableStateOf(Offset.Zero)
    var pillBounds by mutableStateOf<Rect?>(null)
    var lastTouchMs by mutableLongStateOf(System.currentTimeMillis())
    var locked by mutableStateOf(false)
    var backFocused by mutableStateOf(false)

    /** A keyboard is on the message about a bookmark. */
    var messageFocused by mutableStateOf(false)
    var held by mutableStateOf<HeldSentence?>(null)

    /** The slow-phone tip's measured height: the text list gets that much extra bottom padding so the tip never covers it. */
    var tipHeight: Dp by mutableStateOf(0.dp)

    /** Of "Listen to …" and the round button, which can stand above each other. */
    var listenButtonHeight: Dp by mutableStateOf(48.dp)

    /** "Listen to …" was pressed, and the book isn't heard yet. */
    var isListenPressed by mutableStateOf(false)

    fun openListen() {
        if (listenOpen) return
        listenOpen = true
        scope.launch {
            listenProgress.snapTo(0f)
            if (reducedMotion.value) listenProgress.snapTo(1f) else listenProgress.animateTo(1f, motionSpring(reducedMotion.value))
        }
    }

    fun closeListen() {
        if (!listenOpen) return
        follow = true
        scope.launch {
            if (reducedMotion.value) listenProgress.snapTo(0f) else listenProgress.animateTo(0f, motionSpring(reducedMotion.value))
            listenOpen = false
            collapsed = false
        }
    }

    /** Leaves the Listen view at once, without its closing animation (the screen is going away). */
    fun dropListen() {
        listenOpen = false
    }

    /** Another book is heard: nothing that belongs to the voice stays open, or comes back with it. */
    fun dropVoice() {
        dropListen()
        if (sheet.isOfVoice) closeSheet()
    }

    /** From the text, a sheet or the note of a missing picture. Closing it leads back to the text, or to the Listen view. */
    fun seePage(pageIndex: Int) {
        closeSheet()
        openFigure = null
        openPage = pageIndex
    }

    fun closeSheet() {
        exportOpen = false
        sheet = ReaderSheet.None
    }
}

@Composable
internal fun rememberReaderScreenState(): ReaderScreenState {
    val sheet = rememberSaveable { mutableStateOf(ReaderSheet.None) }
    val exportOpen = rememberSaveable { mutableStateOf(false) }
    val listenOpen = rememberSaveable { mutableStateOf(false) }
    val collapsed = rememberSaveable { mutableStateOf(false) }
    val follow = rememberSaveable { mutableStateOf(true) }
    val bannerHidden = rememberSaveable { mutableStateOf(false) }
    val hintShown = rememberSaveable { mutableStateOf(false) }
    val openFigure = rememberSaveable { mutableStateOf<Int?>(null) }
    val openPage = rememberSaveable { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    val reducedMotion = rememberUpdatedState(LocalReducedMotion.current)
    return remember { ReaderScreenState(sheet, exportOpen, listenOpen, collapsed, follow, bannerHidden, hintShown, openFigure, openPage, scope, reducedMotion) }
}
