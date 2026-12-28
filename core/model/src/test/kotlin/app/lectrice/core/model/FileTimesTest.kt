package app.lectrice.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class FileTimesTest {
    private val document = Document(
        "d", "Invented", 1, 1, emptyList(), emptyList(),
        List(4) { Block(it, BlockKind.Paragraph, null, 1, spoken = true, text = null, sentences = listOf(Sentence(it, "x".repeat(175), 1)), cue = null) }, lastSentenceId = null,
    )

    /** Sentence 2 isn't in the file. Each of the others takes 20 seconds, and the whole file is made at 1.25×. */
    private val times = FileTimes(AudiobookTimeline(AudiobookMode.Sentences, 125, 61_000, listOf(TimedSentence(0, 1_000, 21_000), TimedSentence(1, 21_000, 41_000), TimedSentence(3, 41_000, 61_000))))

    @Test
    fun `what is left is what the file says, at the speed it plays with`() {
        assertEquals("at the speed that it was made with", 60.0, times.secondsBetween(0, null, PlaybackSpeed.fromPercent(125)), 0.0)
        assertEquals("slower", 75.0, times.secondsBetween(0, null, PlaybackSpeed.X1), 0.0)
        assertEquals(20.0, times.secondsBetween(0, 1, PlaybackSpeed.fromPercent(125)), 0.0)
    }

    @Test
    fun `a sentence that isn't in the file counts as the next one that is, and nothing is left behind the last one`() {
        val made = PlaybackSpeed.fromPercent(125)
        assertEquals(listOf(20.0, 40.0, 0.0, 0.0), listOf(times.secondsBetween(2, null, made), times.secondsBetween(0, 2, made), times.secondsBetween(9, null, made), times.secondsBetween(3, 1, made)))
    }

    @Test
    fun `whoever asks the order of a book gets the times of its file`() {
        val order = PlaybackOrder(listOf(0, 1, 2, 3), document)
        val pace = ListeningPace(pauses = PauseStyle.Natural)
        assertEquals(20.6, order.secondsLeft(2, pace), 0.1)
        assertEquals(25.0, order.secondsLeft(2, pace.copy(file = times)), 0.0)
        assertEquals("the same for another pause setting", 25.0, order.secondsLeft(2, ListeningPace(pauses = PauseStyle.Long, file = times)), 0.0)
    }
}
