package app.lectrice.core.designsystem

import app.lectrice.core.model.Paper
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.pow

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

    private fun contrast(a: Long, b: Long): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + OFFSET) / (minOf(la, lb) + OFFSET)
    }

    private fun luminance(argb: Long): Double {
        fun channel(shift: Int): Double {
            val value = ((argb shr shift) and 0xFF) / 255.0
            return if (value <= LINEAR_CUTOFF) value / LINEAR_DIVISOR else ((value + GAMMA_OFFSET) / GAMMA_DIVISOR).pow(GAMMA)
        }
        return RED_WEIGHT * channel(16) + GREEN_WEIGHT * channel(8) + BLUE_WEIGHT * channel(0)
    }

    private fun hex(argb: Long) = "#%06X".format(argb and 0xFFFFFF)

    private companion object {
        const val MIN_CONTRAST = 4.5
        const val MIN_STRONG_CONTRAST = 7.0
        const val OFFSET = 0.05
        const val LINEAR_CUTOFF = 0.03928
        const val LINEAR_DIVISOR = 12.92
        const val GAMMA_OFFSET = 0.055
        const val GAMMA_DIVISOR = 1.055
        const val GAMMA = 2.4
        const val RED_WEIGHT = 0.2126
        const val GREEN_WEIGHT = 0.7152
        const val BLUE_WEIGHT = 0.0722
    }
}
