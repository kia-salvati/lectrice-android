package app.lectrice.core.playback

import app.lectrice.core.model.AudioSource
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal class PlayerControllerTest : PlayerTest() {
    /** In the middle of the sentence. */
    private fun halfWay() = controller.player.seekTo(controller.player.currentMediaItemIndex, SENTENCE_MS / 2)

    @Test
    fun `previous on the lock screen goes one sentence back, also from the middle of one`() {
        open("a", 10)
        halfWay()
        session.seekToPrevious()
        assertEquals(9, sentence)
        session.seekToPreviousMediaItem()
        assertEquals(8, sentence)
    }

    @Test
    fun `previous at the first sentence starts it again`() {
        open("a", 0)
        halfWay()
        session.seekToPrevious()
        assertEquals(0 to 0L, sentence to controller.player.currentPosition)
    }

    /** The player holds 50 sentences behind the one the book was opened at. */
    @Test
    fun `previous goes on past the part of the book that the player holds`() {
        open("a", 100)
        repeat(60) { session.seekToPrevious() }
        assertEquals(40, sentence)
    }

    @Test
    fun `next stays one sentence`() {
        open("a", 10)
        halfWay()
        session.seekToNext()
        assertEquals(11, sentence)
    }

    private fun play() {
        session.prepare()
        until("open file") { slicers.last().openUri != null }
    }

    @Test
    fun `another book lets go of the audiobook file`() {
        open("a", 0)
        play()
        settings.sources["b"] = AudioSource.Generated
        open("b", 0)
        until("closed file") { slicers.single().openUri == null }
    }

    @Test
    fun `the phone's own voice lets go of the audiobook file`() {
        open("a", 0)
        play()
        controller.setAudioSource("a", AudioSource.Generated)
        until("closed file") { slicers.single().openUri == null }
    }

    private fun lookUpSlowly(id: String) = CompletableDeferred<Unit>().also { audiobooks.slow[id] = it }

    @Test
    fun `a book that takes long to load doesn't come after the one that was opened last`() {
        val lookUp = lookUpSlowly("a")
        look("a")
        settle()
        look("b")
        settle()
        lookUp.complete(Unit)
        settle()
        assertEquals("b", controller.state.value.documentId)
        assertEquals("b:0", controller.player.currentMediaItem?.mediaId)
    }

    @Test
    fun `of two books that load at the same time only the last one's audiobook stays open`() {
        val (lookUpOfA, lookUpOfB) = listOf("a", "b").map(::lookUpSlowly)
        look("a")
        look("b")
        settle()
        lookUpOfA.complete(Unit)
        settle()
        lookUpOfB.complete(Unit)
        until("book b") { controller.state.value.documentId == "b" }
        settle()
        assertEquals(1, slicers.count { !it.isEnded })
    }

    @Test
    fun `a book that was still loading doesn't come back after it was removed`() {
        open("a", 0)
        val lookUp = lookUpSlowly("a")
        controller.setAudioSource("a", AudioSource.Audiobook)
        settle()
        stop()
        lookUp.complete(Unit)
        settle()
        assertEquals(null, controller.state.value.documentId)
        assertTrue(slicers.all { it.isEnded })
    }

    @Test
    fun `a book without a sentence that is read isn't played`() {
        useVoice("a", "b")
        library.footnotes["b"] = (0 until SENTENCES).toSet()
        play("a", 3)
        listenTo("b")
        until("book b") { state.documentId == "b" }
        settle()
        assertFalse(state.isPlaying || controller.player.playWhenReady)
    }

    @Test
    fun `the book waits for a sample and goes on after it`() {
        open("a", 10)
        controller.play()
        controller.waitForSample()
        assertFalse(controller.player.playWhenReady)
        controller.goOnAfterSample()
        assertTrue(controller.player.playWhenReady)
        assertEquals(10, sentence)
    }

    @Test
    fun `a book that was paused or moved during a sample, or didn't play before it, stays as it is`() {
        open("a", 10)
        controller.waitForSample()
        controller.goOnAfterSample()
        assertFalse("it didn't play", controller.player.playWhenReady)
        for (decide in listOf(controller::pause, controller::next, session::pause)) {
            controller.play()
            controller.waitForSample()
            decide()
            controller.goOnAfterSample()
            assertFalse(controller.player.playWhenReady)
        }
    }
}
