package app.lectrice.core.model

/** A place in the shown text. [matched] is the book's own spelling; [before] and [after] are cut for showing. */
data class SearchMatch(val sentenceId: Int, val pageIndex: Int, val before: String, val matched: String, val after: String)

data class SearchPage(val total: Int, val items: List<SearchMatch>) {
    /** The core stops counting there: "9,999+". */
    val isCountCut: Boolean get() = total >= MOST_COUNTED

    private companion object {
        const val MOST_COUNTED = 10_000
    }
}

interface BookSearch {
    /**
     * Up to 100 matches in the order of the book, without the first [offset]. Cancelling the coroutine ends the search, and
     * the next one goes on with what this one had read. The words are never logged.
     */
    suspend fun search(documentId: String, query: String, offset: Int = 0): SearchPage
}
