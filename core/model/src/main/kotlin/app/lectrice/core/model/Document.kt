package app.lectrice.core.model

enum class BlockKind { Heading, Paragraph, ListItem, Note, Footnote, Code, Table, Caption, Figure }

/** A sentence as shown (its spoken text stays in the core). Ids are global and sequential from 0, cues included. */
data class Sentence(val id: Int, val text: String, val pageIndex: Int)

data class Block(
    val id: Int,
    val kind: BlockKind,
    val level: Int?,
    val pageIndex: Int,
    /** False for code, tables, captions and figures: shown, but only read when "Read code & tables aloud" is on. */
    val spoken: Boolean,
    /** The block's text as drawn, for code and tables (keeps line breaks); null for sentence blocks. */
    val text: String?,
    val sentences: List<Sentence>,
    /** The spoken stand-in ("Code example.", "Table.") when the block isn't read. */
    val cue: Sentence?,
    /** Figures only; null when the picture could not be made. */
    val image: FigureImage? = null,
)

/** [width] and [height] are the file's pixels; [columnShare] (0..1) is how much of the text column the figure filled. */
data class FigureImage(val id: String, val width: Int, val height: Int, val columnShare: Float)

data class TocEntry(val id: Int, val title: String, val level: Int, val sentenceId: Int, val pageIndex: Int)

data class PageLabel(val index: Int, val label: String)

data class Document(
    val id: String,
    val title: String,
    val pageCount: Int,
    val cleanerVersion: Int,
    val pages: List<PageLabel>,
    val toc: List<TocEntry>,
    val blocks: List<Block>,
    val lastSentenceId: Int?,
    /** When [lastSentenceId] was read aloud (epoch ms); null when the reader only moved there. */
    val listenedAtMs: Long? = null,
) {
    /** One past the highest sentence id, cues included: where the book's last part ends. */
    val sentenceIdEnd: Int by lazy {
        blocks.maxOfOrNull { block -> maxOf(block.cue?.id?.plus(1) ?: 0, block.sentences.maxOfOrNull { it.id + 1 } ?: 0) } ?: 0
    }
}

data class DocumentSummary(
    val id: String,
    /** The name the reader gave the book, else the PDF's own ([pdfTitle]). */
    val title: String,
    val sourceFileName: String,
    val pageCount: Int,
    val sentenceCount: Int,
    val addedAtEpochS: Long,
    val lastOpenedAtEpochS: Long,
    val lastSentenceId: Int?,
    val pdfTitle: String = title,
    /** See [Document.listenedAtMs]. */
    val listenedAtMs: Long? = null,
    /** Null: nobody has counted yet, as with a book of an older version. [LibraryRepository.overview] does. Null there, too: its text can't be read. */
    val reading: ReadingProgress? = null,
)

/** [isOutdated]: opening the book cleans it again first, which takes seconds. Only the core can tell. */
data class DocumentOverview(val summary: DocumentSummary, val isOutdated: Boolean)

/** A book the library can't list, because its saved data is damaged. Adding its PDF again repairs it. */
data class DamagedBook(
    val id: String,
    /** What is damaged can be what the book was called, too. */
    val title: String?,
    val sourceFileName: String?,
)

data class SummaryPage(val items: List<DocumentSummary>, val total: Int, val limit: Int, val offset: Int)

data class ImportResult(val summary: DocumentSummary, val alreadyInLibrary: Boolean)
