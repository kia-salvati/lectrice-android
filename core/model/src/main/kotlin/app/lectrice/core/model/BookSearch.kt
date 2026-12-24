package app.lectrice.core.model

/** A place in the shown text, or in the note at that sentence. [matched] is spelled as it stands there; [before] and [after] are cut for showing. */
data class SearchMatch(val sentenceId: Int, val pageIndex: Int, val before: String, val matched: String, val after: String) {
    /** Without the words: they can be from a note. */
    override fun toString() = "SearchMatch(sentenceId=$sentenceId)"
}

data class SearchPage(
    /** Of [items] only. */
    val total: Int,
    val items: List<SearchMatch>,
    /** The bookmarks whose note has the words: all of them with the first page, none with a later one. */
    val notes: List<SearchMatch> = emptyList(),
) {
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
