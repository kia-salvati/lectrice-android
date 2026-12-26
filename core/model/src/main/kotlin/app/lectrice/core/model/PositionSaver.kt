package app.lectrice.core.model

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Where a book was left. [heardAtMs] null: the reader only moved there. */
data class BookPlace(val sentenceId: Int, val heardAtMs: Long?)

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
    /** The newest place of each book, until it is written; one that the phone had no room for stays. All maps are guarded by `synchronized(this)`, like [pacing]. */
    private val unwritten = mutableMapOf<String, BookPlace>()
    /** The books whose place waits to be written, the first one first. */
    private val pending = linkedSetOf<String>()
    private val saved = mutableMapOf<String, BookPlace>()
    /** A save while playing was made less than [intervalMs] ago: the next one waits for it. */
    private var pacing = false

    /** One write at a time, so an older place can never land after a newer one. */
    private val writing = Mutex()

    private val mutableProblem = MutableStateFlow<ErrorName?>(null)
    /** Why the last place wasn't saved: the phone's storage. Null again once one is saved. */
    val problem: StateFlow<ErrorName?> = mutableProblem.asStateFlow()

    /**
     * Where the book was left, whatever [document] says: that can have been read long ago. What is written is asked for again, too: a backup or
     * another cleaning can have moved it.
     */
    suspend fun newest(document: Document): BookPlace? {
        synchronized(this) { unwritten[document.id] }?.let { return it }
        val summary = suspendRunCatching { library.overview(document.id).summary }.getOrNull()
        return if (summary == null) document.lastSentenceId?.let { BookPlace(it, document.listenedAtMs) } else summary.lastSentenceId?.let { BookPlace(it, summary.listenedAtMs) }
    }

    /** A book was opened at the place it was saved with: nothing to write until something changes. */
    @Synchronized
    fun opened(documentId: String, sentenceId: Int, heardAtMs: Long?) {
        if (documentId !in unwritten) saved[documentId] = BookPlace(sentenceId, heardAtMs)
    }

    /** The book is about to be removed. Returns when its last place is written, or can't be; nothing of it is kept. */
    suspend fun leave(documentId: String) {
        write()
        forget(documentId)
    }

    @Synchronized
    private fun forget(documentId: String) {
        unwritten -= documentId
        pending -= documentId
        saved -= documentId
    }

    /** The current sentence changed while playing. */
    fun playingAt(documentId: String, sentenceId: Int, heardAtMs: Long?) {
        synchronized(this) {
            keep(documentId, BookPlace(sentenceId, heardAtMs))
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
        keep(documentId, BookPlace(sentenceId, heardAtMs))
        flush()
    }

    fun flush() {
        if (synchronized(this) { pending.isEmpty() }) return
        scope.launch { write() }
    }

    @Synchronized
    private fun keep(documentId: String, place: BookPlace) {
        unwritten[documentId] = place
        pending += documentId
    }

    /** False ends the pacing: the next sentence is saved at once. */
    @Synchronized
    private fun keepPacing(): Boolean = pending.isNotEmpty().also { pacing = it }

    @Synchronized
    private fun takePending(): Pair<String, BookPlace>? {
        while (true) {
            val documentId = pending.firstOrNull() ?: return null
            pending -= documentId
            // The same place can have been told again while it was written.
            val place = unwritten[documentId] ?: continue
            if (place != saved[documentId]) return documentId to place
            unwritten -= documentId
        }
    }

    @Synchronized
    private fun onWritten(documentId: String, place: BookPlace) {
        saved[documentId] = place
        dropUnwritten(documentId, place)
    }

    /** A newer one stays. */
    @Synchronized
    private fun dropUnwritten(documentId: String, place: BookPlace) {
        if (unwritten[documentId] == place) unwritten -= documentId
    }

    private suspend fun write() = writing.withLock {
        while (true) {
            val (documentId, place) = takePending() ?: break
            try {
                library.savePosition(documentId, place.sentenceId, listened = place.heardAtMs != null)
                onWritten(documentId, place)
                mutableProblem.value = null
            } catch (error: LectriceError) {
                // Logged by the repository; retried at the next event (file 13 §3.2).
                if (error.name == ErrorName.StorageFull || error.name == ErrorName.StorageFailed) mutableProblem.value = error.name else dropUnwritten(documentId, place)
            }
        }
    }

    companion object {
        const val INTERVAL_MS = 1_000L
    }
}
