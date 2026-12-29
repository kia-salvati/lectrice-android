package app.lectrice.core.playback

import app.lectrice.core.data.ModelSpec
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.PlaybackNotice
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.SleepTimer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/** What happens while another book is about to take over: nobody is surprised by a voice, and nothing is read into a call or a note. */
internal class TakeoverTest : PlayerTest() {
    /** The book "b" is to be heard; it comes as soon as the gate opens. */
    private fun takeOver(): CompletableDeferred<Unit> {
        val order = slow("b")
        listenTo("b", 20)
        settle()
        return order
    }

    private fun comes(order: CompletableDeferred<Unit>) {
        order.complete(Unit)
        arrive()
        settle()
        assertHeard("b", 20)
    }

    private fun staysOut(order: CompletableDeferred<Unit>) {
        assertEquals(null, state.onItsWay)
        order.complete(Unit)
        settle()
        assertEquals("a", state.documentId)
        assertFalse(player.playWhenReady)
    }

    // ---- Silence is wanted --------------------------------------------------------------------------------------

    @Test
    fun `pause, a pulled headset or lost sound takes it back`() {
        for (silence in listOf<() -> Unit>(controller::pause, session::pause, ::pullOutHeadset, ::loseSound)) {
            play("a", 10)
            val order = takeOver()
            silence()
            staysOut(order)
        }
    }

    @Test
    fun `it is taken back also while the book before is at rest`() {
        play("a", 10)
        for (silence in listOf<() -> Unit>(controller::pause, session::pause, ::pullOutHeadset)) {
            controller.pause()
            val order = takeOver()
            silence()
            staysOut(order)
        }
    }

    /** The player tells the same reason for a pause only once. */
    @Test
    fun `a headset that is pulled out again takes it back, too`() {
        play("a", 10)
        pullOutHeadset()
        val order = takeOver()
        pullOutHeadset()
        staysOut(order)
    }

    /** The player tells of the lost sound once more, whenever it is told to pause after that. */
    @Test
    fun `sound that was lost earlier doesn't take it back`() {
        play("a", 10)
        loseSound()
        comes(takeOver())
        assertTrue(player.playWhenReady)
        assertEquals("a", controller.waiting.value?.documentId)
    }

    @Test
    fun `after that a headset still takes it back, and sound that is lost anew`() {
        for (silence in listOf<() -> Unit>(::pullOutHeadset, ::loseSound)) {
            play("a", 10)
            loseSound()
            play("a", 10)
            if (silence == ::pullOutHeadset) loseSound()
            val order = takeOver()
            silence()
            staysOut(order)
        }
    }

    @Test
    fun `a headset that is pulled out before the very first book is there`() {
        val order = takeOver()
        pullOutHeadset()
        order.complete(Unit)
        settle()
        assertEquals(null, state.documentId)
    }

    @Test
    fun `it is taken back while the text still loads`() {
        play("a", 10)
        val text = gate()
        listenTo("b") {
            text.await()
            book("b")
        }
        settle()
        controller.pause()
        staysOut(text)
    }

    /** The one before is what somebody wanted back, with or without its voice. */
    @Test
    fun `pause on the way back - the book before comes, paused`() {
        play("a", 10)
        play("b", 20)
        val order = slow("a")
        controller.goBackToWaiting()
        controller.pause()
        order.complete(Unit)
        arrive()
        settle()
        assertHeard("a", 10)
        assertFalse(player.playWhenReady)
    }

    // ---- Calls --------------------------------------------------------------------------------------------------

    @Test
    fun `in a call it comes in and speaks after the call`() {
        play("a", 10)
        val endCall = beginCall()
        val plays = recordPlays()
        comes(takeOver())
        assertTrue("the call goes on", player.playWhenReady && state.isInterrupted)
        endCall()
        assertTrue("after it", player.playWhenReady && !state.isInterrupted)
        assertEquals(emptyList<Boolean>(), plays)
    }

    // ---- Notes and samples --------------------------------------------------------------------------------------

    private val waits = listOf(controller::waitForNote to controller::goOnAfterNote, controller::waitForSample to controller::goOnAfterSample)

    @Test
    fun `it takes over from a book that waits, and the end of that starts nothing`() {
        for ((begins, ends) in waits) {
            play("a", 10)
            begins()
            assertEquals(PlaybackStatus.Paused to true, state.status to state.isListenedTo)
            comes(takeOver())
            assertTrue(player.playWhenReady)
            assertFalse(state.isWaiting)
            controller.pause()
            ends()
            assertFalse(player.playWhenReady)
            controller.goBackToWaiting()
            arrive()
            settle()
            assertHeard("a", 10)
            assertTrue("it would have gone on", player.playWhenReady)
        }
    }

    @Test
    fun `back to a paused book from one that waits - the end of that starts nothing either`() {
        for ((begins, ends) in waits) {
            play("a", 10)
            controller.pause()
            play("b", 20)
            begins()
            controller.goBackToWaiting()
            arrive()
            settle()
            assertHeard("a", 10)
            assertFalse(state.isListenedTo)
            ends()
            assertFalse(player.playWhenReady)
        }
    }

    @Test
    fun `a note or a sample that ends meanwhile lets the book before go on until then`() {
        for ((begins, ends) in waits) {
            play("a", 10)
            begins()
            val order = takeOver()
            ends()
            assertHeard("a", 10)
            assertTrue(player.playWhenReady)
            comes(order)
            assertTrue(player.playWhenReady)
        }
    }

    @Test
    fun `a note that is begun meanwhile isn't read into`() {
        for (rest in listOf<() -> Unit>({}, controller::pause)) {
            play("a", 10)
            rest()
            val order = takeOver()
            controller.waitForNote()
            comes(order)
            assertFalse(player.playWhenReady)
            assertTrue(state.isWaiting && state.wasPlayed)
            controller.goOnAfterNote()
            assertTrue(player.playWhenReady)
        }
    }

    @Test
    fun `play is pressed while a note is open - the book doesn't wait for it`() {
        val order = slow("b")
        look("b")
        settle()
        controller.waitForNote()
        listenTo("b", 20)
        comes(order)
        assertTrue(player.playWhenReady)
    }

    @Test
    fun `a note that was begun and closed meanwhile holds nothing`() {
        for (close in listOf(controller::goOnAfterNote, controller::forgetNote)) {
            play("a", 10)
            val order = takeOver()
            controller.waitForNote()
            close()
            comes(order)
            assertTrue(player.playWhenReady)
        }
    }

    // ---- The sleep timer ----------------------------------------------------------------------------------------

    private val told = CopyOnWriteArrayList<PlaybackNotice>()

    private fun hearNotices() = scope.launch(Dispatchers.Unconfined) { controller.notices.collect(told::add) }

    private val minutesLeft get() = (state.sleep as SleepTimer.Minutes).remainingMs

    @Test
    fun `its minutes go on`() {
        play("a", 10)
        controller.setSleepTimer(SleepTimer.Minutes(5, 300_000))
        passTimeUntil(PlaybackStatus.Playing)
        passTime(1_000)
        comes(takeOver())
        val left = minutesLeft
        // Between two sentences nothing is heard for a moment.
        assertTrue("a second was heard, and $left ms are left", left in 298_900..299_900)
        controller.goBackToWaiting()
        arrive()
        assertEquals("nothing of the other book was heard", left, minutesLeft)
        passTimeUntil(PlaybackStatus.Playing)
        passTime(1_000)
        controller.pause()
        assertTrue("another second, and $minutesLeft ms are left", minutesLeft in left - 1_100..left - 100)
        look("c")
        until("book c") { state.documentId == "c" }
        assertTrue("also when one is only opened", state.sleep is SleepTimer.Minutes)
        stop()
        assertEquals("its book is removed", SleepTimer.Off, state.sleep)
    }

    @Test
    fun `the end of the chapter is the end of the new book's chapter`() {
        controller.listenTo("a", 10) { book("a", 0, 100) }
        arrive()
        controller.setSleepTimer(SleepTimer.EndOfChapter)
        controller.listenTo("b", 20) { book("b", 0, 21, 100) }
        arrive()
        assertEquals(SleepTimer.EndOfChapter, state.sleep)
        until("the end of the chapter") {
            passTime(100)
            !player.playWhenReady
        }
        assertHeard("b", 21)
        assertEquals(SleepTimer.Off, state.sleep)
    }

    @Test
    fun `a book without chapters turns the timer off that waits for the end of one, and says so`() {
        hearNotices()
        controller.listenTo("a", 10) { book("a", 0, 100) }
        arrive()
        controller.setSleepTimer(SleepTimer.EndOfChapter)
        comes(takeOver())
        assertEquals(SleepTimer.Off, state.sleep)
        assertEquals(listOf(PlaybackNotice.NoChapters), told)
        assertTrue(player.playWhenReady)
    }

    @Test
    fun `its last seconds end with the first sentence of the next book`() {
        play("a", 10)
        controller.setSleepTimer(SleepTimer.Minutes(1, 500))
        comes(takeOver())
        passTimeUntil(PlaybackStatus.Paused)
        assertHeard("b", 21)
        assertEquals(SleepTimer.Off to 1f, state.sleep to controller.player.volume)
    }

    @Test
    fun `it fires while the next book is on its way - that one doesn't read all night`() {
        controller.listenTo("a", 10) { book("a", 0, 11, 100) }
        arrive()
        controller.setSleepTimer(SleepTimer.EndOfChapter)
        val order = takeOver()
        until("the end of the chapter") {
            passTime(100)
            !player.playWhenReady
        }
        staysOut(order)
        assertEquals("the next time it starts there", 11, sentence)
    }

    // ---- What is told -------------------------------------------------------------------------------------------

    @Test
    fun `a sentence that is left out is told on any screen`() {
        hearNotices()
        useVoice("a")
        speech.instead = { if (it.sentenceId == 10u) throw LectriceError(ErrorName.SpeechSynthesisFailed) else null }
        // It is waited for until the test has seen it: here a sentence is over after a few ms of the computer's time, whatever the clock says.
        val next = gate().also { speech.slow[Spoken(11, ModelSpec.Fast)] = it }
        listenTo("a", 10)
        until("the next sentence") {
            passTime(100)
            sentence == 11
        }
        assertEquals(listOf(PlaybackNotice.SentenceLeftOut), told)
        next.complete(Unit)
        passTimeUntil(PlaybackStatus.Playing)
    }

    /** The error is there already, and nobody has looked at it yet. */
    @Test
    fun `a book that is taken back just when it can't be loaded isn't told`() {
        hearNotices()
        play("a", 10)
        val order = takeOver()
        order.completeExceptionally(LectriceError(ErrorName.StorageFailed))
        Thread.sleep(100)
        controller.pause()
        settle()
        assertEquals(emptyList<PlaybackNotice>(), told)
        assertHeard("a", 10)
    }

    /** The state is read on other threads, too: no moment may look as if nobody listened. */
    @Test
    fun `a book that waits is listened to from the first moment to the last`() {
        play("a", 10)
        val seen = CopyOnWriteArrayList<Boolean>()
        scope.launch(Dispatchers.Unconfined) { controller.state.collect { seen += it.isListenedTo } }
        controller.waitForNote()
        controller.goOnAfterNote()
        assertTrue(player.playWhenReady)
        assertFalse(false in seen)
    }

    /** Nothing starts it any more, so the next book that is opened may take its place. */
    @Test
    fun `a book isn't listened to any more as soon as nothing will start it`() {
        play("a", 10)
        for (ends in listOf(controller::forgetNote, session::pause, controller::next)) {
            controller.play()
            controller.waitForNote()
            assertTrue(state.isListenedTo)
            ends()
            assertFalse(state.isListenedTo)
        }
        controller.play()
        controller.waitForNote()
        controller.noteOutOfSight()
        ShadowSystemClock.advanceBy(Duration.ofMinutes(3))
        assertTrue("the note is still open", state.isListenedTo)
        controller.noteInSight()
        assertFalse("away for too long", state.isListenedTo)
    }
}
