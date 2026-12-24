package app.lectrice.core.model

/**
 * The short step back after a long pause. The web page has the same rules; the core's `shared-cases/step-back.json` holds
 * both to them.
 */
object StepBack {
    const val LONG_PAUSE_MS = 5 * 60_000L
    /** A heading or "Table." alone doesn't bring anyone back into the text. */
    const val SHORT_SENTENCE_CHARS = 40
    private const val MOST_STEPS = 2

    /**
     * How many sentences earlier Play starts: 0, 1 or 2, and never over the start of a chapter or section. [pausedMs]:
     * since the current place was last heard; null when it wasn't, or when the reader moved since. [charsBefore]: the
     * length of the sentence so many steps before the current one, null before the book's first. [isPartStart]: a chapter
     * or section starts at the sentence so many steps before the current one (0: the current one).
     */
    fun steps(pausedMs: Long?, charsBefore: (Int) -> Int?, isPartStart: (Int) -> Boolean): Int {
        if (pausedMs == null || pausedMs < LONG_PAUSE_MS) return 0
        var steps = 0
        while (steps < MOST_STEPS && !isPartStart(steps)) {
            val chars = charsBefore(steps + 1) ?: break
            steps++
            if (chars >= SHORT_SENTENCE_CHARS) break
        }
        return steps
    }
}
