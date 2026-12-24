package app.lectrice.core.data

import app.lectrice.core.model.BookSearch
import app.lectrice.core.model.Bookmark
import app.lectrice.core.model.BookmarkRepository
import app.lectrice.core.model.PageImage
import app.lectrice.core.model.PageRepository
import app.lectrice.core.model.PageSize
import app.lectrice.core.model.SearchPage
import uniffi.lectrice_ffi.PageImageSize
import uniffi.lectrice_ffi.maxNoteChars as coreMaxNoteChars

/** What the reader does with an open book besides listening, through the core. */
class CoreBookRepository(private val core: RustCore) : BookmarkRepository, BookSearch, PageRepository {
    override val maxNoteChars: Int by lazy { coreMaxNoteChars().toInt() }

    override suspend fun bookmarks(documentId: String): List<Bookmark> = core.call("list_bookmarks") { it.listBookmarks(documentId).map(Mappers::bookmark) }

    override suspend fun addBookmark(documentId: String, sentenceId: Int): Bookmark = set(documentId, sentenceId, note = null)

    override suspend fun setNote(documentId: String, sentenceId: Int, note: String?): Bookmark = set(documentId, sentenceId, note.orEmpty())

    /** An empty [note] takes the one that is there away; null leaves it. */
    private suspend fun set(documentId: String, sentenceId: Int, note: String?): Bookmark =
        core.change("set_bookmark") { Mappers.bookmark(it.setBookmark(documentId, sentenceId.toUInt(), note)) }

    override suspend fun deleteBookmark(documentId: String, sentenceId: Int) = core.change("delete_bookmark") { it.deleteBookmark(documentId, sentenceId.toUInt()) }

    override suspend fun search(documentId: String, query: String, offset: Int): SearchPage =
        core.cancellableCall("search_document") { core, cancel -> Mappers.searchPage(core.searchDocument(documentId, query, offset.toUInt(), cancel)) }

    override suspend fun page(documentId: String, pageIndex: Int, size: PageSize): PageImage =
        core.cancellableCall("page_image") { core, cancel -> Mappers.pageImage(core.pageImage(documentId, pageIndex.toUInt(), size.toRecord(), cancel)) }

    private fun PageSize.toRecord() = when (this) {
        PageSize.Fit -> PageImageSize.FIT
        PageSize.Zoom -> PageImageSize.ZOOM
    }
}
