package app.lectrice

import android.os.SystemClock
import app.lectrice.core.model.AppMessage
import app.lectrice.core.model.AppMessages
import app.lectrice.core.model.BookThatWaits
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.HelperNotice
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.PlaybackNotice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * What the app has to say, wherever the user is ([AppMessages]): it hears the player, the computer helper and the saving of places, draws nothing, and
 * tells the window which message is [seen]. It lives as long as the process: the reading goes on without a window, and a book that waits for
 * "Go back" keeps its text in the memory until somebody forgets it.
 *
 * On the main thread, but [post].
 */
class MessageCenter(
    private val playback: PlaybackController,
    helperNotices: Flow<HelperNotice>,
    /** Why places can't be saved; null while they can. */
    placeProblem: Flow<ErrorName?>,
    /** On the main thread. */
    private val scope: CoroutineScope,
    /** Goes on while the phone sleeps. */
    elapsedMs: () -> Long = SystemClock::elapsedRealtime,
) {
    private val messages = AppMessages(elapsedMs)
    private val mutableSeen = MutableStateFlow<AppMessage?>(null)

    /** Null also while nobody can see it. */
    val seen: StateFlow<AppMessage?> = mutableSeen.asStateFlow()

    /** The one that a message was made for. */
    private var waiting: BookThatWaits? = null
    private var windowsInSight = 0
    private var nextLook: Job? = null

    init {
        scope.launch { playback.waiting.collect(::onWaiting) }
        scope.launch { playback.notices.collect { notice -> change { post(notice.message()) } } }
        scope.launch { helperNotices.collect { notice -> change { post(notice.message()) } } }
        scope.launch {
            placeProblem.collect { problem -> change { if (problem == null) placeIsSaved() else post(AppMessage.PlaceNotSaved(isStorageFull = problem == ErrorName.StorageFull)) } }
        }
    }

    /** From any thread. */
    fun post(message: AppMessage) {
        scope.launch { change { post(message) } }
    }

    /** Nothing more is said of a book that was removed. The player itself forgets one that waits. */
    fun bookIsGone(documentId: String) = change { bookIsGone(documentId) }

    /** The button of [message]. A second press on it does nothing. What "Open" opens is the window's part. */
    fun press(message: AppMessage) {
        if (seen.value != message) return
        // The player can be ahead of the message: by now another book can wait, or this one is removed.
        val leadsBack = message is AppMessage.Waits && playback.waiting.value?.documentId == message.documentId
        // It is taken, so it isn't forgotten.
        waiting = null
        // First: the player's answer can already bring the next message.
        change { pressed() }
        if (leadsBack) playback.goBackToWaiting()
    }

    /** A window is in front, and nothing covers the place of the messages. Each call is taken back by [goesOutOfSight]. */
    fun comesInSight() {
        windowsInSight++
        change { inSight(true) }
    }

    fun goesOutOfSight() {
        windowsInSight--
        change { inSight(windowsInSight > 0) }
    }

    fun hold(isHeld: Boolean) = change { hold(isHeld) }

    fun screenHasOwn(hasOwn: Boolean) = change { screenHasOwn(hasOwn) }

    private fun onWaiting(book: BookThatWaits?) {
        waiting = book
        change { if (book == null) nobodyWaits() else post(AppMessage.Waits(book.documentId, book.title, book.pageLabel)) }
    }

    private fun change(what: AppMessages.() -> Unit) {
        messages.what()
        mutableSeen.value = messages.seen
        nextLook?.cancel()
        nextLook = messages.lookAgainInMs?.let { inMs ->
            scope.launch {
                delay(inMs)
                change { look() }
            }
        }
        if (messages.waits == null) forgetTheOneThatWaited()
    }

    /** Its time is over, so there is no way back any more. */
    private fun forgetTheOneThatWaited() {
        val book = waiting ?: return
        waiting = null
        // Not one that has begun to wait since: it is told of in a moment.
        if (playback.waiting.value == book) playback.forgetWaiting()
    }
}

private fun PlaybackNotice.message(): AppMessage = when (this) {
    PlaybackNotice.SentenceLeftOut -> AppMessage.SentenceLeftOut
    PlaybackNotice.NoChapters -> AppMessage.NoChapters
    is PlaybackNotice.NotOpened -> AppMessage.NotOpened(title)
    is PlaybackNotice.ModelNotLoaded -> AppMessage.ModelNotLoaded(wanted, used, lowMemory)
}

private fun HelperNotice.message(): AppMessage = when (this) {
    HelperNotice.ComputerLost -> AppMessage.ComputerLost
}
