package app.lectrice

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.lectrice.core.model.AppMessage
import app.lectrice.core.model.ImportOutcome
import app.lectrice.core.model.ImportQueue
import app.lectrice.core.model.IncomingFiles
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.RemovalController
import app.lectrice.feature.reader.ReaderWish
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * What becomes of a PDF once it is added, wherever the user is by then: its book opens by itself, or a message tells of it. It lives as long as the
 * process, because an import goes on when the library is left, and also without a window.
 *
 * On the main thread.
 */
class ImportedBooks(
    private val imports: ImportQueue,
    private val incoming: IncomingFiles,
    private val removal: RemovalController,
    private val playback: PlaybackController,
    private val messages: MessageCenter,
    /** On the main thread. */
    private val scope: CoroutineScope,
) {
    /** [isInUse]: something covers the screen, somebody types or follows the voice. Nobody is taken away from that. */
    private class Window(val navigator: Navigator, val isInUse: () -> Boolean)

    private class Reader(val documentId: String, val readNameAgain: () -> Unit, val readAgain: suspend () -> Unit)

    /** The one in front. */
    private var window: Window? = null

    /** They were ready while the app wasn't in front. */
    private val unseen = mutableListOf<ImportOutcome.Imported>()
    private val readers = mutableListOf<Reader>()

    init {
        scope.launch { imports.results.collect(::onEnded) }
        scope.launch { removal.pending.collect { books -> books.forEach { onRemoved(it.documentId) } } }
    }

    private suspend fun onEnded(outcome: ImportOutcome) {
        when (outcome) {
            is ImportOutcome.Imported -> onAdded(outcome)
            is ImportOutcome.Failed -> onFailed()
            ImportOutcome.Cancelled -> Unit
        }
    }

    /** The library itself says why, and a notification tells of it while nobody sees the app. */
    private fun onFailed() {
        val screen = window?.navigator?.top ?: return
        if (screen != Screen.Library) messages.post(AppMessage.NotAdded)
    }

    private suspend fun onAdded(book: ImportOutcome.Imported) {
        val documentId = book.result.summary.id
        // First: one that is removed is forgotten soon, and its reader is closed.
        removal.restoredByImport(documentId)
        readAgain(documentId)
        unseen += book
        window?.let(::tellIn)
    }

    /** What is said of it would lead to a book that isn't there. */
    private fun onRemoved(documentId: String) {
        unseen.removeAll { it.result.summary.id == documentId }
        messages.bookIsGone(documentId)
    }

    /** Adding a PDF again can repair its book or clean it anew. In a job of its own: a reader that is left meanwhile ends only that. */
    private suspend fun readAgain(documentId: String) {
        val reader = readers.lastOrNull { it.documentId == documentId }
        if (reader == null) playback.readAgain(documentId) else scope.launch { reader.readAgain() }.join()
    }

    /** Also when another page is above their reader. */
    val shownBooks: Set<String> get() = readers.mapTo(mutableSetOf()) { it.documentId }

    /** Until the answer is closed, a reader shows this book. [readAgain] gives the new text to the player as well, because both name a sentence by its number. */
    fun isShown(documentId: String, readNameAgain: () -> Unit, readAgain: suspend () -> Unit): AutoCloseable {
        val reader = Reader(documentId, readNameAgain, readAgain)
        readers += reader
        return AutoCloseable { readers -= reader }
    }

    /** A restored backup can have given any book another name. From any thread. */
    fun readNamesAgain() {
        scope.launch { readers.forEach { it.readNameAgain() } }
    }

    /** A new start of the app: what was added since the last window was closed is just there. */
    fun startAnew() = unseen.clear()

    private fun tellIn(window: Window) {
        val books = unseen.toList()
        unseen.clear()
        val book = books.singleOrNull()
        if (book != null && opensByItself(book, window)) {
            window.navigator.showBook(book.result.summary.id, ReaderWish.Look)
        } else {
            books.forEach { messages.post(it.message()) }
        }
    }

    private fun opensByItself(book: ImportOutcome.Imported, window: Window): Boolean {
        val isAnotherComing = imports.jobs.value.isNotEmpty() || incoming.waiting.value.isNotEmpty()
        if (!book.wasAlone || isAnotherComing || window.isInUse()) return false
        return book.fromAnotherApp || (window.navigator.top == Screen.Library && !isListenedTo())
    }

    /** Or will be in a moment. */
    private fun isListenedTo(): Boolean = playback.state.value.let { it.isListenedTo || it.onItsWay?.plays == true }

    /** The window with these screens is where they open, while it is in front. */
    @Composable
    fun OpenIn(navigator: Navigator, isInUse: () -> Boolean) {
        val isInUseNow by rememberUpdatedState(isInUse)
        LifecycleResumeEffect(navigator) {
            val inFront = Window(navigator) { isInUseNow() }
            window = inFront
            tellIn(inFront)
            onPauseOrDispose { if (window === inFront) window = null }
        }
    }
}

private fun ImportOutcome.Imported.message(): AppMessage =
    if (result.alreadyInLibrary) AppMessage.AlreadyThere(result.summary.id) else AppMessage.Added(result.summary.id, result.summary.sourceFileName)
