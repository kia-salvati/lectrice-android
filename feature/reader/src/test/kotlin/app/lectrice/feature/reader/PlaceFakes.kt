package app.lectrice.feature.reader

import app.lectrice.core.model.BookSearch
import app.lectrice.core.model.Bookmark
import app.lectrice.core.model.BookmarkRepository
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.PageImage
import app.lectrice.core.model.PageRepository
import app.lectrice.core.model.PageSize
import app.lectrice.core.model.SearchMatch
import app.lectrice.core.model.SearchPage
import app.lectrice.core.model.UnsavedNote
import app.lectrice.core.model.UnsavedNotesFile
import kotlinx.coroutines.delay

/** Keeps bookmarks as the core does, a moment after they were asked for. */
internal class FakeBookmarks(vararg kept: Bookmark) : BookmarkRepository {
    val stored = kept.associateBy { it.sentenceId }.toSortedMap()
    var failure: ErrorName? = null

    /** Only changes are refused, as on a full phone. */
    var writeFailure: ErrorName? = null
    var writeMs = ANSWER_MS
    override val maxNoteChars = 1_000

    override suspend fun bookmarks(documentId: String): List<Bookmark> = answer { stored.values.toList() }

    override suspend fun addBookmark(documentId: String, sentenceId: Int): Bookmark = change { stored.getOrPut(sentenceId) { Bookmark(sentenceId, CREATED, null) } }

    override suspend fun setNote(documentId: String, sentenceId: Int, note: String?): Bookmark = change {
        Bookmark(sentenceId, stored[sentenceId]?.createdAtEpochS ?: CREATED, note?.replace(Regex("\\s+"), " ")).also { stored[sentenceId] = it }
    }

    override suspend fun deleteBookmark(documentId: String, sentenceId: Int) = change { stored.remove(sentenceId); Unit }

    private suspend fun <T> change(work: () -> T): T = answer(writeMs) {
        writeFailure?.let { throw LectriceError(it) }
        work()
    }

    private suspend fun <T> answer(ms: Long = ANSWER_MS, work: () -> T): T {
        delay(ms)
        failure?.let { throw LectriceError(it) }
        return work()
    }

    companion object {
        const val CREATED = 1_700_000_000L
        const val ANSWER_MS = 20L
    }
}

/** Lives longer than the app: what a new [UnsavedNotes] reads. */
internal class FakeNotesFile(var notes: List<UnsavedNote> = emptyList()) : UnsavedNotesFile {
    override fun read() = notes
    override fun write(notes: List<UnsavedNote>) {
        this.notes = notes
    }
}

/** Finds [total] places for every query, 100 at a time. */
internal class FakeSearch(private val total: Int = 0, private val takesMs: Long = 100, var notes: List<SearchMatch> = emptyList()) : BookSearch {
    val asked = mutableListOf<Pair<String, Int>>()
    val answered = mutableListOf<String>()
    var failure: ErrorName? = null

    override suspend fun search(documentId: String, query: String, offset: Int): SearchPage {
        asked += query to offset
        delay(takesMs)
        failure?.let { throw LectriceError(it) }
        answered += query
        return SearchPage(total, (offset until minOf(offset + PAGE, total)).map { SearchMatch(it % SENTENCES, 1 + it % SENTENCES / 2, "the ", query, " again") }, notes.takeIf { offset == 0 }.orEmpty())
    }

    private companion object {
        const val PAGE = 100
        const val SENTENCES = 6
    }
}

internal class FakePages : PageRepository {
    val drawn = mutableListOf<Pair<Int, PageSize>>()

    override suspend fun page(documentId: String, pageIndex: Int, size: PageSize): PageImage {
        drawn += pageIndex to size
        return PageImage(1_000, 1_440, ByteArray(1))
    }
}
