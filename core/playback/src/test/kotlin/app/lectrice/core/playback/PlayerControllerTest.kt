package app.lectrice.core.playback

import android.content.Context
import android.os.Looper
import app.lectrice.core.model.AudioSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** The controller with Android's own player. The books play from their audiobooks, which needs no voice. */
@RunWith(RobolectricTestRunner::class)
class PlayerControllerTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val settings = FakeSettings().apply { sources += mapOf("a" to AudioSource.Audiobook, "b" to AudioSource.Audiobook) }
    private val audiobooks = FakeAudiobooks("a", "b")

    /** One for each audiobook that was loaded, in that order. */
    private val slicers = mutableListOf<FakeSlicer>()
    private val controller = testController(context, scope, settings, audiobooks) { FakeSlicer().also(slicers::add) }

    /** What the lock screen, a headset and a car talk to. */
    private val session by lazy { SentencePlayer(controller.player, controller::prepareToPlay, controller::onPausePressed, controller::previous) }
    private val sentence get() = controller.state.value.currentSentenceId

    @After
    fun end() {
        controller.player.release()
        scope.cancel()
    }

    private fun until(what: String, isDone: () -> Boolean) {
        val deadline = System.nanoTime() + WAIT_NS
        while (!isDone()) {
            check(System.nanoTime() < deadline) { "no $what" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun open(id: String, sentenceId: Int) {
        controller.open(book(id), sentenceId, play = false)
        until("book $id") { controller.state.value.documentId == id }
    }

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
        controller.setAudioSource(AudioSource.Generated)
        until("closed file") { slicers.single().openUri == null }
    }

    private fun lookUpSlowly(id: String) = CompletableDeferred<Unit>().also { audiobooks.slow[id] = it }

    private fun settle() = repeat(SETTLE_TURNS) {
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(5)
    }

    @Test
    fun `a book that takes long to load doesn't come after the one that was opened last`() {
        val lookUp = lookUpSlowly("a")
        controller.open(book("a"), 0, play = false)
        settle()
        controller.open(book("b"), 0, play = false)
        settle()
        lookUp.complete(Unit)
        settle()
        assertEquals("b", controller.state.value.documentId)
        assertEquals("b:0", controller.player.currentMediaItem?.mediaId)
    }

    @Test
    fun `of two books that load at the same time only the last one's audiobook stays open`() {
        val (lookUpOfA, lookUpOfB) = listOf("a", "b").map(::lookUpSlowly)
        controller.open(book("a"), 0, play = false)
        controller.open(book("b"), 0, play = false)
        settle()
        lookUpOfA.complete(Unit)
        settle()
        lookUpOfB.complete(Unit)
        until("book b") { controller.state.value.documentId == "b" }
        settle()
        assertEquals(1, slicers.count { !it.isEnded })
    }

    @Test
    fun `a book that was still loading doesn't come back after a stop`() {
        open("a", 0)
        val lookUp = lookUpSlowly("a")
        controller.setAudioSource(AudioSource.Audiobook)
        settle()
        controller.stop()
        lookUp.complete(Unit)
        settle()
        assertEquals(null, controller.state.value.documentId)
        assertTrue(slicers.all { it.isEnded })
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

    private companion object {
        const val WAIT_NS = 5_000_000_000L
        const val SETTLE_TURNS = 60
    }
}
