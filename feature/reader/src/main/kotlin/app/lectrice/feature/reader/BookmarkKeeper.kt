package app.lectrice.feature.reader

import app.lectrice.core.model.Bookmark
import app.lectrice.core.model.BookmarkRepository
import app.lectrice.core.model.BookmarkState
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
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
 * the core refuses it, and one that was deleted in the list can be brought back, with its note, for [UNDO_MS].
 */
internal class BookmarkKeeper(
    private val documentId: String,
    private val repository: BookmarkRepository,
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
    private val firstLoad = CompletableDeferred<Unit>()
    private var undoWindow: Job? = null

    /** Sentence → its newest change. The answer to an older one says nothing about how it is now. */
    private val newest = mutableMapOf<Int, Int>()

    /** False: they couldn't be read. Nothing may be changed then, or it could write over a note. */
    var isLoaded = false
        private set

    init {
        scope.launch {
            load()
            firstLoad.complete(Unit)
            for (change in lane) change()
        }
    }

    suspend fun awaitFirstLoad() = firstLoad.await()

    /** Tries again after they couldn't be read. */
    fun reload() {
        lane.trySend { if (!isLoaded) load() }
    }

    fun stateAt(sentenceId: Int): BookmarkState = BookmarkState.of(state.value.at(sentenceId))

    /** Marks the sentence. One that was deleted in the list a moment ago comes back with its note. False: it couldn't be saved, and that was told. */
    fun add(sentenceId: Int): Deferred<Boolean> {
        if (state.value.deleted?.sentenceId == sentenceId) return undoDelete()
        onNotice(BookmarkNotice.Added)
        return tell(set(sentenceId, note = null))
    }

    /** Null: no note. The answer is null too, or why it wasn't saved, which is the caller's to tell. */
    fun setNote(sentenceId: Int, note: String?): Deferred<ErrorName?> = set(sentenceId, note)

    /** With its note. */
    fun bringBack(bookmark: Bookmark): Deferred<Boolean> {
        onNotice(BookmarkNotice.Restored)
        return tell(set(bookmark.sentenceId, bookmark.note))
    }

    fun remove(sentenceId: Int) {
        val bookmark = state.value.at(sentenceId) ?: return
        state.update { it.copy(items = it.items - bookmark) }
        newest.merge(sentenceId, 1, Int::plus)
        onNotice(BookmarkNotice.Deleted)
        tell(send { repository.deleteBookmark(documentId, sentenceId) })
    }

    fun removeInList(sentenceId: Int) {
        val bookmark = state.value.at(sentenceId) ?: return
        remove(sentenceId)
        state.update { it.copy(deleted = bookmark) }
        undoWindow?.cancel()
        undoWindow = scope.launch {
            delay(UNDO_MS)
            state.update { it.copy(deleted = null) }
        }
    }

    fun undoDelete(): Deferred<Boolean> {
        val bookmark = state.value.deleted ?: return CompletableDeferred(false)
        undoWindow?.cancel()
        state.update { it.copy(deleted = null) }
        return bringBack(bookmark)
    }

    private fun set(sentenceId: Int, note: String?): Deferred<ErrorName?> {
        val bookmark = state.value.at(sentenceId)?.copy(note = note) ?: Bookmark(sentenceId, createdAtEpochS = 0, note = note)
        state.update { it.copy(items = it.items.with(bookmark)) }
        val change = newest.merge(sentenceId, 1, Int::plus)
        return send {
            // As the core cleaned its note.
            val kept = repository.setBookmark(documentId, sentenceId, note)
            if (newest[sentenceId] == change) state.update { it.copy(items = it.items.with(kept)) }
        }
    }

    private fun send(change: suspend () -> Unit): Deferred<ErrorName?> {
        val answer = CompletableDeferred<ErrorName?>()
        lane.trySend {
            try {
                change()
                taken.update { it + 1 }
                answer.complete(null)
            } catch (error: LectriceError) {
                // What the core has is what counts.
                load()
                answer.complete(error.name)
            }
        }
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

    private suspend fun load() = try {
        val items = repository.bookmarks(documentId)
        isLoaded = true
        state.update { it.copy(items = items) }
    } catch (error: LectriceError) {
        onProblem(ReaderMessage.BookmarksNotLoaded)
    }

    private fun List<Bookmark>.with(bookmark: Bookmark): List<Bookmark> = (filterNot { it.sentenceId == bookmark.sentenceId } + bookmark).sortedBy { it.sentenceId }

    companion object {
        const val UNDO_MS = 8_000L
    }
}
