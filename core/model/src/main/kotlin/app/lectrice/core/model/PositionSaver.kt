package app.lectrice.core.model

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Saves the reading place (file 13 §3.2): as soon as a sentence starts, but at most once every [intervalMs] while
 * playing (then the last id is saved), and at once on pause, jumps while paused, book changes and when the app goes to
 * the background. The same place is never written twice in a row.
 */
class PositionSaver(
    private val library: LibraryRepository,
    private val scope: CoroutineScope,
    private val intervalMs: Long = INTERVAL_MS,
) {
    /** The newest place of each book that isn't written yet. Guarded by `synchronized(this)`, like [pacing]. */
    private val pending = linkedMapOf<String, Int>()
    /** A save while playing was made less than [intervalMs] ago: the next one waits for it. */
    private var pacing = false

    /** One write at a time, so an older place can never land after a newer one. Guards [saved]. */
    private val writing = Mutex()
    private var saved: Pair<String, Int>? = null

    /** The current sentence changed while playing. */
    fun playingAt(documentId: String, sentenceId: Int) {
        synchronized(this) {
            pending[documentId] = sentenceId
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
    fun saveNow(documentId: String, sentenceId: Int) {
        synchronized(this) { pending[documentId] = sentenceId }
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
    private fun takePending(): Pair<String, Int>? {
        val (documentId, sentenceId) = pending.entries.firstOrNull() ?: return null
        pending.remove(documentId)
        return documentId to sentenceId
    }

    private suspend fun write() = writing.withLock {
        while (true) {
            val next = takePending() ?: break
            if (next == saved) continue
            try {
                library.savePosition(next.first, next.second)
                saved = next
            } catch (error: LectriceError) {
                // Logged by the repository; retried at the next event (file 13 §3.2).
            }
        }
    }

    companion object {
        const val INTERVAL_MS = 1_000L
    }
}
