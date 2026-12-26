package app.lectrice.feature.reader

import app.lectrice.core.model.Bookmark
import app.lectrice.core.model.BookmarkRepository
import app.lectrice.core.model.BookmarkState
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.UnsavedNote
import app.lectrice.core.model.UnsavedNotes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What just happened to a bookmark, for TalkBack. */
enum class BookmarkNotice { Added, Deleted, Restored, NoteSaved, NoteRestored }

/**
 * One book's bookmarks, with the page's rules (`frontend/src/hooks/useBookmarks.ts`): a change shows at once and is taken back if
 * the core refuses it, and one that was deleted in the list can be brought back, with its note, for [UNDO_MS]. A note that is refused
 * goes to [unsaved] and stays there until it is saved. [scope] outlives the reader, so what was asked for is still done ([close]).
 */
internal class BookmarkKeeper(
    private val documentId: String,
    private val repository: BookmarkRepository,
    private val unsaved: UnsavedNotes,
    private val scope: CoroutineScope,
    private val onNotice: (BookmarkNotice) -> Unit,
    private val onProblem: (ReaderMessage) -> Unit,
) {
    /** [items] in the order of the book. [deleted] is the last one that was deleted in the list, while it can be brought back. */
    data class Kept(val items: List<Bookmark> = emptyList(), val deleted: Bookmark? = null) {
        fun at(sentenceId: Int): Bookmark? = items.firstOrNull { it.sentenceId == sentenceId }
    }

    private val state = MutableStateFlow(Kept())
    val kept: StateFlow<Kept> = state.asStateFlow()

    private val taken = MutableStateFlow(0)

    /** Goes up when the core has taken a change. */
    val changes: StateFlow<Int> = taken.asStateFlow()

    /** One after the other, so a slow change can't arrive after a newer one. */
    private val lane = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private var undoWindow: Job? = null

    /** Sentence → its newest change. The answer to an older one says nothing about how it is now. */
    private val newest = mutableMapOf<Int, Int>()

    /** False: what the core has isn't known, or not any more. Whoever wants to change something reads it first ([awaitLoaded]). */
    var isLoaded = false
        private set

    private val work = scope.launch {
        unsaved.openBook(documentId)
        load()
        for (change in lane) change()
    }

    /** The reader is gone. What it asked for is still done. */
    fun close() {
        lane.close()
        unsaved.closeBook(documentId, work)
    }

    /** Reads them again if that didn't work before. False: it still doesn't, which was told. */
    suspend fun awaitLoaded(): Boolean {
        if (isLoaded) return true
        val answer = CompletableDeferred<Boolean>()
        lane.trySend { answer.complete(isLoaded || load()) }
        return answer.await()
    }

    /** The core may have moved them, because the book has another text. The answer: how they were until now. */
    suspend fun readAgain(): List<Bookmark> {
        val before = CompletableDeferred<List<Bookmark>>()
        val isTaken = lane.trySend {
            val items = state.value.items
            isLoaded = false
            load()
            before.complete(items)
        }.isSuccess
        return if (isTaken) before.await() else state.value.items
    }

    fun stateAt(sentenceId: Int): BookmarkState = BookmarkState.of(state.value.at(sentenceId))

    /** Before it is saved, for the case that the app ends meanwhile. */
    fun keepUnsaved(sentenceId: Int, note: String) = unsaved.keep(UnsavedNote(documentId, sentenceId, note, base = state.value.at(sentenceId)?.note))

    /** A note of this sentence that isn't saved yet. */
    fun unsavedAt(sentenceId: Int): UnsavedNote? = unsaved.at(documentId, sentenceId)

    fun allUnsaved(): List<UnsavedNote> = unsaved.of(documentId)

    /** Marks the sentence; a note that the core has there stays. False: it couldn't be saved, and that was told. */
    fun add(sentenceId: Int): Deferred<Boolean> {
        onNotice(BookmarkNotice.Added)
        return tell(mark(sentenceId))
    }

    private fun mark(sentenceId: Int): Deferred<ErrorName?> {
        val bookmark = state.value.at(sentenceId) ?: Bookmark(sentenceId, createdAtEpochS = 0, note = null)
        return change(bookmark) { repository.addBookmark(documentId, sentenceId) }
    }

    /** Null: no note. The answer is null too, or why it wasn't saved, which is the caller's to tell. */
    fun setNote(sentenceId: Int, note: String?): Deferred<ErrorName?> {
        val bookmark = state.value.at(sentenceId)?.copy(note = note) ?: Bookmark(sentenceId, createdAtEpochS = 0, note = note)
        return change(bookmark) { repository.setNote(documentId, sentenceId, note) }
    }

    /** With its note. The answer is as that of [setNote]. */
    fun bringBack(bookmark: Bookmark): Deferred<ErrorName?> {
        if (state.value.deleted?.sentenceId == bookmark.sentenceId) dropDeleted()
        onNotice(BookmarkNotice.Restored)
        return if (bookmark.note == null) mark(bookmark.sentenceId) else setNote(bookmark.sentenceId, bookmark.note)
    }

    fun remove(sentenceId: Int) {
        unsaved.settled(documentId, sentenceId)
        val bookmark = state.value.at(sentenceId) ?: return
        state.update { it.copy(items = it.items - bookmark) }
        newest.merge(sentenceId, 1, Int::plus)
        onNotice(BookmarkNotice.Deleted)
        tell(send { repository.deleteBookmark(documentId, sentenceId) })
    }

    fun removeInList(sentenceId: Int) {
        val bookmark = state.value.at(sentenceId) ?: return
        remove(sentenceId)
        offerInList(bookmark)
    }

    /** Its line offers it back, for as long as any other that was just deleted. */
    fun offerInList(bookmark: Bookmark) {
        undoWindow?.cancel()
        state.update { it.copy(deleted = bookmark) }
        undoWindow = scope.launch {
            delay(UNDO_MS)
            state.update { it.copy(deleted = null) }
        }
    }

    fun dropDeleted() {
        undoWindow?.cancel()
        state.update { it.copy(deleted = null) }
    }

    /** Shows [bookmark] at once, and then what the core has made of it. */
    private fun change(bookmark: Bookmark, save: suspend () -> Bookmark): Deferred<ErrorName?> {
        val sentenceId = bookmark.sentenceId
        val before = state.value.at(sentenceId)?.note
        state.update { it.copy(items = it.items.with(bookmark)) }
        val change = newest.merge(sentenceId, 1, Int::plus)
        val keepNote = {
            val note = bookmark.note
            if (note != null && newest[sentenceId] == change) unsaved.keep(UnsavedNote(documentId, sentenceId, note, base = if (isLoaded) state.value.at(sentenceId)?.note else before))
        }
        return send(onRefused = keepNote) {
            val kept = save()
            if (newest[sentenceId] == change) {
                state.update { it.copy(items = it.items.with(kept)) }
                unsaved.settled(documentId, sentenceId)
            }
        }
    }

    private fun send(onRefused: () -> Unit = {}, change: suspend () -> Unit): Deferred<ErrorName?> {
        val answer = CompletableDeferred<ErrorName?>()
        val isTaken = lane.trySend {
            try {
                change()
                taken.update { it + 1 }
                answer.complete(null)
            } catch (error: LectriceError) {
                // What the core has is what counts, and nothing is known until it can be read.
                isLoaded = false
                load()
                onRefused()
                answer.complete(error.name)
            }
        }.isSuccess
        if (!isTaken) answer.complete(ErrorName.Internal)
        return answer
    }

    private fun tell(answer: Deferred<ErrorName?>): Deferred<Boolean> {
        val isSaved = CompletableDeferred<Boolean>()
        scope.launch {
            val problem = answer.await()
            if (problem != null) onProblem(ReaderMessage.BookmarkFailed(problem))
            isSaved.complete(problem == null)
        }
        return isSaved
    }

    private suspend fun load(): Boolean {
        try {
            val items = repository.bookmarks(documentId)
            isLoaded = true
            state.update { it.copy(items = items) }
        } catch (error: LectriceError) {
            onProblem(ReaderMessage.BookmarksNotLoaded)
        }
        return isLoaded
    }

    private fun List<Bookmark>.with(bookmark: Bookmark): List<Bookmark> = (filterNot { it.sentenceId == bookmark.sentenceId } + bookmark).sortedBy { it.sentenceId }

    companion object {
        const val UNDO_MS = 8_000L
    }
}
