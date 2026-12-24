package app.lectrice.feature.reader

import app.lectrice.core.model.BookmarkRepository
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.NoteText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/**
 * Notes whose reader went away before they were saved: a file from another app was opened while one was being written. They are
 * saved without it. One that can't be saved waits for its book to be opened again, as long as the app runs.
 */
class LeftNotes(private val repository: BookmarkRepository, private val scope: CoroutineScope, private val onNotSaved: () -> Unit) {
    class Left(val draft: NoteDraft, val problem: ErrorName)

    /** Book → its last one. There is one sheet at a time, and it takes over what was left. */
    private val saving = mutableMapOf<String, Deferred<Left?>>()

    @Synchronized
    fun save(documentId: String, draft: NoteDraft) {
        saving[documentId] = scope.async { trySaving(documentId, draft) }
    }

    /** Null: nothing was left, or it is saved by now. */
    suspend fun take(documentId: String): Left? = taken(documentId)?.await()

    @Synchronized
    private fun taken(documentId: String) = saving.remove(documentId)

    private suspend fun trySaving(documentId: String, draft: NoteDraft): Left? = try {
        repository.setBookmark(documentId, draft.sentenceId, NoteText.toKeep(draft.text))
        null
    } catch (error: LectriceError) {
        // Its book was removed meanwhile.
        if (error.name == ErrorName.DocumentNotFound) null else Left(draft, error.name).also { onNotSaved() }
    }
}
