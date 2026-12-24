package app.lectrice.core.model

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Saves the reading place (file 13 §3.2): as soon as a sentence starts, but at most once every [intervalMs] while
 * playing (then the last id is saved), and at once on pause, jumps while paused, book changes and when the app goes to
 * the background. The same place is written again only when it was heard again since: the core stamps it with the time of
 * the write.
 */
class PositionSaver(
    private val library: LibraryRepository,
    private val scope: CoroutineScope,
    private val intervalMs: Long = INTERVAL_MS,
) {
    /** [heardAtMs] null: the reader only moved there. */
    private data class Place(val sentenceId: Int, val heardAtMs: Long?)

    /** The newest place of each book that isn't written yet. Guarded by `synchronized(this)`, like [pacing]. */
    private val pending = linkedMapOf<String, Place>()
    /** A save while playing was made less than [intervalMs] ago: the next one waits for it. */
    private var pacing = false

    /** One write at a time, so an older place can never land after a newer one. Guards [saved]. */
    private val writing = Mutex()
    private val saved = mutableMapOf<String, Place>()

    private val mutableProblem = MutableStateFlow<ErrorName?>(null)
    /** Why the last place wasn't saved: the phone's storage. Null again once one is saved. */
    val problem: StateFlow<ErrorName?> = mutableProblem.asStateFlow()

    /** A book was opened at the place it was saved with: nothing to write until something changes. */
    fun opened(documentId: String, sentenceId: Int, heardAtMs: Long?) {
        scope.launch { writing.withLock { saved[documentId] = Place(sentenceId, heardAtMs) } }
    }

    /** The current sentence changed while playing. */
    fun playingAt(documentId: String, sentenceId: Int, heardAtMs: Long?) {
        synchronized(this) {
            pending[documentId] = Place(sentenceId, heardAtMs)
            if (pacing) return
            pacing = true
        }
        scope.launch {
            do {
                write()
                delay(intervalMs)
            } while (keepPacing())
        }
    }

    /** Save now (pause, stop, a jump while paused, another book, background). */
    fun saveNow(documentId: String, sentenceId: Int, heardAtMs: Long?) {
        synchronized(this) { pending[documentId] = Place(sentenceId, heardAtMs) }
        flush()
    }

    fun flush() {
        if (synchronized(this) { pending.isEmpty() }) return
        scope.launch { write() }
    }

    /** False ends the pacing: the next sentence is saved at once. */
    @Synchronized
    private fun keepPacing(): Boolean = pending.isNotEmpty().also { pacing = it }

    @Synchronized
    private fun takePending(): Pair<String, Place>? {
        val (documentId, place) = pending.entries.firstOrNull() ?: return null
        pending.remove(documentId)
        return documentId to place
    }

    private suspend fun write() = writing.withLock {
        while (true) {
            val (documentId, place) = takePending() ?: break
            if (place == saved[documentId]) continue
            try {
                library.savePosition(documentId, place.sentenceId, listened = place.heardAtMs != null)
                saved[documentId] = place
                mutableProblem.value = null
            } catch (error: LectriceError) {
                // Logged by the repository; retried at the next event (file 13 §3.2).
                if (error.name == ErrorName.StorageFull || error.name == ErrorName.StorageFailed) mutableProblem.value = error.name
            }
        }
    }

    companion object {
        const val INTERVAL_MS = 1_000L
    }
}
