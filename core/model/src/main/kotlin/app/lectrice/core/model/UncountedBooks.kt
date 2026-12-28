package app.lectrice.core.model

/**
 * Of a book of an older version nobody has counted yet how much there is to hear ([DocumentSummary.reading]); [LibraryRepository.overview] does. The
 * core reads the whole book for that, so each is asked for once in a run of the app: one that can't be counted can't be the next time either.
 * Main thread.
 */
class UncountedBooks {
    private val asked = mutableSetOf<String>()

    fun isWanted(book: DocumentSummary): Boolean = book.reading == null && book.id !in asked

    fun onAsked(documentId: String) {
        asked += documentId
    }
}
