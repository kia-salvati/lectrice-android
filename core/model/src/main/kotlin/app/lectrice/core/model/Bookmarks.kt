package app.lectrice.core.model

/** One sentence the reader marked. [name] null: the list shows the sentence's first words. */
data class Bookmark(val sentenceId: Int, val createdAtEpochS: Long, val name: String?)

/** Every call may throw [LectriceError]; none runs on the main thread. */
interface BookmarkRepository {
    /** In the order of the book. */
    suspend fun bookmarks(documentId: String): List<Bookmark>

    /** Marks a sentence, or gives its bookmark another name (null takes it away). `TooManyBookmarks` over 500 in a book. */
    suspend fun setBookmark(documentId: String, sentenceId: Int, name: String?): Bookmark

    /** One that isn't there is fine. */
    suspend fun deleteBookmark(documentId: String, sentenceId: Int)
}
