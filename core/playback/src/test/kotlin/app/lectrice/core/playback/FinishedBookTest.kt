package app.lectrice.core.playback

import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.BookPlace
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.ReadAloud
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

    private fun finish(id: String, end: Int = last) {
        play(id, end)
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

    // ---- A book that ends in notes ------------------------------------------------------------------------------

    private val notes = (last - 4..last).toSet()
    private val lastOfText = last - 5

    private fun endsInNotes(id: String, areRead: Boolean) {
        library.footnotes[id] = notes
        settings.update { it.copy(readAloud = ReadAloud(footnotes = areRead)) }
    }

    private fun readNotes(areRead: Boolean) {
        val readAloud = ReadAloud(footnotes = areRead)
        settings.update { it.copy(readAloud = readAloud) }
        controller.setReadAloud(readAloud)
        until("footnotes $areRead") { state.readAloud == readAloud }
        settle()
    }

    @Test
    fun `a book that was left in the notes at its end, or right before them, goes on there while they are read`() {
        useVoice("a")
        endsInNotes("a", areRead = true)
        for (place in listOf(lastOfText, lastOfText + 1, last - 1)) {
            library.places["a"] = BookPlace(place, heardAtMs = null)
            look("a")
            until("book") { state.documentId == "a" }
            assertEquals("$place", place to PlaybackStatus.Paused, sentence to state.status)
            listenTo("a")
            playsAt("a", place)
            play("b", 0)
            until("written") { library.saved.lastOrNull { it.first == "a" }?.second == place }
            controller.pause()
        }
    }

    @Test
    fun `a book that was left in notes that aren't read any more was read to its end`() {
        useVoice("a")
        endsInNotes("a", areRead = false)
        library.places["a"] = BookPlace(last - 2, heardAtMs = 1_000)
        look("a")
        until("book") { state.documentId == "a" }
        assertHeard("a", lastOfText)
        assertEquals(PlaybackStatus.Finished to false, state.status to player.playWhenReady)
        listenTo("a")
        playsAt("a", 0)
    }

    @Test
    fun `it isn't finished when only what comes before its last sentence was heard`() {
        useVoice("a")
        library.footnotes["a"] = setOf(last - 1)
        library.places["a"] = BookPlace(last - 1, heardAtMs = null)
        listenTo("a")
        playsAt("a", last)
    }

    @Test
    fun `notes that are read from now on come after the end of the text`() {
        useVoice("a")
        endsInNotes("a", areRead = false)
        finish("a", lastOfText)
        readNotes(true)
        assertHeard("a", lastOfText)
        assertEquals(PlaybackStatus.Paused, state.status)
        controller.play()
        playsAt("a", lastOfText)
        // The phone's sound can run ahead here, so another one of them may be there already.
        until("the notes") {
            passTime(20)
            sentence in notes
        }
    }

    @Test
    fun `who rests in notes that aren't read any more has finished the book`() {
        useVoice("a")
        endsInNotes("a", areRead = true)
        play("a", last - 2)
        controller.pause()
        readNotes(false)
        assertHeard("a", lastOfText)
        assertEquals(PlaybackStatus.Finished, state.status)
        controller.play()
        playsAt("a", 0)
    }

    @Test
    fun `who listens to notes that aren't read any more hears the end of the text, and not the book again`() {
        useVoice("a")
        endsInNotes("a", areRead = true)
        play("a", last - 2)
        readNotes(false)
        assertHeard("a", lastOfText)
        passTimeUntil(PlaybackStatus.Finished)
        assertHeard("a", lastOfText)
    }

    @Test
    fun `the way back to a book in notes that aren't read any more doesn't begin it again`() {
        useVoice("a", "b")
        endsInNotes("a", areRead = true)
        play("a", last - 2)
        play("b", 0)
        readNotes(false)
        controller.goBackToWaiting()
        playsAt("a", lastOfText)
    }
}
