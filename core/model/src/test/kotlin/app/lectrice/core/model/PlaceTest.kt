package app.lectrice.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@Suppress("UNCHECKED_CAST")
private fun cases(file: Map<String, Any?>) = file.getValue("cases") as List<Map<String, Any?>>

private fun Any?.int(): Int = (this as Double).toInt()

/** The web page runs the same cases, on the same two rules. */
class SharedPlaceCasesTest {
    @Test
    fun `back after a jump`() {
        val file = sharedCases("jump-history.json")
        assertEquals(
            listOf("farJump", "settleSentences", "settleMs", "offerMs").map { file[it].int().toLong() },
            listOf(JumpHistory.FAR_JUMP_SENTENCES.toLong(), JumpHistory.SETTLE_SENTENCES.toLong(), JumpHistory.SETTLE_MS, JumpHistory.OFFER_MS),
        )
        for (case in cases(file)) {
            var nowMs = 0L
            val memory = PlaceMemory(wallMs = { nowMs }, elapsedMs = { nowMs })
            memory.onSound(true)
            var at = case["start"].int()
            var offers = false
            fun go(change: PlaceChange, to: Int) {
                val before = memory.jumps.arrival
                memory.onMove(change, at, to, everySentence, keepsPlaying = true)
                at = to
                offers = memory.jumps.arrival != before
            }
            @Suppress("UNCHECKED_CAST")
            for (event in case["events"] as List<Map<String, Any?>>) {
                offers = false
                event["jump"]?.let { go(PlaceChange.Jump, it.int()) }
                event["step"]?.let { go(PlaceChange.Step, at + it.int()) }
                repeat(event["play"]?.int() ?: 0) { go(PlaceChange.Heard, at + 1) }
                if (event["back"] == true) memory.jumps.backTo?.let { go(PlaceChange.Back, it) }
                nowMs += event["hear"]?.int() ?: 0
                if (memory.settlesInMs() == 0L) memory.settle()
            }
            assertEquals(case["name"] as String, listOf(case["at"].int(), case["backTo"]?.int(), case["offers"]), listOf(at, memory.jumps.backTo, offers))
        }
    }

    @Test
    fun `the step back after a long pause`() {
        val file = sharedCases("step-back.json")
        assertEquals(file["pauseMs"].int().toLong() to file["shortSentence"].int(), StepBack.LONG_PAUSE_MS to StepBack.SHORT_SENTENCE_CHARS)
        for (case in cases(file)) {
            val before = (case["before"] as List<*>).map { it.int() }
            val partStarts = (case["partStarts"] as List<*>).map { it.int() }
            val steps = StepBack.steps((case["pausedMs"] as Double?)?.toLong(), charsBefore = { before.getOrNull(it - 1) }, isPartStart = { it in partStarts })
            assertEquals(case["name"] as String, case["steps"].int(), steps)
        }
    }

    private companion object {
        val everySentence = order((0..500).map { LONG_TEXT })
    }
}

/** The rules as the player uses them: with its book, its clock and its sound. */
class PlaceMemoryTest {
    private var nowMs = 1_000_000L
    private val memory = PlaceMemory(wallMs = { nowMs }, elapsedMs = { nowMs })
    private val book = order(List(20) { LONG_TEXT })

    private fun heardFor(ms: Long) {
        memory.onSound(true)
        nowMs += ms
        memory.onSound(false)
    }

    private fun stepsAt(sentenceId: Int, order: PlaybackOrder = book, toc: List<TocEntry> = emptyList()) = memory.stepsBackAt(sentenceId, order, toc)

    @Test
    fun `five minutes after the sound stopped, play starts a sentence earlier, once`() {
        memory.openBook(heardAtMs = null)
        heardFor(60_000)
        nowMs += PAUSE_MS - 1
        assertEquals(0, stepsAt(10))
        nowMs += 1
        assertEquals(1, stepsAt(10))
        assertEquals("pressed again while the audio is prepared", 0, stepsAt(9))
    }

    @Test
    fun `the pause goes over a restart, and a clock set back is no pause`() {
        memory.openBook(heardAtMs = nowMs - PAUSE_MS)
        assertEquals(1, stepsAt(10))
        memory.openBook(heardAtMs = nowMs + PAUSE_MS)
        assertEquals(0, stepsAt(10))
        memory.openBook(heardAtMs = null)
        assertEquals("never heard", 0, stepsAt(10))
    }

    @Test
    fun `a move in silence takes the time away, one while it plays doesn't`() {
        memory.openBook(heardAtMs = nowMs)
        memory.onMove(PlaceChange.Step, 10, 11, book, keepsPlaying = true)
        assertEquals(nowMs, memory.heardAtMs)
        memory.onMove(PlaceChange.Step, 11, 12, book, keepsPlaying = false)
        assertNull(memory.heardAtMs)
        nowMs += PAUSE_MS
        assertEquals(0, stepsAt(12))
    }

    @Test
    fun `the sentence after a stop by the sleep timer counts as heard`() {
        memory.openBook(heardAtMs = null)
        heardFor(60_000)
        memory.onMove(PlaceChange.Heard, 10, 11, book, keepsPlaying = false)
        nowMs += PAUSE_MS
        assertEquals(1, stepsAt(11))
    }

    @Test
    fun `play after another voice, speed or a sample tries the sound, and only once it was heard the rule is back`() {
        memory.openBook(heardAtMs = nowMs - PAUSE_MS)
        memory.onSoundChanged()
        assertEquals(0, stepsAt(10))
        heardFor(1_000)
        nowMs += PAUSE_MS
        assertEquals(1, stepsAt(10))
    }

    @Test
    fun `changing the speed while it plays is no trial of the next play`() {
        memory.openBook(heardAtMs = null)
        memory.onSound(true)
        memory.onSoundChanged()
        memory.onSound(false)
        nowMs += PAUSE_MS
        assertEquals(1, stepsAt(10))
    }

    @Test
    fun `a chapter title that isn't read counts for the first sentence after it`() {
        val withoutTitle = PlaybackOrder(listOf(0, 1, 3, 4), document(List(5) { LONG_TEXT }))
        val toc = listOf(TocEntry(0, "2. Second", 1, sentenceId = 2, pageIndex = 1))
        memory.openBook(heardAtMs = nowMs - PAUSE_MS)
        assertEquals(0, stepsAt(3, withoutTitle, toc))
        assertEquals(1, stepsAt(4, withoutTitle, toc))
    }

    @Test
    fun `pauses don't count for settling, and a new jump starts it anew`() {
        memory.openBook(heardAtMs = null)
        memory.onMove(PlaceChange.Jump, 0, 10, book, keepsPlaying = false)
        assertNull("nothing plays", memory.settlesInMs())
        heardFor(20_000)
        nowMs += PAUSE_MS
        memory.onSound(true)
        assertEquals(10_000L, memory.settlesInMs())
        memory.onMove(PlaceChange.Jump, 10, 19, book, keepsPlaying = true)
        assertEquals(30_000L, memory.settlesInMs())
        assertEquals(0, memory.jumps.backTo)
    }

    @Test
    fun `another book has no way back, and its first jump is a new arrival`() {
        memory.onMove(PlaceChange.Jump, 0, 10, book, keepsPlaying = false)
        val arrival = memory.jumps.arrival
        memory.openBook(heardAtMs = null)
        assertNull(memory.jumps.backTo)
        assertEquals(arrival, memory.jumps.arrival)
    }

    private companion object {
        const val PAUSE_MS = 5 * 60_000L
    }
}

private const val LONG_TEXT = "The ferry left the harbour late, and nobody on board minded."

private fun document(texts: List<String>) = Document(
    id = "d",
    title = "The Ferry",
    pageCount = 1,
    cleanerVersion = 1,
    pages = emptyList(),
    toc = emptyList(),
    blocks = listOf(Block(0, BlockKind.Paragraph, null, 1, spoken = true, text = null, sentences = texts.mapIndexed { id, text -> Sentence(id, text, 1) }, cue = null)),
    lastSentenceId = null,
)

private fun order(texts: List<String>) = PlaybackOrder(texts.indices.toList(), document(texts))
