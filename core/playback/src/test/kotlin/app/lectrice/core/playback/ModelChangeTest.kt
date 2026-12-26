package app.lectrice.core.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Another voice model is only a gap in the reading. It takes seconds, and much can happen meanwhile. */
internal class ModelChangeTest : PlayerTest() {
    /** The other model isn't there before the gate opens. */
    private fun changeModel() = gate().also {
        voices.slow = it
        controller.modelChanged()
        settle()
        voices.slow = null
    }

    @Test
    fun `the reading goes on where it is then`() {
        open("a", 10)
        controller.play()
        val model = changeModel()
        assertFalse(player.playWhenReady)
        controller.next()
        controller.next()
        model.complete(Unit)
        settle()
        assertHeard("a", 12)
        assertTrue(player.playWhenReady)
    }

    @Test
    fun `it starts nothing that was paused before it or meanwhile`() {
        open("a", 10)
        changeModel().complete(Unit)
        settle()
        assertFalse("it didn't play", player.playWhenReady)
        for (pause in listOf(controller::pause, session::pause)) {
            controller.play()
            val model = changeModel()
            pause()
            model.complete(Unit)
            settle()
            assertFalse(player.playWhenReady)
        }
    }

    @Test
    fun `during a call the reading goes on after the call`() {
        open("a", 10)
        controller.play()
        val endCall = beginCall()
        changeModel().complete(Unit)
        settle()
        assertFalse("into the call", player.playWhenReady)
        endCall()
        assertTrue(player.playWhenReady)
    }

    private val others = listOf(controller::waitForNote to controller::goOnAfterNote, controller::waitForSample to controller::goOnAfterSample)

    @Test
    fun `a note or a sample that begins meanwhile holds the reading, too`() {
        open("a", 10)
        for ((begins, ends) in others) {
            controller.play()
            val model = changeModel()
            begins()
            model.complete(Unit)
            settle()
            assertFalse("into it", player.playWhenReady)
            ends()
            assertTrue(player.playWhenReady)
        }
    }

    @Test
    fun `whichever ends first, the reading goes on after the other one`() {
        open("a", 10)
        for ((begins, ends) in others) {
            controller.play()
            begins()
            val model = changeModel()
            ends()
            assertFalse("the model isn't there", player.playWhenReady)
            model.complete(Unit)
            settle()
            assertTrue(player.playWhenReady)
        }
    }

    @Test
    fun `it doesn't start what a note has ended for good`() {
        open("a", 10)
        for (decide in listOf(controller::next, controller::forgetNote)) {
            controller.play()
            controller.waitForNote()
            val model = changeModel()
            decide()
            model.complete(Unit)
            settle()
            assertFalse(player.playWhenReady)
        }
    }

    @Test
    fun `it changes nothing about a book that was opened meanwhile`() {
        open("a", 10)
        controller.play()
        val model = changeModel()
        open("b", 20)
        model.complete(Unit)
        settle()
        assertHeard("b", 20)
        assertFalse(player.playWhenReady)
    }

    @Test
    fun `another book takes over meanwhile - it plays, before and after the model is there`() {
        play("a", 10)
        val model = changeModel()
        assertFalse(player.playWhenReady)
        play("b", 20)
        model.complete(Unit)
        settle()
        assertHeard("b", 20)
        assertTrue(player.playWhenReady)
    }

    @Test
    fun `it begins and ends while another book is on its way - that one comes and plays`() {
        play("a", 10)
        val order = slow("b")
        listenTo("b", 20)
        settle()
        changeModel().complete(Unit)
        settle()
        assertHeard("a", 10)
        assertTrue(player.playWhenReady)
        order.complete(Unit)
        playsAt("b", 20)
    }
}
