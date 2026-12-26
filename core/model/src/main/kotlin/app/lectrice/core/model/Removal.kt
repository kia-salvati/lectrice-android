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

/** A removed book that isn't deleted yet (file 21 §3.2). [canComeBack]: it is still inside its undo window. */
data class PendingRemoval(val documentId: String, val title: String, val deleteExports: Boolean, val canComeBack: Boolean = true)

/**
 * "Remove from library" (file 21): soft remove at once, purge when the undo window ends or when the app goes to the background.
 * Another removal with undo gives all the books in the window the full time again. App-scoped, so the Library and the Storage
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

    /** In the order they were removed. */
    val pending: StateFlow<List<PendingRemoval>> = pendingState.asStateFlow()

    /** With undo. Throws [LectriceError] if the soft remove fails (the row stays). */
    suspend fun remove(documentId: String, title: String, deleteExports: Boolean) = once {
        timer?.cancel()
        try {
            hide(PendingRemoval(documentId, title, deleteExports))
        } finally {
            if (pendingState.value.isNotEmpty()) startTimer()
        }
    }

    /**
     * Without undo; its exported audiobooks stay. Throws as [remove]. It is deleted at once, but the core deletes all removed books together: as long
     * as another one can come back, it waits with that one.
     */
    suspend fun removeForGood(documentId: String, title: String) = once {
        hide(PendingRemoval(documentId, title, deleteExports = false, canComeBack = false))
        purgeUnlessOneCanComeBack()
    }

    /** Brings back all that can come back. Throws the first [LectriceError]; the others are back all the same. */
    suspend fun undo() = once {
        val (back, gone) = pendingState.value.partition { it.canComeBack }
        timer?.cancel()
        pendingState.value = gone
        val failures = back.mapNotNull { removal -> suspendRunCatching { library.restoreDocument(removal.documentId) }.exceptionOrNull() }
        purgeUnlessOneCanComeBack()
        failures.firstOrNull()?.let { throw it }
    }

    /** The import of the same PDF restored it inside the window: it isn't purged. */
    fun restoredByImport(documentId: String) = pendingState.update { it.without(documentId) }

    fun purgeSoon() {
        scope.launch { purgeNow() }
    }

    suspend fun purgeNow() = once { purge() }

    private suspend fun hide(removal: PendingRemoval) {
        playback.stopFor(removal.documentId)
        library.removeDocument(removal.documentId)
        pendingState.update { it.without(removal.documentId) + removal }
        // It can have come back while the core was busy: a headset's button brings the book that was played last.
        playback.stopFor(removal.documentId)
    }

    private suspend fun purgeUnlessOneCanComeBack() {
        if (pendingState.value.none { it.canComeBack }) purge()
    }

    private suspend fun purge() {
        timer?.cancel()
        val removals = pendingState.getAndUpdate { emptyList() }
        if (removals.isEmpty()) return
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
            // Not in the timer's own job, which the purge cancels.
            purgeSoon()
        }
    }

    private fun List<PendingRemoval>.without(documentId: String) = filter { it.documentId != documentId }

    companion object {
        /** The snackbar's undo window (file 12's rule for a snackbar with an action). */
        const val UNDO_WINDOW_MS = 8_000L
    }
}
