package app.lectrice.core.designsystem

import app.lectrice.core.model.Paper
import org.junit.Assert.assertEquals
import org.junit.Test

/** Every text/background pair stays ≥ 4.5:1 on every paper (README §4.3), and ≥ 7:1 on the two strong ones. */
class ContrastTest {
    @Test
    fun everyPairIsReadableOnEveryPaper() {
        val tooLow = Paper.entries.flatMap { paper ->
            val min = if (paper == Paper.Strong || paper == Paper.StrongDark) MIN_STRONG_CONTRAST else MIN_CONTRAST
            Tokens.textPairs(Tokens.of(paper, isSystemDark = false)).filter { (fg, bg) -> contrast(fg, bg) < min }
                .map { (fg, bg) -> "$paper: ${hex(fg)} on ${hex(bg)} is ${"%.2f".format(contrast(fg, bg))}:1" }
        }
        assertEquals(emptyList<String>(), tooLow)
    }

    /** Who changes nothing sees the page of version 0.2. */
    @Test
    fun theSystemsPaperIsLightOrDark() {
        assertEquals(Tokens.light to Tokens.dark, Tokens.of(Paper.System, isSystemDark = false) to Tokens.of(Paper.System, isSystemDark = true))
    }

    private companion object {
        const val MIN_CONTRAST = 4.5
        const val MIN_STRONG_CONTRAST = 7.0
    }
}
