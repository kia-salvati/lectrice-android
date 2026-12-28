package app.lectrice.core.playback

import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.PauseStyle
import app.lectrice.core.model.VoiceSampleState
import app.lectrice.core.model.VoiceSampleState.Phase
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** One voice at a time: the book waits for a sample, and always goes on after it. */
@OptIn(ExperimentalCoroutinesApi::class)
class VoiceSamplesTest {
    private val sound = FakeSound()
    private val book = FakeBook()

    /** What the core was asked to say, and how many sentences it has made. */
    private val asked = mutableListOf<Pair<String, PauseStyle?>>()
    private var sentences = 0

    /** The core takes a second for a sentence, and can only be stopped after it. It fails with [BROKEN]. */
    private suspend fun clip(voiceId: String, pauses: PauseStyle?): ByteArray? = try {
        asked += voiceId to pauses
        repeat(if (pauses == null) 1 else 4) {
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                delay(MAKE_MS)
                if (voiceId == BROKEN) throw LectriceError(ErrorName.Internal)
                sentences++
            }
        }
        byteArrayOf(1)
    } catch (_: LectriceError) {
        null
    }

    private fun TestScope.samples() = VoiceSamples(
        ::clip,
        sound,
        book,
        backgroundScope,
        StandardTestDispatcher(testScheduler),
    )

    private fun TestScope.make() {
        advanceTimeBy(MAKE_MS)
        runCurrent()
    }

    @Test
    fun `the book waits while a sample plays and goes on after it`() = runTest {
        val samples = samples()
        samples.play("af_bella")
        runCurrent()
        assertEquals(VoiceSampleState("af_bella", Phase.Loading), samples.state.value)
        assertTrue("it reads on while the clip is made", book.isPlaying)
        make()
        assertEquals(VoiceSampleState("af_bella", Phase.Playing), samples.state.value)
        assertFalse(book.isPlaying)
        sound.end()
        assertTrue(book.isPlaying)
        assertEquals(VoiceSampleState(), samples.state.value)
    }

    @Test
    fun `a paused book stays paused`() = runTest {
        book.plays.value = false
        samples().play("af_bella")
        make()
        sound.end()
        assertFalse(book.isPlaying)
    }

    @Test
    fun `a second sample that can't be made doesn't leave the book waiting`() = runTest {
        val samples = samples()
        samples.play("af_bella")
        make()
        samples.play(BROKEN)
        make()
        assertTrue(book.isPlaying)
        assertEquals(VoiceSampleState(), samples.state.value)
    }

    @Test
    fun `between two samples the book keeps waiting`() = runTest {
        val samples = samples()
        samples.play("af_bella")
        make()
        samples.play("bf_emma")
        runCurrent()
        assertFalse(book.isPlaying)
        make()
        sound.end()
        assertTrue(book.isPlaying)
    }

    @Test
    fun `one that fails when another was asked for already doesn't end that one`() = runTest {
        val samples = samples()
        samples.play("af_bella")
        make()
        samples.play(BROKEN)
        advanceTimeBy(MAKE_MS / 2)
        samples.play("bf_emma")
        advanceTimeBy(MAKE_MS / 2)
        runCurrent()
        assertEquals(VoiceSampleState("bf_emma", Phase.Loading), samples.state.value)
        assertFalse("the book goes on between two samples", book.isPlaying)
        make()
        assertEquals(VoiceSampleState("bf_emma", Phase.Playing), samples.state.value)
        sound.end()
        assertTrue(book.isPlaying)
    }

    @Test
    fun `leaving stops the sample and the book goes on`() = runTest {
        val samples = samples()
        samples.play("af_bella")
        make()
        samples.stop()
        assertTrue(book.isPlaying)
        assertFalse(sound.isPlaying)
        assertEquals(VoiceSampleState(), samples.state.value)
    }

    @Test
    fun `left while its clip is made, a sample is never heard`() = runTest {
        val samples = samples()
        samples.play("af_bella")
        runCurrent()
        samples.stop()
        make()
        assertTrue(book.isPlaying)
        assertFalse(sound.isPlaying)
        assertEquals(VoiceSampleState(), samples.state.value)
    }

    @Test
    fun `play on the lock screen ends the sample, so that two voices never speak at once`() = runTest {
        samples().play("af_bella")
        make()
        book.plays.value = true
        runCurrent()
        assertFalse(sound.isPlaying)
        assertTrue(book.isPlaying)
    }

    @Test
    fun `with pauses it is the sample of these pauses, and not the one of its voice`() = runTest {
        val samples = samples()
        samples.play("af_bella", PauseStyle.Long)
        runCurrent()
        assertEquals(listOf("af_bella" to PauseStyle.Long), asked)
        samples.state.value.run {
            assertEquals(listOf(Phase.Idle, Phase.Idle, Phase.Loading), PauseStyle.entries.map(::phaseOf))
            assertEquals(Phase.Idle, phaseOf("af_bella"))
        }
        repeat(4) { make() }
        assertEquals(Phase.Playing, samples.state.value.phaseOf(PauseStyle.Long))
        assertFalse(book.isPlaying)
        samples.play("af_bella")
        runCurrent()
        samples.state.value.run { assertEquals(Phase.Loading to Phase.Idle, phaseOf("af_bella") to phaseOf(PauseStyle.Long)) }
        make()
        sound.end()
        assertTrue(book.isPlaying)
    }

    @Test
    fun `nothing more is made of a sample that nobody waits for`() = runTest {
        val samples = samples()
        samples.play("af_bella", PauseStyle.Natural)
        make()
        samples.stop()
        repeat(4) { make() }
        assertEquals("the sentence that was begun, and no other", 2, sentences)
        samples.play("af_bella", PauseStyle.Natural)
        make()
        samples.play("af_bella", PauseStyle.Short)
        repeat(4) { make() }
        assertEquals("another one was asked for", 2 + 2 + 4, sentences)
        assertTrue(sound.isPlaying)
    }

    private class FakeSound : SampleSound {
        private var onEnd: (() -> Unit)? = null
        val isPlaying get() = onEnd != null

        override fun play(wav: ByteArray, onEnd: () -> Unit) {
            this.onEnd = onEnd
        }

        override fun stop() {
            onEnd = null
        }

        fun end() = checkNotNull(onEnd).also { onEnd = null }()
    }

    /** The rules of the real one ([app.lectrice.core.model.NotePause]) in short. */
    private class FakeBook : WaitingBook {
        val plays = MutableStateFlow(true)
        private var isWaiting = false
        val isPlaying get() = plays.value

        override fun waitForSample() {
            if (plays.value) isWaiting = true
            plays.value = false
        }

        override fun goOnAfterSample() {
            if (isWaiting) plays.value = true
            isWaiting = false
        }

        override suspend fun awaitPlay() {
            plays.first { it }
        }
    }

    private companion object {
        const val MAKE_MS = 1_000L
        const val BROKEN = "broken"
    }
}
