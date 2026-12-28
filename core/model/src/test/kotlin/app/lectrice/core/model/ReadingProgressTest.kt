package app.lectrice.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingProgressTest {
    private val left = ReadingParts(
        text = ReadingLength(1_000, 10, 4, 2),
        cues = ReadingLength(13, 0, 1, 0),
        skipped = ReadingLength(200, 5, 1, 0),
        footnotes = ReadingLength(30, 1, 1, 0),
    )

    @Test
    fun `what is left follows what is read aloud`() {
        assertEquals(ReadingLength(1_013, 10, 5, 2), left.read(ReadAloud()))
        assertEquals("code instead of its cue", ReadingLength(1_200, 15, 5, 2), left.read(ReadAloud(skippedBlocks = true)))
        assertEquals(ReadingLength(1_043, 11, 6, 2), left.read(ReadAloud(footnotes = true)))
        assertEquals(ReadingLength(1_230, 16, 6, 2), left.read(ReadAloud(skippedBlocks = true, footnotes = true)))
    }

    /** 1,013 characters with ten breaks after sentences, five after paragraphs and two at titles. */
    @Test
    fun `the time that is left goes by the pauses, the speed and what is read aloud`() {
        val progress = ReadingProgress(isFinished = false, left)
        fun seconds(settings: AppSettings) = progress.secondsLeft(settings)
        assertEquals("Natural at first", 1_013 / 17.5 + 2.5 + 2.75 + 1.4, seconds(AppSettings()), 1e-6)
        assertEquals(1_013 / 18.0, seconds(AppSettings(pauses = PauseStyle.Short)), 1e-6)
        assertEquals((1_013 / 17.0 + 5 + 4.5 + 1.9) / 2, seconds(AppSettings(pauses = PauseStyle.Long, speed = PlaybackSpeed.MAX)), 1e-6)
        assertEquals(1_043 / 18.0, seconds(AppSettings(pauses = PauseStyle.Short, readAloud = ReadAloud(footnotes = true))), 1e-6)
    }
}
