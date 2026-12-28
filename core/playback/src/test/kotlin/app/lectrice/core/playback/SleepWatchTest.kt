package app.lectrice.core.playback

import app.lectrice.core.model.SleepRules
import app.lectrice.core.model.SleepTimer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Plays sentences of [lengthsMs] (as long as they are heard, with [pauseMs] of silence at the end of each) one after the other, on the test's clock. */
@OptIn(ExperimentalCoroutinesApi::class)
private class FakeSleepingPlayer(private val test: TestScope, private val lengthsMs: List<Long>, private val chapterEnd: Int? = null, private val pauseMs: Long = 0) : SleepingPlayer {
    var sentence = 0
        private set
    private var startedAt = 0L
    var isLengthKnown = true

    /** The volume at every tenth of a second of the sentence that plays. */
    val heard = mutableListOf<Float>()
    var timer: SleepTimer = SleepTimer.Off
    val watch = SleepWatch(this, test.backgroundScope, elapsedMs = { test.testScheduler.currentTime }) { timer = it }

    override val sentenceLeftMs: Long? get() = if (isLengthKnown) startedAt + lengthsMs[sentence] - test.testScheduler.currentTime else null
    override val wordsLeftMs: Long? get() = sentenceLeftMs?.minus(pauseMs)
    override val nextSentenceId: Int? get() = (sentence + 1).takeIf { it < lengthsMs.size }
    override val chapterEndSentenceId: Int? get() = chapterEnd
    override var volume = 1f
    override var pausesAfterSentence = false

    fun start() {
        startedAt = test.testScheduler.currentTime
        watch.onSound(true)
    }

    /** To the end of the sentence. False: playback stopped there. */
    fun playSentence(): Boolean {
        heard.clear()
        while (sentenceLeftMs!! > 0) {
            test.advanceTimeBy(100)
            test.runCurrent()
            heard += volume
        }
        if (pausesAfterSentence) {
            assertTrue(watch.hasStopped())
            watch.onSound(false)
            return false
        }
        move(sentence + 1)
        return true
    }

    fun move(to: Int) {
        sentence = to
        startedAt = test.testScheduler.currentTime
        watch.decide()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class SleepWatchTest {
    private fun left(timer: SleepTimer) = (timer as SleepTimer.Minutes).remainingMs

    private fun minutes(remainingMs: Long) = SleepTimer.Minutes(15, remainingMs)

    @Test
    fun `the sentence in which the time runs out is the last one, and its last three seconds fade`() = runTest {
        val player = FakeSleepingPlayer(this, listOf(6_000, 6_000, 6_000))
        player.start()
        player.watch.set(minutes(8_000))
        assertTrue(player.playSentence())
        assertFalse("the time is up two seconds into it", player.playSentence())
        assertEquals(1, player.sentence)
        assertEquals("full until three seconds before its end", listOf(1f, 1f), listOf(player.heard[0], player.heard[29]))
        assertEquals(listOf(0.5f, 0f), listOf(player.heard[44], player.heard[59]))
        assertEquals(SleepTimer.Off to 1f, player.timer to player.volume)
        assertFalse(player.pausesAfterSentence)
    }

    @Test
    fun `a short last sentence fades from its start`() = runTest {
        val player = FakeSleepingPlayer(this, listOf(900, 1_000, 1_000))
        player.start()
        player.watch.set(minutes(1_200))
        assertTrue(player.playSentence())
        assertFalse(player.playSentence())
        assertEquals(listOf(0.9f, 0.5f, 0f), listOf(player.heard[0], player.heard[4], player.heard[9]))
    }

    @Test
    fun `it fades up to its last word, and is silent in the pause after it`() = runTest {
        val player = FakeSleepingPlayer(this, listOf(6_000, 6_000, 6_000), pauseMs = 1_000)
        player.start()
        player.watch.set(minutes(8_000))
        assertTrue(player.playSentence())
        assertFalse(player.playSentence())
        assertEquals("full until three seconds before its last word", listOf(1f, 1f), listOf(player.heard[0], player.heard[19]))
        assertEquals(0.5f, player.heard[34])
        assertEquals(setOf(0f), player.heard.drop(49).toSet())
        assertEquals(1f, player.volume)
    }

    /** The next sentence would begin after it. */
    @Test
    fun `the time that runs out in the pause makes the sentence before it the last one`() = runTest {
        val player = FakeSleepingPlayer(this, listOf(6_000, 6_000), pauseMs = 1_000)
        player.start()
        player.watch.set(minutes(5_500))
        assertFalse(player.playSentence())
        assertEquals(listOf(0.5f, 0f), listOf(player.heard[34], player.heard[49]))
    }

    @Test
    fun `the last sentence of a chapter fades, too, also when its length is known late`() = runTest {
        val player = FakeSleepingPlayer(this, listOf(2_000, 5_000, 5_000), chapterEnd = 2)
        player.start()
        player.watch.set(SleepTimer.EndOfChapter)
        assertTrue(player.playSentence())
        player.isLengthKnown = false
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(1f, player.volume)
        player.isLengthKnown = true
        player.watch.look()
        assertFalse(player.playSentence())
        assertEquals(0f, player.heard.last())
        assertEquals(1, player.sentence)
    }

    @Test
    fun `going on to another sentence, or the same minutes again, let it play on at full volume`() = runTest {
        val player = FakeSleepingPlayer(this, listOf(4_000, 60_000, 60_000))
        player.start()
        player.watch.set(minutes(3_000))
        advanceTimeBy(2_500)
        assertTrue(player.volume < 1f)
        player.watch.set(SleepRules.ofMinutes(15))
        assertEquals(1f to false, player.volume to player.pausesAfterSentence)

        player.watch.set(minutes(1_000))
        advanceTimeBy(700)
        assertTrue(player.volume < 1f)
        player.move(1)
        assertEquals("the time will be up in this one as well, but its end is far away", 1f to true, player.volume to player.pausesAfterSentence)
    }

    @Test
    fun `only time with sound counts, to the moment`() = runTest {
        val player = FakeSleepingPlayer(this, listOf(600_000))
        player.watch.set(SleepRules.ofMinutes(15))
        advanceTimeBy(5_000)
        player.start()
        advanceTimeBy(1_400)
        player.watch.onSound(false)
        advanceTimeBy(60_000)
        assertEquals(15 * 60_000L - 1_400, left(player.timer))
    }

    @Test
    fun `a pause in the fade gives the volume back, and playing on fades what is left`() = runTest {
        val player = FakeSleepingPlayer(this, listOf(10_000, 10_000))
        player.start()
        player.watch.set(minutes(9_000))
        advanceTimeBy(8_600)
        assertTrue(player.volume < 1f)
        player.watch.onSound(false)
        assertEquals(1f to true, player.volume to player.pausesAfterSentence)
        player.watch.onSound(true)
        runCurrent()
        assertEquals(1f, player.volume)
        advanceTimeBy(700)
        runCurrent()
        assertEquals(0.5f, player.volume)
    }

    @Test
    fun `a pause that wasn't the timer's leaves it on`() = runTest {
        val player = FakeSleepingPlayer(this, listOf(10_000, 10_000))
        player.start()
        player.watch.set(SleepRules.ofMinutes(15))
        assertFalse(player.watch.hasStopped())
        assertTrue(player.timer is SleepTimer.Minutes)
    }
}
