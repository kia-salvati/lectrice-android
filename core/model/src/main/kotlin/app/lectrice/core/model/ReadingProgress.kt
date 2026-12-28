package app.lectrice.core.model

/** How much there is to read, whatever the pauses: [chars] of the spoken text in code points, and the breaks after its sentences by their kind. */
data class ReadingLength(val chars: Long = 0, val sentenceBreaks: Long = 0, val paragraphBreaks: Long = 0, val titleBreaks: Long = 0) {
    operator fun plus(other: ReadingLength) = ReadingLength(
        chars + other.chars,
        sentenceBreaks + other.sentenceBreaks,
        paragraphBreaks + other.paragraphBreaks,
        titleBreaks + other.titleBreaks,
    )
}

/** Apart by what "read aloud" turns on and off. */
data class ReadingParts(
    /** Always read. */
    val text: ReadingLength = ReadingLength(),
    /** "Code example." and "Table.", read as long as code and tables aren't. */
    val cues: ReadingLength = ReadingLength(),
    /** Code, tables and captions. */
    val skipped: ReadingLength = ReadingLength(),
    val footnotes: ReadingLength = ReadingLength(),
) {
    /** What is read with this setting. */
    fun read(readAloud: ReadAloud): ReadingLength {
        val read = text + if (readAloud.skippedBlocks) skipped else cues
        return if (readAloud.footnotes) read + footnotes else read
    }
}

/** Where the reader is in a book. [left]: from the start of the sentence at the place, or the whole book for a new one; within 1 % of the book. */
data class ReadingProgress(
    /** Nothing of the text comes after the place. */
    val isFinished: Boolean,
    val left: ReadingParts,
)
