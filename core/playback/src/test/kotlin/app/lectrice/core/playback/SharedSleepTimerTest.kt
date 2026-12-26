package app.lectrice.core.playback

import app.lectrice.core.model.PlaybackNotice
import app.lectrice.core.model.SleepRules
import app.lectrice.core.model.SleepTimer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** The sleep timer when another book is heard from now on, for each case that the web page runs, too. */
internal class SharedSleepTimerTest : PlayerTest() {
    private val told = CopyOnWriteArrayList<PlaybackNotice>()

    private fun timerOf(choice: Any, playedMs: Long): SleepTimer = when (choice) {
        "off" -> SleepTimer.Off
        "chapter" -> SleepTimer.EndOfChapter
        else -> SleepRules.ofMinutes(choice as Int).let { it.copy(remainingMs = it.remainingMs - playedMs) }
    }

    private fun check(case: JSONObject, way: String, bring: (hasChapters: Boolean) -> Unit) {
        controller.setSleepTimer(timerOf(case.get("choice"), case.getLong("playedMs")))
        told.clear()
        bring(case.getBoolean("hasChapters"))
        settle()
        arrive()
        val name = "${case.getString("name")}, $way"
        assertEquals(name, "b", state.documentId)
        val timer = state.sleep
        assertEquals(name, timerOf(case.get("after"), case.getLong("playedMs")), timer)
        assertEquals(name, if (case.isNull("minutesLeft")) null else case.getInt("minutesLeft"), (timer as? SleepTimer.Minutes)?.let(SleepRules::minutesLeft))
        assertEquals(name, if (case.isNull("says")) emptyList() else listOf(PlaybackNotice.NoChapters), told.toList())
    }

    @Test
    fun `it goes along with the reading`() {
        scope.launch(Dispatchers.Unconfined) { controller.notices.collect(told::add) }
        settle()
        val b = { hasChapters: Boolean -> if (hasChapters) book("b", 0, 100) else book("b") }
        for (case in sharedCases("sleep-timer.json").cases("books")) {
            listenTo("a", 10) { book("a", 0, 100) }
            arrive()
            check(case, "it took over") { hasChapters -> listenTo("b") { b(hasChapters) } }
            controller.stop()
            settle()

            look("a") { book("a", 0, 100) }
            arrive()
            check(case, "it was opened after a pause") { hasChapters -> look("b") { b(hasChapters) } }
            controller.stop()
            settle()
        }
    }
}
