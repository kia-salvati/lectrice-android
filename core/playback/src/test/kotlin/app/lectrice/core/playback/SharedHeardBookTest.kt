package app.lectrice.core.playback

import app.lectrice.core.model.PlaybackStatus
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** The player does what the rule says, for each case that the web page runs, too. */
internal class SharedHeardBookTest : PlayerTest() {
    private val cases = run {
        val folder = checkNotNull(System.getProperty("lectrice.sharedCases")) { "run through Gradle, which knows where the core's shared-cases are" }
        val all = JSONObject(File(folder, "heard-book.json").readText()).getJSONArray("cases")
        List(all.length(), all::getJSONObject)
    }

    @Test
    fun `which book is heard, and which one waits`() {
        for (case in cases) {
            controller.stop()
            controller.forgetWaiting()
            settle()
            library.places.clear()
            case.optJSONObject("heard")?.let(::bring)
            check(case)
        }
    }

    private fun JSONObject.id(name: String) = getString(name).lowercase()

    private fun bring(heard: JSONObject) {
        look(heard.id("book"))
        until("the heard book") { state.documentId == heard.id("book") }
        val wasPlayed = heard.getBoolean("played")
        if (wasPlayed) controller.play()
        when (heard.getString("is")) {
            "playing" -> passTimeUntil(PlaybackStatus.Playing)
            "preparing" -> assertEquals(PlaybackStatus.Preparing, state.status)
            "waiting" -> controller.waitForNote()
            "paused" -> controller.pause()
            "finished" -> {
                controller.jumpTo(SENTENCES - 1)
                passTimeUntil(PlaybackStatus.Finished)
            }
        }
        assertEquals(wasPlayed, state.wasPlayed)
    }

    private fun check(case: JSONObject) {
        val name = case.getString("name")
        val plays = recordPlays()
        val played = player.playWhenReady
        val wasListenedTo = state.isListenedTo
        val does = case.getJSONObject("does")
        val opened = does.id(does.keys().next())
        if (does.has("open")) look(opened) else listenTo(opened)
        settle()
        arrive()

        val after = case.getJSONObject("after")
        assertEquals(name, after.id("heard"), state.documentId)
        assertEquals(name, state.documentId, player.currentMediaItem?.mediaId?.substringBefore(':'))
        if (after.isNull("starts")) {
            assertEquals("$name: it goes on as it was", emptyList<Boolean>() to wasListenedTo, plays to state.isListenedTo)
        } else {
            assertEquals(name, after.getBoolean("starts"), player.playWhenReady)
            // From one that plays to the next one nothing is paused.
            assertEquals(name, if (after.getBoolean("starts") == played) emptyList() else listOf(!played), plays.toList())
        }

        val waits = case.optJSONObject("waits")
        assertEquals("waits: $name", waits?.id("book"), controller.waiting.value?.documentId)
        if (waits == null) return
        controller.goBackToWaiting()
        settle()
        arrive()
        assertEquals("back: $name", waits.id("book") to waits.getBoolean("goBackPlays"), state.documentId to player.playWhenReady)
        assertEquals("only once", null, controller.waiting.value)
    }
}
