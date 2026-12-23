package app.lectrice.feature.reader

import app.lectrice.core.model.Bookmark
import app.lectrice.core.model.BookmarkRepository
import app.lectrice.core.model.LectriceError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What just happened to a bookmark, for TalkBack. */
enum class BookmarkNotice { Added, Deleted, Restored }

/**
 * One book's bookmarks, with the page's rules (`frontend/src/hooks/useBookmarks.ts`): a change shows at once and is taken back if
 * the core refuses it, and a deleted one can be brought back, with its name, for [UNDO_MS].
 */
internal class BookmarkKeeper(
    private val documentId: String,
    private val repository: BookmarkRepository,
    private val scope: CoroutineScope,
    private val onNotice: (BookmarkNotice) -> Unit,
    private val onProblem: (ReaderMessage) -> Unit,
) {
    /** [items] in the order of the book. [deleted] is the last one that was deleted, while it can be brought back. */
    data class Kept(val items: List<Bookmark> = emptyList(), val deleted: Bookmark? = null) {
        fun at(sentenceId: Int): Bookmark? = items.firstOrNull { it.sentenceId == sentenceId }
    }

    private val state = MutableStateFlow(Kept())
    val kept: StateFlow<Kept> = state.asStateFlow()

    /** One after the other, so a quick on and off can't arrive the other way round. */
    private val changes = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private var isLoaded = false
    private var undoWindow: Job? = null

    init {
        scope.launch {
            load()
            for (change in changes) change()
        }
    }

    /** Marks the sentence, or takes its mark away. Marking it again soon brings its name back, too. */
    fun toggle(sentenceId: Int) {
        // Without the ones that are there, this could write over a name.
        if (!isLoaded) {
            changes.trySend { if (!isLoaded) load() }
            return
        }
        val existing = state.value.at(sentenceId)
        when {
            existing != null -> delete(sentenceId)
            state.value.deleted?.sentenceId == sentenceId -> undoDelete()
            else -> {
                set(Bookmark(sentenceId, createdAtEpochS = 0, name = null))
                onNotice(BookmarkNotice.Added)
            }
        }
    }

    /** Null or nothing to see in it: no name, the sentence's first words are shown. */
    fun name(sentenceId: Int, name: String?) {
        val existing = state.value.at(sentenceId) ?: return
        set(existing.copy(name = name?.trim()?.takeIf(String::isNotEmpty)))
    }

    fun delete(sentenceId: Int) {
        val bookmark = state.value.at(sentenceId) ?: return
        state.value = Kept(state.value.items - bookmark, deleted = bookmark)
        undoWindow?.cancel()
        undoWindow = scope.launch {
            delay(UNDO_MS)
            state.update { it.copy(deleted = null) }
        }
        onNotice(BookmarkNotice.Deleted)
        send { repository.deleteBookmark(documentId, sentenceId) }
    }

    fun undoDelete() {
        val bookmark = state.value.deleted ?: return
        undoWindow?.cancel()
        state.update { it.copy(deleted = null) }
        set(bookmark)
        onNotice(BookmarkNotice.Restored)
    }

    private fun set(bookmark: Bookmark) {
        state.update { it.copy(items = it.items.with(bookmark)) }
        send {
            val kept = repository.setBookmark(documentId, bookmark.sentenceId, bookmark.name)
            // As the core cleaned its name; unless it was changed again meanwhile.
            state.update { if (bookmark in it.items) it.copy(items = it.items.with(kept)) else it }
        }
    }

    private fun send(change: suspend () -> Unit) {
        changes.trySend {
            try {
                change()
            } catch (error: LectriceError) {
                onProblem(ReaderMessage.BookmarkFailed(error.name))
                // What the core has is what counts.
                load()
            }
        }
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
        const val MAX_NAME_CHARS = 100
    }
}
