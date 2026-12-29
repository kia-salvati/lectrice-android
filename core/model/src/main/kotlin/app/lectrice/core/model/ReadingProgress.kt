package app.lectrice.core.model

import kotlin.math.ceil

/** What decides how long a text takes to hear. [file]: it is heard from an audiobook, which says it itself, whatever the [pauses]. */
data class ListeningPace(val speed: PlaybackSpeed = PlaybackSpeed.DEFAULT, val pauses: PauseStyle = PauseStyle.DEFAULT, val file: FileTimes? = null)

/** How much there is to read, whatever the pauses: [chars] of the spoken text in code points, and the breaks after its sentences by their kind. */
data class ReadingLength(val chars: Long = 0, val sentenceBreaks: Long = 0, val paragraphBreaks: Long = 0, val titleBreaks: Long = 0) {
    operator fun plus(other: ReadingLength) = ReadingLength(
        chars + other.chars,
        sentenceBreaks + other.sentenceBreaks,
        paragraphBreaks + other.paragraphBreaks,
        titleBreaks + other.titleBreaks,
    )

    operator fun minus(other: ReadingLength) = ReadingLength(
        chars - other.chars,
        sentenceBreaks - other.sentenceBreaks,
        paragraphBreaks - other.paragraphBreaks,
        titleBreaks - other.titleBreaks,
    )

    /** How long it takes to hear. */
    fun seconds(pace: ListeningPace): Double = pace.pauses.run {
        val pausesMs = sentenceBreaks * addedMs(PauseKind.Sentence) + paragraphBreaks * addedMs(PauseKind.Paragraph) + titleBreaks * addedMs(PauseKind.Title)
        (chars / charsPerSecond + pausesMs / MS_PER_SECOND) * PERCENT / pace.speed.percent
    }

    companion object {
        private const val MS_PER_SECOND = 1_000.0
        private const val PERCENT = 100

        /** One sentence, and the pause after it; null: nothing is read after it. */
        fun of(text: String, pause: PauseKind?) = ReadingLength(
            chars = text.codePointCount(0, text.length).toLong(),
            sentenceBreaks = if (pause == PauseKind.Sentence) 1 else 0,
            paragraphBreaks = if (pause == PauseKind.Paragraph) 1 else 0,
            titleBreaks = if (pause == PauseKind.Title) 1 else 0,
        )
    }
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
    /** Nothing more is read after the place, with settings of "read aloud" that lead there. They needn't be those of now: see [isNearAnEnd]. */
    val isFinished: Boolean,
    val left: ReadingParts,
) {
    /**
     * So near that only the order of what is read tells whether the book is finished here with the settings of now. The core counts a book in
     * [COUNTED_PARTS] parts, and within one of them [left] is only close.
     */
    fun isNearAnEnd(readAloud: ReadAloud, sentenceCount: Int): Boolean =
        isFinished || left.read(readAloud).run { sentenceBreaks + paragraphBreaks + titleBreaks } <= ceil(sentenceCount / COUNTED_PARTS)

    /** How long it takes to hear what is left, as [settings] have it read. For the book that is open, [PlaybackOrder.secondsLeft] tells the same. */
    fun secondsLeft(settings: AppSettings): Double = left.read(settings.readAloud).seconds(settings.pace)

    private companion object {
        const val COUNTED_PARTS = 200.0
    }
}
