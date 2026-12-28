package app.lectrice.core.playback

import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.BookPlace
import app.lectrice.core.model.PlaybackStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** A book that was read to its end is read from the beginning by the next Play, wherever that is pressed, and only then. */
internal class FinishedBookTest : PlayerTest() {
    private val last = SENTENCES - 1

    private fun wasReadToItsEnd(id: String) {
        library.places[id] = BookPlace(last, heardAtMs = 1_000)
    }

    private fun assertFinished(id: String) {
        assertHeard(id, last)
        assertEquals(PlaybackStatus.Finished to false, state.status to player.playWhenReady)
    }

    private fun finish(id: String) {
        play(id, last)
        passTimeUntil(PlaybackStatus.Finished)
    }

    @Test
    fun `Play on its card or its row after a restart`() {
        wasReadToItsEnd("a")
        listenTo("a")
        playsAt("a", 0)
    }

    @Test
    fun `Play in its reader after a restart`() {
        wasReadToItsEnd("a")
        look("a")
        until("book") { state.documentId == "a" }
        assertFinished("a")
        listenTo("a")
        playsAt("a", 0)
    }

    @Test
    fun `Play on a headset, or in the small player, after a restart`() {
        wasReadToItsEnd("a")
        settings.update { it.copy(lastPlayedDocumentId = "a") }
        scope.launch(Dispatchers.Main) { controller.bringBack() }
        until("book") { state.documentId == "a" }
        arrive()
        assertFinished("a")
        session.play()
        playsAt("a", 0)
    }

    @Test
    fun `it ends where what is read ends`() {
        useVoice("a")
        library.footnotes["a"] = setOf(last)
        library.places["a"] = BookPlace(last - 1, heardAtMs = 1_000)
        listenTo("a")
        playsAt("a", 0)
    }

    @Test
    fun `a book that was left one sentence before its end goes on there`() {
        library.places["a"] = BookPlace(last - 1, heardAtMs = null)
        listenTo("a")
        playsAt("a", last - 1)
    }

    @Test
    fun `its last sentence is read when that one is pressed`() {
        wasReadToItsEnd("a")
        listenTo("a", last)
        playsAt("a", last)
    }

    @Test
    fun `paused in the last sentence it goes on there`() {
        play("a", last)
        controller.pause()
        settle()
        assertEquals(PlaybackStatus.Paused, state.status)
        session.play()
        playsAt("a", last)
    }

    @Test
    fun `the way back to a book leads to where it was, in its last sentence or behind it`() {
        play("a", last)
        play("b", 0)
        controller.goBackToWaiting()
        playsAt("a", last)

        controller.waitForNote()
        listenTo("b", 0)
        playsAt("b", 0)
        controller.goBackToWaiting()
        arrive()
        settle()
        assertHeard("a", last)
        assertFalse("it isn't finished", state.status == PlaybackStatus.Finished)
    }

    @Test
    fun `the way back to a finished book leads to its end, and Play there to its beginning`() {
        finish("a")
        play("b", 0)
        controller.goBackToWaiting()
        until("book") { state.documentId == "a" }
        settle()
        assertFinished("a")
        controller.play()
        playsAt("a", 0)
    }

    @Test
    fun `another sound for a finished book leaves it finished`() {
        useVoice()
        finish("a")
        controller.setAudioSource("a", AudioSource.Generated)
        until("source") { state.source == AudioSource.Generated }
        settle()
        assertFinished("a")
        controller.play()
        playsAt("a", 0)
    }

    @Test
    fun `a new book of one sentence isn't finished before it was read`() {
        useVoice("a")
        library.texts["a"] = book("a").let { it.copy(blocks = it.blocks.take(1)) }
        look("a")
        until("book") { state.documentId == "a" }
        assertEquals(PlaybackStatus.Paused, state.status)
    }
}
