package app.lectrice.core.model

/** Every call may throw [LectriceError]; none runs on the main thread (the implementations switch to IO). */
interface LibraryRepository {
    suspend fun listRecent(limit: Int, offset: Int): SummaryPage

    /** The picked file's display name and size (for the import row and its errors); never logged. */
    suspend fun describe(source: PdfSource): PdfInfo

    /** Copies the picked file to a temp file and imports it (file 03). Cancelling the coroutine leaves nothing of it. */
    suspend fun importPdf(source: PdfSource, info: PdfInfo): ImportResult

    /**
     * [markOpened]: the person opened the book, so it moves to the top of the library (not for a card or resumption).
     * Cancelling the coroutine ends the cleaning of an outdated book, which stays as it was.
     */
    suspend fun getDocument(documentId: String, markOpened: Boolean): Document

    /** The file of one figure (PNG or JPEG), named by [FigureImage.id]. */
    suspend fun figureImage(documentId: String, imageId: String): ByteArray

    /** Without opening the book. Counts its [DocumentSummary.reading] if that is missing, once: a moment for a thick book. */
    suspend fun overview(documentId: String): DocumentOverview

    /** The books that [listRecent] leaves out. */
    suspend fun listDamaged(): List<DamagedBook>

    /** Books of restored backups that wait for their PDF. */
    suspend fun countWaiting(): Int

    /** Deletes their places, bookmarks and names for good. */
    suspend fun forgetWaiting()

    /** The ids the player reads, in order (core `playback_order`). */
    suspend fun playbackOrder(documentId: String, readAloud: ReadAloud): List<Int>

    /** [listened]: the sentence was being read aloud, so this moment is kept with it; false: the reader moved there. */
    suspend fun savePosition(documentId: String, sentenceId: Int, listened: Boolean)

    /** Gives the book a name of its own, or its PDF's name back (null). `RequestInvalid`: there is nothing to see in it. */
    suspend fun rename(documentId: String, title: String?): DocumentSummary

    suspend fun removeDocument(documentId: String)

    suspend fun restoreDocument(documentId: String): DocumentSummary

    suspend fun purgeRemoved(deleteExportsFor: List<String>)

    suspend fun clearDocumentAudio(documentId: String): Long

    suspend fun storageUsage(): StorageUsage

    /** Deletes every clip not in use; returns the bytes freed. */
    suspend fun clearAudioCache(): Long
}

/**
 * A file the user picked or shared, as the platform hands it over (a content URI string). [displayName]: the name the
 * user was already shown, for a file whose provider doesn't tell one. [fromAnotherApp]: opened or shared there, and not picked here.
 */
data class PdfSource(val uri: String, val displayName: String? = null, val fromAnotherApp: Boolean = false)

data class PdfInfo(val displayName: String, val sizeBytes: Long?)

data class DocumentUsage(val documentId: String, val libraryBytes: Long, val cacheBytes: Long)

data class StorageUsage(
    val libraryDocuments: Int,
    val libraryBytes: Long,
    val cacheBytes: Long,
    val cacheCapBytes: Long,
    val exportFiles: Int,
    val exportBytes: Long,
    val exportPartsBytes: Long,
    val documents: List<DocumentUsage>,
)

interface VoiceRepository {
    suspend fun listVoices(): List<Voice>
}
