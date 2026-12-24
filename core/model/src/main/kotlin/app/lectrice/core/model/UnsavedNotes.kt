package app.lectrice.core.model

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.io.IOException

/** A note that the core refused, or whose reader went away before it was saved. */
class UnsavedNote(
    val documentId: String,
    val sentenceId: Int,
    val text: String,
    /** The note that the core had there. Another one by now came from somewhere else, and only the reader can choose. */
    val base: String?,
)

/** Where they outlive the app. Off the main thread. */
interface UnsavedNotesFile {
    /** What was written last; nothing when there is nothing to read. */
    fun read(): List<UnsavedNote>

    /** All of them, in the place of those before. Throws [IOException]. */
    fun write(notes: List<UnsavedNote>)
}

/**
 * Notes that aren't saved yet stay here until they are, or until their bookmark or book is removed: over the end of the reader and of
 * the app. A book that is open takes care of its own; [retry] tries the others. Thread-safe.
 */
class UnsavedNotes(
    private val repository: BookmarkRepository,
    private val file: UnsavedNotesFile,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    /** A reader went away, and the note it left was refused. */
    private val onLeftUnsaved: () -> Unit,
) {
    private val notes = linkedMapOf<Pair<String, Int>, UnsavedNote>()
    private val openBooks = mutableSetOf<String>()

    /** Book → what its last reader still has to write. */
    private val finishing = mutableMapOf<String, Job>()
    private val reading = scope.launch(io) {
        val earlier = file.read()
        synchronized(notes) { earlier.forEach { notes.putIfAbsent(it.key, it) } }
    }
    private val changes = Channel<Unit>(Channel.CONFLATED)
    private var retrying: Job? = null

    init {
        scope.launch(io) {
            reading.join()
            for (change in changes) {
                try {
                    file.write(all())
                } catch (_: IOException) {
                    // They are still in memory, and the next change tries again.
                }
            }
        }
    }

    private val UnsavedNote.key get() = documentId to sentenceId

    private fun all(): List<UnsavedNote> = synchronized(notes) { notes.values.toList() }

    /** A reader opens the book. Comes back when the last one's changes have arrived and its notes are known. */
    suspend fun openBook(documentId: String) {
        val last = synchronized(notes) {
            openBooks += documentId
            finishing[documentId]
        }
        last?.join()
        reading.join()
    }

    /** Its reader is gone; [changes] ends when everything it asked for has reached the core. */
    fun closeBook(documentId: String, changes: Job) {
        synchronized(notes) {
            openBooks -= documentId
            finishing[documentId] = changes
        }
        changes.invokeOnCompletion { synchronized(notes) { finishing.remove(documentId, changes) } }
    }

    /** The last note of a reader that is gone. The answer is null when it is saved. */
    fun watch(saving: Deferred<ErrorName?>) {
        scope.launch { if (saving.await() != null) onLeftUnsaved() }
    }

    fun of(documentId: String): List<UnsavedNote> = all().filter { it.documentId == documentId }

    fun at(documentId: String, sentenceId: Int): UnsavedNote? = synchronized(notes) { notes[documentId to sentenceId] }

    fun keep(note: UnsavedNote) {
        synchronized(notes) { notes[note.key] = note }
        changes.trySend(Unit)
    }

    /** A note of this sentence is saved, or its bookmark was removed. */
    fun settled(documentId: String, sentenceId: Int) {
        if (synchronized(notes) { notes.remove(documentId to sentenceId) } != null) changes.trySend(Unit)
    }

    /** The app came to the front, or the library is shown: there may be room by now. */
    fun retry() = synchronized(notes) {
        if (retrying?.isActive == true) return@synchronized
        retrying = scope.launch {
            reading.join()
            all().filterNot { isBusy(it.documentId) }.forEach { trySaving(it) }
        }
    }

    private fun isBusy(documentId: String) = synchronized(notes) { documentId in openBooks || documentId in finishing }

    private suspend fun trySaving(note: UnsavedNote) {
        try {
            val here = repository.bookmarks(note.documentId).firstOrNull { it.sentenceId == note.sentenceId }?.note
            if (here != note.base && here != note.text) return
            if (here != note.text) repository.setNote(note.documentId, note.sentenceId, note.text)
        } catch (error: LectriceError) {
            // Without its book there is nothing it could belong to.
            if (error.name != ErrorName.DocumentNotFound) return
        }
        // A reader that was opened meanwhile may have written on.
        if (at(note.documentId, note.sentenceId) === note) settled(note.documentId, note.sentenceId)
    }
}
