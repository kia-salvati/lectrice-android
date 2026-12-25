package app.lectrice.core.playback

import app.lectrice.core.model.AppSettings
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.SettingsStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The core's one plan: a request that plans ahead replaces it, and only a stop for its own book ends it. */
private class FakeCore : ReadAheadCalls {
    /** The book whose next sentences are still being made. */
    var madeAhead: String? = null
    var asked = 0
    val minutes = mutableListOf<UInt>()

    override suspend fun setMinutes(minutes: UInt) {
        this.minutes += minutes
    }

    override suspend fun stop(documentId: String) {
        if (madeAhead == documentId) madeAhead = null
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ReadAheadControllerTest {
    private val core = FakeCore()
    private lateinit var readAhead: ReadAheadController

    private fun TestScope.controller() = ReadAheadController(core, Settings, MutableStateFlow(1L), backgroundScope, { testScheduler.currentTime }, planAgain = { ask() })

    private fun reading(test: suspend TestScope.() -> Unit) = runTest {
        readAhead = controller()
        readAhead.onAppInFront(true)
        readAhead.onBook(BOOK)
        readAhead.onReading(Reading.UnderWay)
        ask()
        runCurrent()
        assertEquals(BOOK, core.madeAhead)
        test()
    }

    /** The player asks for its next sentence, as it does while playing and, until it has a few, while paused. */
    private fun ask(documentId: String = BOOK, meanwhile: () -> Unit = {}) = readAhead.speak(documentId) { planAhead ->
        core.asked++
        meanwhile()
        if (planAhead) core.madeAhead = documentId
    }

    private fun TestScope.after(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun `paused and then left, nothing more is made ahead`() = reading {
        readAhead.onReading(Reading.Stopped)
        after(5_000)
        assertEquals(BOOK, core.madeAhead)
        readAhead.onAppInFront(false)
        runCurrent()
        assertEquals(null, core.madeAhead)
        ask()
        assertEquals(null, core.madeAhead)
        assertEquals(AheadMode.Off, readAhead.modes.value)
    }

    @Test
    fun `left while it plays, it goes on, and a pause from the notification ends it at once`() = reading {
        readAhead.onAppInFront(false)
        after(3_600_000)
        assertEquals(BOOK, core.madeAhead)
        assertEquals(AheadMode.Full, readAhead.modes.value)
        readAhead.onReading(Reading.Stopped)
        runCurrent()
        assertEquals(null, core.madeAhead)
    }

    @Test
    fun `paused with the app open, it goes on for a minute`() = reading {
        readAhead.onReading(Reading.Stopped)
        after(59_000)
        assertEquals(BOOK, core.madeAhead)
        after(1_001)
        assertEquals(null, core.madeAhead)
        ask()
        assertEquals(null, core.madeAhead)
    }

    @Test
    fun `back in the app nothing is made until somebody listens`() = reading {
        readAhead.onReading(Reading.Stopped)
        readAhead.onAppInFront(false)
        after(10_000)
        readAhead.onAppInFront(true)
        runCurrent()
        assertEquals(null, core.madeAhead)
        readAhead.onReading(Reading.UnderWay)
        assertEquals("at once, before the player asks for its next sentence", BOOK, core.madeAhead)
    }

    @Test
    fun `a short pause with the app open keeps the plan as it is`() = reading {
        readAhead.onReading(Reading.Stopped)
        after(10_000)
        core.asked = 0
        readAhead.onReading(Reading.UnderWay)
        assertEquals(0 to BOOK, core.asked to core.madeAhead)
    }

    @Test
    fun `a book that was only opened is left like a paused one`() = runTest {
        readAhead = controller()
        readAhead.onAppInFront(true)
        readAhead.onBook(BOOK)
        assertEquals(AheadMode.Full, readAhead.modes.value)
        readAhead.onAppInFront(false)
        assertEquals(AheadMode.Off, readAhead.modes.value)
    }

    @Test
    fun `started from a headset with the app closed, it makes speech ahead`() = runTest {
        readAhead = controller()
        readAhead.onBook(BOOK)
        readAhead.onReading(Reading.UnderWay)
        ask()
        assertEquals(BOOK, core.madeAhead)
        assertTrue(10u in core.minutes.also { runCurrent() })
    }

    /** A word from the navigation must not cost the reserve. */
    @Test
    fun `a short call changes nothing, a long one ends it after a minute, and it goes on after the call`() = reading {
        readAhead.onAppInFront(false)
        readAhead.onReading(Reading.Interrupted)
        after(59_000)
        assertEquals(BOOK, core.madeAhead)
        after(1_001)
        assertEquals(null, core.madeAhead)
        readAhead.onReading(Reading.UnderWay)
        assertEquals(BOOK, core.madeAhead)
    }

    @Test
    fun `paused during a call with the app left, it ends at once`() = reading {
        readAhead.onAppInFront(false)
        readAhead.onReading(Reading.Interrupted)
        after(1_000)
        readAhead.onReading(Reading.Stopped)
        runCurrent()
        assertEquals(null, core.madeAhead)
    }

    @Test
    fun `the sleep timer ends it at once`() = reading {
        readAhead.onSleepTimerFired()
        readAhead.onReading(Reading.Stopped)
        runCurrent()
        assertEquals(null, core.madeAhead)
    }

    /** The request was on its way (it waited for the computer, or for the book) when the reading ended. */
    @Test
    fun `a sentence asked for before the stop doesn't start it again`() = reading {
        ask(meanwhile = {
            readAhead.onReading(Reading.Stopped)
            readAhead.onAppInFront(false)
            runCurrent()
        })
        runCurrent()
        assertEquals(null, core.madeAhead)
    }

    @Test
    fun `a sentence of the book before doesn't bring its plan back`() = reading {
        ask(meanwhile = {
            readAhead.onReading(Reading.Stopped)
            readAhead.onBook(OTHER)
            runCurrent()
        })
        runCurrent()
        assertEquals(null, core.madeAhead)
    }

    private object Settings : SettingsStore {
        override val settings = MutableStateFlow(AppSettings())
        override fun update(change: (AppSettings) -> AppSettings) = Unit
        override fun audioSource(documentId: String) = AudioSource.Generated
        override fun setAudioSource(documentId: String, source: AudioSource) = Unit
        override fun isSlowTipShown(documentId: String) = true
        override fun setSlowTipShown(documentId: String) = Unit
        override fun forgetBook(documentId: String) = Unit
    }

    private companion object {
        const val BOOK = "book"
        const val OTHER = "other"
    }
}
