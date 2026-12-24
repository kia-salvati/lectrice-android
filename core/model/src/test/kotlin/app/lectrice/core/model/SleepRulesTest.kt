package app.lectrice.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

/** The web page runs the same cases. */
class SleepRulesTest {
    private val file = sharedCases("sleep-timer.json")

    private fun timerOf(case: Map<String, Any?>): SleepTimer = when (val choice = case["choice"]) {
        "off" -> SleepTimer.Off
        "chapter" -> SleepTimer.EndOfChapter
        else -> SleepRules.ofMinutes(choice.int()).let { it.copy(remainingMs = (it.remainingMs - case["playedMs"].int()).coerceAtLeast(0)) }
    }

    @Test
    fun `when playback stops, and the minutes that are left`() {
        for (case in cases(file)) {
            val timer = timerOf(case)
            val stops = SleepRules.stopsAfterSentence(timer, sentenceLeftMs = case["sentenceLeft"]?.int()?.toLong() ?: 0, next = case["next"]?.int(), chapterEnd = case["chapterEnd"]?.int())
            val minutesLeft = (timer as? SleepTimer.Minutes)?.let(SleepRules::minutesLeft)
            assertEquals(case["name"] as String, listOf(case["minutesLeft"]?.int(), case["stopsHere"]), listOf(minutesLeft, stops))
        }
    }

    @Test
    fun `the choices, and how the last sentence fades`() {
        assertEquals((file["minutes"] as List<*>).map { it.int() } to file["fadeMs"].int().toLong(), SleepRules.MINUTES to SleepRules.FADE_MS)
        for (case in cases(file, "fade")) {
            val volume = SleepRules.fadeVolume(case["leftMs"].int().toLong(), case["spanMs"].int().toLong())
            assertEquals(case["name"] as String, (case["volume"] as Double).toFloat(), volume, 0f)
        }
    }
}
