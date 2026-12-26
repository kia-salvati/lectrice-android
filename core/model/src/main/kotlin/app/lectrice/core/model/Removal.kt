package app.lectrice.core.model

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A removed book still inside its undo window (file 21 §3.2). */
data class PendingRemoval(val documentId: String, val title: String, val deleteExports: Boolean)

/**
 * "Remove from library" with undo (file 21): soft remove at once, purge when the undo window ends or when the app goes to the
 * background. Another removal gives all the books in the window the full time again. App-scoped, so the Library and the Storage
 * screen share it.
 */
class RemovalController(
    private val library: LibraryRepository,
    private val playback: PlaybackController,
    private val settings: SettingsStore,
    private val scope: CoroutineScope,
    private val onPurged: (String) -> Unit = {},
) {
    private val pendingState = MutableStateFlow<List<PendingRemoval>>(emptyList())
    private var timer: Job? = null
    /** A purge deletes everything that is removed, so none may run while a book is being removed. */
    private val lane = Mutex()

    /** The books that can still be brought back, in the order they were removed. */
    val pending: StateFlow<List<PendingRemoval>> = pendingState.asStateFlow()

    /** Throws [LectriceError] if the soft remove fails (the row stays). */
    suspend fun remove(documentId: String, title: String, deleteExports: Boolean) = once {
        timer?.cancel()
        try {
            playback.stopFor(documentId)
            library.removeDocument(documentId)
            pendingState.update { it.without(documentId) + PendingRemoval(documentId, title, deleteExports) }
            // It can have come back while the core was busy: a headset's button brings the book that was played last.
            playback.stopFor(documentId)
        } finally {
            if (pendingState.value.isNotEmpty()) startTimer()
        }
    }

    /** Brings all of them back. Throws the first [LectriceError]; the others are back all the same. */
    suspend fun undo() = once {
        val failures = takePending().mapNotNull { removal -> suspendRunCatching { library.restoreDocument(removal.documentId) }.exceptionOrNull() }
        failures.firstOrNull()?.let { throw it }
    }

    /** The import of the same PDF restored it inside the window: it isn't purged. */
    fun restoredByImport(documentId: String) = pendingState.update { it.without(documentId) }

    fun purgeSoon() {
        scope.launch { purgeNow() }
    }

    suspend fun purgeNow() = once {
        val removals = takePending()
        if (removals.isEmpty()) return@once
        suspendRunCatching { library.purgeRemoved(removals.filter { it.deleteExports }.map { it.documentId }) }
        removals.forEach { removal ->
            settings.forgetBook(removal.documentId)
            settings.update { if (it.lastPlayedDocumentId == removal.documentId) it.copy(lastPlayedDocumentId = null) else it }
            onPurged(removal.documentId)
        }
    }

    /** What was begun is finished, also when the screen that asked is left: a book half on its way is known to nobody. */
    private suspend fun once(block: suspend () -> Unit) = lane.withLock { withContext(NonCancellable) { block() } }

    private fun startTimer() {
        timer = scope.launch {
            delay(UNDO_WINDOW_MS)
            // Not in the timer's own job, which taking the books cancels.
            purgeSoon()
        }
    }

    private fun takePending(): List<PendingRemoval> {
        timer?.cancel()
        return pendingState.getAndUpdate { emptyList() }
    }

    private fun List<PendingRemoval>.without(documentId: String) = filter { it.documentId != documentId }

    companion object {
        /** The snackbar's undo window (file 12's rule for a snackbar with an action). */
        const val UNDO_WINDOW_MS = 8_000L
    }
}
