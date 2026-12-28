package app.lectrice.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

/** The core and the web page run the same cases. */
class PausesTest {
    private val pauses = sharedCases("pauses.json")
    private val timeLeft = sharedCases("time-left.json")

    private fun <T> Any?.byName(value: (Any?) -> T): Map<String, T> = (this as Map<*, *>).entries.associate { (name, own) -> name as String to value(own) }

    @Test
    fun `the numbers are those of the core`() {
        val quiet = PauseStyle.entries.associate { style -> style.id to PauseKind.entries.associate { it.name.lowercase() to style.quietMs(it) } }
        assertEquals(pauses["quietMs"].byName { it.byName { ms -> ms.int() } }, quiet)
        assertEquals(pauses["inTheClips"].byName { it.int() }.values.sum(), IN_THE_CLIPS_MS)
        assertEquals(timeLeft["charsPerSecond"].byName { it as Double }, PauseStyle.entries.associate { it.id to it.charsPerSecond })
    }

    /** What is read in one block, and every sentence has one letter: from the start of one to the start of the next it is that letter and the pause. */
    private class Case(case: Map<String, Any?>) {
        val name = case["name"] as String
        private val readSkipped = case["readSkipped"] as Boolean
        private val readFootnotes = case["readFootnotes"] as Boolean
        private var count = 0
        private val silent = mutableSetOf<Int>()

        private fun sentence(sign: Char) = Sentence(count++, "a", 1).also { if (sign == '-') silent += it.id }

        private val blocks = cases(case, "blocks").mapIndexed { id, block ->
            val kind = BlockKind.entries.single { it.name.equals(block["kind"] as String, ignoreCase = true) }
            val sentences = (block["sentences"] as String).map(::sentence)
            val hasCue = kind == BlockKind.Code || kind == BlockKind.Table
            Block(id, kind, null, 1, spoken = !hasCue && kind != BlockKind.Caption, null, sentences, if (hasCue) sentence('s') else null)
        }

        /** As the core's `playback_order` tells it. */
        private val read = blocks.flatMap { block ->
            when {
                block.kind == BlockKind.Footnote -> block.sentences.takeIf { readFootnotes }.orEmpty()
                block.spoken || readSkipped -> block.sentences
                else -> listOfNotNull(block.cue)
            }
        }.map { it.id } - silent

        val order = PlaybackOrder(read, Document("d", "Invented", 1, 1, emptyList(), emptyList(), blocks, null))
    }

    @Test
    fun `the pause after each sentence that is read`() {
        for (json in cases(pauses)) {
            val case = Case(json)
            val expected = (json["after"] as List<*>).map { pair -> (pair as List<*>).let { it[0].int() to it[1] as String? } }
            // Long has another length for each kind.
            val pace = ListeningPace(pauses = PauseStyle.Long)
            val letter = 1 / PauseStyle.Long.charsPerSecond
            val found = case.order.sentenceIds.map { id ->
                val pauseMs = Math.round((case.order.secondsBetween(id, case.order.stepFrom(id, 1), pace) - letter) * 1_000).toInt()
                id to if (pauseMs == 0) null else PauseKind.entries.single { PauseStyle.Long.addedMs(it) == pauseMs }.name.lowercase()
            }
            assertEquals(case.name, expected, found)
        }
    }

    @Test
    fun `how long a text takes`() {
        for (case in cases(timeLeft)) {
            val length = case["length"].byName { it.int().toLong() }.run { ReadingLength(getValue("chars"), getValue("sentenceBreaks"), getValue("paragraphBreaks"), getValue("titleBreaks")) }
            val pace = ListeningPace(PlaybackSpeed.fromPercent(case["speedPercent"].int()), checkNotNull(PauseStyle.byId(case["pauses"] as String)))
            assertEquals(case["name"] as String, case["seconds"] as Double, length.seconds(pace), 0.01)
        }
    }

    @Test
    fun `characters are counted as the core counts them`() {
        assertEquals(listOf(4L, 4L, 6L, 0L), listOf("lamp", "café", "🕯🕯 lit", "").map { ReadingLength.of(it, null).chars })
    }
}
