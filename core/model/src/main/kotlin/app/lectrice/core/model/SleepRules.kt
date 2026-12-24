package app.lectrice.core.model

/**
 * The sleep timer's rules. The web page has the same ones; the core's `shared-cases/sleep-timer.json` holds both to them.
 */
object SleepRules {
    val MINUTES = listOf(15, 30, 45, 60)

    /** The last sentence gets quieter over this long, or over all of it when it is shorter. */
    const val FADE_MS = 3_000L
    private const val MS_PER_MINUTE = 60_000L

    fun ofMinutes(minutes: Int) = SleepTimer.Minutes(minutes, minutes * MS_PER_MINUTE)

    /** Rounded up. 0: this sentence is the last. */
    fun minutesLeft(timer: SleepTimer.Minutes): Int = ((timer.remainingMs + MS_PER_MINUTE - 1) / MS_PER_MINUTE).toInt()

    /**
     * Whether playback pauses once the sentence that plays now has ended: the time will be up by then, or the chapter ends with it.
     * Known before its end, so that it can fade. [sentenceLeftMs]: how long it is still heard, at its speed. [next]: the sentence after
     * it, null at the end of the book. [chapterEnd]: where the chapter ends, null when it goes to the end of the book.
     */
    fun stopsAfterSentence(timer: SleepTimer, sentenceLeftMs: Long, next: Int?, chapterEnd: Int?): Boolean = when (timer) {
        SleepTimer.Off -> false
        SleepTimer.EndOfChapter -> next == null || (chapterEnd != null && next >= chapterEnd)
        is SleepTimer.Minutes -> timer.remainingMs <= sentenceLeftMs
    }

    /** 1 until [spanMs] before the end, then evenly down to 0. */
    fun fadeVolume(leftMs: Long, spanMs: Long): Float = if (spanMs <= 0) 0f else (leftMs.toFloat() / spanMs).coerceIn(0f, 1f)
}
