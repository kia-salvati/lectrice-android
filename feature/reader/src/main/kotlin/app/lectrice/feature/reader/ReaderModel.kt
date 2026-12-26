package app.lectrice.feature.reader

import app.lectrice.core.model.Block
import app.lectrice.core.model.BlockKind
import app.lectrice.core.model.Bookmark
import app.lectrice.core.model.BookmarkState
import app.lectrice.core.model.Document
import app.lectrice.core.model.Pages
import app.lectrice.core.model.PlaybackOrder
import app.lectrice.core.model.SearchMatch
import app.lectrice.core.model.Toc
import kotlin.math.abs

/** Document → what the reader draws (file 04 §3.2–3.3). Pure; [blocks] runs once per open, off the main thread. */
internal object ReaderModel {
    private const val MAX_HEADING_LEVEL = 3

    fun blocks(document: Document, pageLabels: Map<Int, String>): List<ReaderBlock> {
        val plan = Pages.planPageMarkers(document.blocks)
        fun chip(pageIndex: Int) = PageChip(Pages.printedLabel(pageLabels, pageIndex), pageIndex)
        return document.blocks.mapIndexed { index, block ->
            val isBox = block.kind == BlockKind.Code || block.kind == BlockKind.Table
            ReaderBlock(
                index = index,
                id = block.id,
                kind = block.kind,
                level = (block.level ?: 1).coerceIn(1, MAX_HEADING_LEVEL),
                sentences = block.sentences.map { ReaderSentence(it.id, it.text) },
                boxText = if (isBox) block.text ?: block.sentences.joinToString(" ") { it.text } else null,
                cue = block.cue?.let { ReaderSentence(it.id, it.text) },
                chipBeforeBlock = if (block.id in plan.beforeBlock) chip(block.pageIndex) else null,
                figure = if (block.kind == BlockKind.Figure) ReaderFigure(block.image, captionAfter(document.blocks, index), Pages.printedLabel(pageLabels, block.pageIndex), block.pageIndex) else null,
                chipsBeforeSentence = if (isBox) emptyMap() else block.sentences.filter { it.id in plan.beforeSentence }.associate { it.id to chip(it.pageIndex) },
            )
        }
    }

    /** The caption right after a figure is also its description for TalkBack. */
    private fun captionAfter(blocks: List<Block>, index: Int): String? =
        blocks.getOrNull(index + 1)?.takeIf { it.kind == BlockKind.Caption }?.sentences?.joinToString(" ") { it.text }?.takeIf { it.isNotBlank() }

    fun outline(document: Document, pageLabels: Map<Int, String>, currentSentenceId: Int?): List<OutlineRow> {
        val path = Toc.location(document.toc, currentSentenceId)?.path.orEmpty().toSet()
        return document.toc.mapIndexed { index, entry ->
            OutlineRow(index, entry.title, entry.level, Pages.printedLabel(pageLabels, entry.pageIndex), entry.sentenceId, index in path)
        }
    }

    /** Which sentence of [now] is the one that had this number [before]; null: it isn't there any more. Of several like it, the nearest. */
    fun sameSentence(before: Document, now: Document, sentenceId: Int): Int? {
        val sentence = before.sentences().firstOrNull { it.id == sentenceId } ?: return null
        return now.sentences().filter { it.text == sentence.text && it.pageIndex == sentence.pageIndex }.minByOrNull { abs(it.id - sentenceId) }?.id
    }

    private fun Document.sentences() = blocks.asSequence().flatMap { it.sentences + listOfNotNull(it.cue) }

    /** The Chapters sheet's bookmark lines; the one deleted last keeps its place while it can be brought back. */
    fun bookmarks(document: Document, order: PlaybackOrder, pageLabels: Map<Int, String>, kept: BookmarkKeeper.Kept): List<BookmarkRow> =
        (kept.items + listOfNotNull(kept.deleted)).sortedBy { it.sentenceId }.map { bookmark ->
            val sentence = order.sentence(bookmark.sentenceId)
            BookmarkRow(
                sentenceId = bookmark.sentenceId,
                note = bookmark.note,
                firstWords = firstWords(wordsAt(document, order, bookmark.sentenceId), BOOKMARK_WORDS_CHARS),
                pageLabel = sentence?.let { Pages.printedLabel(pageLabels, it.pageIndex) },
                isDeleted = bookmark === kept.deleted,
            )
        }

    /** Block index → its bookmarked sentences, and whether they have a note. */
    fun marks(order: PlaybackOrder, bookmarks: List<Bookmark>): Map<Int, Map<Int, BookmarkState>> =
        bookmarks.mapNotNull { bookmark -> order.blockIndexOf(bookmark.sentenceId)?.let { it to bookmark } }.groupBy({ it.first }, { it.second.sentenceId to BookmarkState.of(it.second) }).mapValues { it.value.toMap() }

    /** What the sheet shows around the note. */
    fun note(document: Document, order: PlaybackOrder, pageLabels: Map<Int, String>, sheet: NoteSheetState, kept: BookmarkKeeper.Kept, maxChars: Int) = NoteUi(
        sentenceId = sheet.sentenceId,
        pageLabel = order.sentence(sheet.sentenceId)?.let { Pages.printedLabel(pageLabels, it.pageIndex) }.orEmpty(),
        firstWords = firstWords(wordsAt(document, order, sheet.sentenceId), BOOKMARK_WORDS_CHARS),
        note = kept.at(sheet.sentenceId)?.note,
        isWriting = sheet.isWriting,
        maxChars = maxChars,
        problem = sheet.problem,
        opening = sheet.opening,
    )

    /** A cue ("Code example.") says nothing, so its block's own words stand for it. */
    private fun wordsAt(document: Document, order: PlaybackOrder, sentenceId: Int): String {
        val block = order.blockIndexOf(sentenceId)?.let(document.blocks::get)
        return if (block?.cue?.id == sentenceId) block.text.orEmpty() else order.sentence(sentenceId)?.text.orEmpty()
    }

    /** At most [maxChars] characters on one line, cut between two words. */
    fun firstWords(text: String, maxChars: Int): String {
        val line = text.trim().replace(WHITESPACE, " ")
        if (line.length <= maxChars) return line
        val cut = line.take(maxChars + 1)
        return cut.take(maxOf(cut.lastIndexOf(' '), maxChars / 2)).trimEnd() + "…"
    }

    fun chapters(document: Document, pageLabels: Map<Int, String>, foldedQuery: String): List<FoundRow> = Toc.search(document.toc, foldedQuery).map { (index, span) ->
        val entry = document.toc[index]
        FoundRow(entry.sentenceId, entry.title.take(span.start), entry.title.substring(span.start, span.end), entry.title.drop(span.end), Pages.printedLabel(pageLabels, entry.pageIndex))
    }

    fun place(match: SearchMatch, pageLabels: Map<Int, String>) =
        FoundRow(match.sentenceId, lastWords(match.before), match.matched, match.after, Pages.printedLabel(pageLabels, match.pageIndex))

    /** So few that the found words are still on the line of a narrow phone. */
    private fun lastWords(before: String): String {
        if (before.length <= WORDS_BEFORE_CHARS) return before
        val tail = before.takeLast(WORDS_BEFORE_CHARS)
        return "…" + tail.substring(tail.indexOf(' ').coerceAtLeast(0)).trimStart()
    }

    const val BOOKMARK_WORDS_CHARS = 90
    private const val WORDS_BEFORE_CHARS = 20
    private val WHITESPACE = Regex("\\s+")
}
