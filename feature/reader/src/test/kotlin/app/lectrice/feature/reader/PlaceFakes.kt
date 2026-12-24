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
import kotlinx.coroutines.delay

/** Keeps bookmarks as the core does, a moment after they were asked for. */
internal class FakeBookmarks(vararg kept: Bookmark) : BookmarkRepository {
    val stored = kept.associateBy { it.sentenceId }.toSortedMap()
    var failure: ErrorName? = null
    override val maxNoteChars = 1_000

    override suspend fun bookmarks(documentId: String): List<Bookmark> = answer { stored.values.toList() }

    override suspend fun setBookmark(documentId: String, sentenceId: Int, note: String?): Bookmark = answer {
        Bookmark(sentenceId, stored[sentenceId]?.createdAtEpochS ?: CREATED, note?.replace(Regex("\\s+"), " ")).also { stored[sentenceId] = it }
    }

    override suspend fun deleteBookmark(documentId: String, sentenceId: Int) = answer { stored.remove(sentenceId); Unit }

    private suspend fun <T> answer(work: () -> T): T {
        delay(ANSWER_MS)
        failure?.let { throw LectriceError(it) }
        return work()
    }

    companion object {
        const val CREATED = 1_700_000_000L
        const val ANSWER_MS = 20L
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
