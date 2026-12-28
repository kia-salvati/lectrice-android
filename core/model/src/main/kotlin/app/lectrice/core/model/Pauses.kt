package app.lectrice.core.model

/** What lies between two sentences that are read one after the other. */
enum class PauseKind {
    /** Also between two items of a list. */
    Sentence,
    Paragraph,

    /** One of the two is a heading. */
    Title;

    companion object {
        /** Between the last sentence that is read in [block] and the first one in [next], which can be the same block. */
        fun between(block: Block, next: Block): PauseKind = when {
            block === next -> Sentence
            block.kind == BlockKind.Heading || next.kind == BlockKind.Heading -> Title
            block.kind == BlockKind.ListItem && next.kind == BlockKind.ListItem -> Sentence
            else -> Paragraph
        }
    }
}

/** So much quiet the speech itself has, after the last word of a sentence and before the first one of the next. */
internal const val IN_THE_CLIPS_MS = 150

/**
 * How long it is quiet between sentences, paragraphs and titles. The core decides about the sound; these are its numbers, for the time that is
 * left, and its `shared-cases/pauses.json` and `time-left.json` hold them to it. [id]: its name in a backup, which the computer writes and reads, too.
 */
enum class PauseStyle(
    val id: String,
    /** Characters of the text in a second at 1×, without the pauses. It has the commas in it, and they differ, too. */
    val charsPerSecond: Double,
    private val sentenceMs: Int,
    private val paragraphMs: Int,
    private val titleMs: Int,
) {
    /** As in version 0.2. */
    Short("short", 18.0, IN_THE_CLIPS_MS, IN_THE_CLIPS_MS, IN_THE_CLIPS_MS),
    Natural("natural", 17.5, 400, 700, 850),
    Long("long", 17.0, 650, 1_050, 1_100);

    /** From the last word to the next one, at 1×. */
    fun quietMs(kind: PauseKind): Int = when (kind) {
        PauseKind.Sentence -> sentenceMs
        PauseKind.Paragraph -> paragraphMs
        PauseKind.Title -> titleMs
    }

    /** The part of it that the speech itself doesn't have. */
    fun addedMs(kind: PauseKind): Int = quietMs(kind) - IN_THE_CLIPS_MS

    companion object {
        val DEFAULT = Natural

        /** The clips in the cache are the same for every setting. Their commas are as long as this one leaves them; the others cut them when they are heard. */
        val OF_THE_CLIPS = Long

        fun byId(id: String?): PauseStyle? = entries.firstOrNull { it.id == id }
    }
}
