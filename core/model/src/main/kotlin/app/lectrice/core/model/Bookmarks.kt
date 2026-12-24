package app.lectrice.core.model

/** One sentence the reader marked. [note] null: the list shows the sentence's first words. */
data class Bookmark(val sentenceId: Int, val createdAtEpochS: Long, val note: String?) {
    /** Without the note: it is private, and texts like this one end up in logs. */
    override fun toString() = "Bookmark(sentenceId=$sentenceId, hasNote=${note != null})"
}

/** Every call may throw [LectriceError]; none runs on the main thread. */
interface BookmarkRepository {
    /** The longest note, in characters as a reader counts them (code points). The core cuts what is longer. */
    val maxNoteChars: Int

    /** In the order of the book. */
    suspend fun bookmarks(documentId: String): List<Bookmark>

    /** Marks a sentence. One that has a bookmark keeps it, with its note, and that is the answer. `TooManyBookmarks` over 500 in a book. */
    suspend fun addBookmark(documentId: String, sentenceId: Int): Bookmark

    /** Gives the sentence's bookmark this note, or takes it away (null); without a bookmark there is one then. The answer is what was kept. */
    suspend fun setNote(documentId: String, sentenceId: Int, note: String?): Bookmark

    /** One that isn't there is fine. Its note goes along. */
    suspend fun deleteBookmark(documentId: String, sentenceId: Int)
}
