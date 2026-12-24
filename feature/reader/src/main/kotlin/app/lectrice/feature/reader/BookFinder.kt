package app.lectrice.feature.reader

import app.lectrice.core.model.BookSearch
import app.lectrice.core.model.Folding
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.SearchPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Finds words in one book's text while they are typed: a newer query ends the search for the older one. */
internal class BookFinder(private val documentId: String, private val search: BookSearch, private val scope: CoroutineScope) {
    data class Found(
        /** What stands in the field. */
        val query: String = "",
        /** As it is compared; empty while it is too short to look for. */
        val foldedQuery: String = "",
        /** For the last query that was answered: they stay until the next answer, so the list doesn't blink. */
        val page: SearchPage? = null,
        val isSearching: Boolean = false,
        val isFailed: Boolean = false,
    ) {
        val hasMore: Boolean get() = page != null && page.items.size < page.total
    }

    private val state = MutableStateFlow(Found())
    val found: StateFlow<Found> = state.asStateFlow()
    private var running: Job? = null

    fun find(query: String) {
        val cut = query.take(MAX_QUERY_CHARS)
        if (cut == state.value.query) return
        val folded = Folding.query(cut).takeIf { it.length >= MIN_QUERY_CHARS }.orEmpty()
        running?.cancel()
        if (folded.isEmpty()) {
            state.value = Found(cut)
            return
        }
        state.update { it.copy(query = cut, foldedQuery = folded, isSearching = true, isFailed = false) }
        running = scope.launch {
            delay(TYPING_PAUSE_MS)
            load(offset = 0)
        }
    }

    fun retry() {
        if (state.value.foldedQuery.isEmpty()) return
        running?.cancel()
        state.update { it.copy(isSearching = true, isFailed = false) }
        running = scope.launch { load(offset = state.value.page?.items?.size ?: 0) }
    }

    /** A note was changed: what is shown stays until the new answer is there. */
    fun refresh() {
        if (state.value.foldedQuery.isEmpty()) return
        running?.cancel()
        running = scope.launch { load(offset = 0) }
    }

    /** The next places, when the reader comes near the end of the list. */
    fun loadMore() {
        val shown = state.value
        if (running?.isActive == true || !shown.hasMore || shown.isFailed) return
        running = scope.launch { load(offset = shown.page?.items?.size ?: 0) }
    }

    private suspend fun load(offset: Int) {
        try {
            val answer = search.search(documentId, state.value.query.trim(), offset)
            state.update { shown ->
                val before = shown.page.takeIf { offset > 0 }
                shown.copy(page = if (before == null) answer else SearchPage(answer.total, before.items + answer.items, before.notes), isSearching = false, isFailed = false)
            }
        } catch (error: LectriceError) {
            state.update { it.copy(page = if (offset == 0) null else it.page, isSearching = false, isFailed = true) }
        }
    }

    companion object {
        const val MIN_QUERY_CHARS = 2
        /** The core cuts what is longer. */
        const val MAX_QUERY_CHARS = 200
        const val TYPING_PAUSE_MS = 150L
    }
}
