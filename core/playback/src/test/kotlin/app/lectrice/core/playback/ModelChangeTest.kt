package app.lectrice.core.playback

import androidx.media3.common.Player
import app.lectrice.core.data.ModelSpec
import app.lectrice.core.data.ModelSpec.Fast
import app.lectrice.core.data.ModelSpec.Full
import app.lectrice.core.data.ModelSpec.Small
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.PlaybackNotice
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.SleepTimer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/** Another voice model: the sentence that is heard ends in the old voice, and the next one comes in the new one. Nothing is said twice or left out. */
internal class ModelChangeTest : PlayerTest() {
    /** What was heard of a sentence: from where on, and which model said it to its end. Null: it was left before that. */
    private data class Heard(val sentenceId: Int, val by: ModelSpec?, val fromMs: Long = 0)

    private val heard = mutableListOf<Heard>()

    @Before
    fun threeModels() {
        useVoice("a", "b")
        speech.install(Fast, Full, Small)
    }

    /** Sentence 10 of "a" is heard, and half of it is over. The clock stands still until time passes. From here on what is [heard] is written down. */
    private fun hearHalfOfSentence10() {
        listenTo("a", 10)
        passTimeUntil(PlaybackStatus.Playing)
        // It can be over by now: with a moving clock the player reads faster than anybody speaks.
        player.seekTo(itemsInPlayer.indexOfFirst { it.mediaId == "a:10" }, HALF)
        creepUntil(PlaybackStatus.Playing)
        assertEquals(10, sentence)
        assertTrue("${player.currentPosition} ms", player.currentPosition in HALF until SENTENCE_MS)
        writeDown(from = HALF)
    }

    private fun writeDown(from: Long) {
        var began = from
        // The player also has a position in a sentence that it still waits for.
        var hasSounded = player.isPlaying
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                hasSounded = hasSounded || isPlaying
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                val sentenceId = checkNotNull(oldPosition.mediaItem).mediaId.substringAfter(':').toInt()
                if (hasSounded) heard += Heard(sentenceId, ModelSpec.entries.find { oldPosition.positionMs - it.sentenceMs in 0 until CLOCK_MS }, began)
                began = newPosition.positionMs
                hasSounded = player.isPlaying
            }
        })
    }

    private fun readUntil(sentenceId: Int) = until("sentence $sentenceId") {
        passTime(20)
        checkNotNull(sentence) >= sentenceId && state.status == PlaybackStatus.Playing
    }

    /** The rest of sentence 10 in the old voice, and then the next ones in that of [model]. */
    private fun assertReadsOnIn(model: ModelSpec) {
        readUntil(13)
        assertEquals(listOf(Heard(10, Fast, HALF), Heard(11, model), Heard(12, model)), heard.take(3))
        assertEquals("engines in memory", 1, speech.mostInMemory)
    }

    // ---- While it plays -----------------------------------------------------------------------------------------

    @Test
    fun `the sentence that is heard ends in the old voice, and the next one comes in the new one`() {
        hearHalfOfSentence10()
        settle()
        val plays = recordPlays()
        useModel(Full)
        settle()
        assertEquals(10 to PlaybackStatus.Playing, sentence to state.status)
        assertReadsOnIn(Full)
        assertEquals("nothing was paused", emptyList<Boolean>(), plays)
        assertEquals("each model is loaded once", listOf(Fast, Full), speech.loads.toList())
    }

    @Test
    fun `while the new model loads the next sentence is prepared`() {
        hearHalfOfSentence10()
        val model = changeSlowly()
        // At the end of a sentence the player can wait for a moment before it is at the next one.
        until("the wait for sentence 11") {
            passTime(20)
            sentence == 11 && state.status != PlaybackStatus.Playing
        }
        assertEquals(PlaybackStatus.Preparing, state.status)
        assertTrue("somebody listens", state.isListenedTo)
        model.complete(Unit)
        assertReadsOnIn(Full)
    }

    /** That sentence comes from the player's own thread, a moment before the player hears of the choice. */
    @Test
    fun `a sentence that has the new model loaded already doesn't hold up the change`() {
        hearHalfOfSentence10()
        val model = gate().also { speech.slowLoad = it }
        settings.update { it.copy(activeModelId = Full.info.id) }
        val asked = scope.launch { engine.ensureLoaded() }
        until("the new model") { speech.loads.lastOrNull() == Full }
        controller.modelChanged()
        settle()
        until("the wait for sentence 11") {
            passTime(20)
            checkNotNull(sentence) > 10 && state.status != PlaybackStatus.Playing
        }
        assertEquals(11 to PlaybackStatus.Preparing, sentence to state.status)
        model.complete(Unit)
        until("an answer") { asked.isCompleted }
        assertReadsOnIn(Full)
        assertEquals("each model is loaded once", listOf(Fast, Full), speech.loads.toList())
    }

    /** The core can't stop in a sentence, and there is no memory for two models. */
    @Test
    fun `a sentence that is being made in the old voice is waited for, and isn't heard`() {
        val old = gate().also { speech.slow[Spoken(11, Fast)] = it }
        hearHalfOfSentence10()
        useModel(Full)
        settle()
        assertEquals("the old model is still at work", listOf(Fast), speech.loads.toList())
        old.complete(Unit)
        assertReadsOnIn(Full)
    }

    /** Sentence 10 is over, and 11 is just being made in the old voice, until the gate opens. */
    private fun waitForSentence11(): CompletableDeferred<Unit> {
        val old = gate().also { speech.slow[Spoken(11, Fast)] = it }
        hearHalfOfSentence10()
        until("the end of sentence 10") {
            passTime(20)
            sentence == 11
        }
        return old
    }

    /** The new model can't be loaded before that sentence is there. */
    @Test
    fun `a sentence that somebody waits for is heard in the voice that just makes it`() {
        val old = waitForSentence11()
        useModel(Full)
        settle()
        old.complete(Unit)
        readUntil(13)
        assertEquals(listOf(Heard(10, Fast, HALF), Heard(11, Fast), Heard(12, Full)), heard.take(3))
        assertEquals("engines in memory", 1, speech.mostInMemory)
    }

    @Test
    fun `who doesn't wait for it any more hears it in the new voice`() {
        val old = waitForSentence11()
        controller.pause()
        useModel(Full)
        settle()
        old.complete(Unit)
        settle()
        assertFalse(player.playWhenReady)
        controller.play()
        assertReadsOnIn(Full)
    }

    @Test
    fun `of two changes the last one counts, also while the first one still loads`() {
        hearHalfOfSentence10()
        val first = gate().also { speech.slowLoad = it }
        useModel(Full)
        until("a load") { Full in speech.loads }
        useModel(Small)
        settle()
        first.complete(Unit)
        assertReadsOnIn(Small)
        assertFalse("nothing was made with the first one", speech.spoken.any { it.model == Full })
    }

    /** The player reads on its own thread, and tells everybody else a moment later. */
    @Test
    fun `the player is in the next sentence already, and nobody knows it - it doesn't stop there`() {
        hearHalfOfSentence10()
        settle()
        voices.onList = {
            voices.onList = {}
            repeat(60) { letPlayerReadOn() }
            assertEquals(10, sentence)
        }
        useModel(Full)
        settle()
        assertReadsOnIn(Full)
    }

    // ---- What else happens meanwhile ----------------------------------------------------------------------------

    /** The new model isn't loaded before the gate opens. */
    private fun changeSlowly(to: ModelSpec = Full): CompletableDeferred<Unit> {
        val model = gate().also { speech.slowLoad = it }
        useModel(to)
        settle()
        return model
    }

    @Test
    fun `it starts nothing that was paused before it or meanwhile`() {
        hearHalfOfSentence10()
        controller.pause()
        changeSlowly().complete(Unit)
        settle()
        assertFalse(player.playWhenReady)
        assertEquals("the rest of the sentence is still there", 10, sentence)
        controller.play()
        assertReadsOnIn(Full)

        for ((pause, next) in listOf(controller::pause to Small, session::pause to Fast)) {
            val model = changeSlowly(next)
            pause()
            model.complete(Unit)
            settle()
            assertFalse(player.playWhenReady)
            controller.play()
        }
    }

    @Test
    fun `a paused sentence that nobody has heard anything of is said in the new voice`() {
        hearHalfOfSentence10()
        controller.pause()
        controller.jumpTo(30)
        until("the old voice") { Spoken(30, Fast) in speech.spoken }
        settle()
        useModel(Full)
        settle()
        assertFalse(player.playWhenReady)
        heard.clear()
        controller.play()
        readUntil(31)
        assertEquals(Heard(30, Full), heard.first())
    }

    /** Swiped away, the player keeps its place but not its sound. */
    @Test
    fun `a sentence whose sound is gone is said again as a whole`() {
        hearHalfOfSentence10()
        controller.pause()
        controller.onSwipedAway()
        useModel(Full)
        settle()
        assertFalse(player.playWhenReady)
        heard.clear()
        controller.play()
        readUntil(11)
        assertEquals(Heard(10, Full), heard.first())
    }

    @Test
    fun `an audiobook reads on, and nothing is heard of the change`() {
        settings.sources["a"] = AudioSource.Audiobook
        hearHalfOfSentence10()
        val plays = recordPlays()
        val position = player.currentPosition
        val items = itemsInPlayer
        useModel(Full)
        settle()
        assertEquals(position to PlaybackStatus.Playing, player.currentPosition to state.status)
        assertSame("the next sentence isn't cut out again", items[11], itemsInPlayer[11])
        readUntil(12)
        // In the file a sentence is as long as one of Fast.
        assertEquals(listOf(Heard(10, Fast, HALF), Heard(11, Fast)), heard.take(2))
        assertEquals(emptyList<Boolean>(), plays)
        assertEquals("a file needs no voice", emptyList<ModelSpec>(), speech.loads.toList())
    }

    @Test
    fun `another book takes over meanwhile - it is read in the new voice`() {
        hearHalfOfSentence10()
        val model = changeSlowly()
        listenTo("b", 20)
        arrive()
        settle()
        assertHeard("b", 20)
        assertEquals(PlaybackStatus.Preparing, state.status)
        model.complete(Unit)
        readUntil(21)
        assertEquals("b", state.documentId)
        assertEquals(Heard(20, Full), heard.first { it.sentenceId == 20 })
        assertTrue(player.playWhenReady)
    }

    @Test
    fun `it begins and ends while another book is on its way - that one comes, and is read in the new voice`() {
        hearHalfOfSentence10()
        val order = slow("b")
        listenTo("b", 20)
        settle()
        useModel(Full)
        settle()
        assertTrue(player.playWhenReady)
        assertEquals("a", state.documentId)
        order.complete(Unit)
        playsAt("b", 20)
        readUntil(21)
        assertEquals(Heard(20, Full), heard.first { it.sentenceId == 20 })
    }

    @Test
    fun `it changes nothing about a book that was opened meanwhile`() {
        hearHalfOfSentence10()
        val model = changeSlowly()
        controller.pause()
        open("b", 20)
        model.complete(Unit)
        settle()
        assertHeard("b", 20)
        assertFalse(player.playWhenReady)
    }

    @Test
    fun `somebody moves meanwhile - the reading goes on there`() {
        hearHalfOfSentence10()
        val model = changeSlowly()
        controller.jumpTo(40)
        model.complete(Unit)
        settle()
        assertHeard("a", 40)
        assertTrue(player.playWhenReady)
        readUntil(41)
        assertEquals(Heard(40, Full), heard.first { it.sentenceId == 40 })
    }

    @Test
    fun `during a call the reading goes on after the call`() {
        hearHalfOfSentence10()
        val endCall = beginCall()
        val model = changeSlowly()
        model.complete(Unit)
        settle()
        assertTrue("silent in the call", state.isInterrupted)
        endCall()
        assertFalse(state.isInterrupted)
        assertReadsOnIn(Full)
    }

    @Test
    fun `the sleep timer stops after the sentence that is heard`() {
        hearHalfOfSentence10()
        val model = changeSlowly()
        controller.setSleepTimer(SleepTimer.Minutes(1, 100))
        until("the end of the sentence") {
            passTime(20)
            !player.playWhenReady
        }
        model.complete(Unit)
        settle()
        assertEquals(11 to PlaybackStatus.Paused, sentence to state.status)
        assertEquals(SleepTimer.Off, state.sleep)
        controller.play()
        assertReadsOnIn(Full)
    }

    @Test
    fun `a note or a sample holds the reading, whether it begins before or after the change`() {
        hearHalfOfSentence10()
        val waits = listOf(controller::waitForNote to controller::goOnAfterNote, controller::waitForSample to controller::goOnAfterSample)
        for ((begins, ends) in waits) for (isFirst in listOf(true, false)) {
            if (isFirst) begins()
            val model = changeSlowly(if (engine.activeModel() == Fast) Full else Fast)
            if (!isFirst) begins()
            model.complete(Unit)
            settle()
            assertFalse("into it", player.playWhenReady)
            ends()
            assertTrue(player.playWhenReady)
        }
    }

    // ---- What the new model doesn't have ------------------------------------------------------------------------

    @Test
    fun `a voice that the new model doesn't have gives way to the default one`() {
        settings.update { it.copy(voiceId = "bf_emma") }
        speech.oneVoiced += Full
        hearHalfOfSentence10()
        assertEquals("bf_emma", state.voiceId)
        useModel(Full)
        assertReadsOnIn(Full)
        assertTrue(Spoken(11, Full) in speech.spoken)
    }

    /** Whether a phone is too slow for its voice, and how long an export takes, is said by this. */
    @Test
    fun `how fast the old model was says nothing about the new one`() {
        speech.pace = 1.76f
        play("a", 10)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(30))
        until("a measurement") { state.rtf == 1.76f }
        useModel(Full)
        // A sentence can have it loaded before the player has heard of it.
        settle()
        until("the new model") { speech.loads.lastOrNull() == Full }
        assertEquals(null, state.rtf)
    }

    @Test
    fun `a model that can't be loaded doesn't end the reading - it goes on in the old voice, and that is told`() {
        speech.broken += Full
        val told = CopyOnWriteArrayList<PlaybackNotice>()
        scope.launch(Dispatchers.Unconfined) { controller.notices.collect(told::add) }
        hearHalfOfSentence10()
        settle()
        val plays = recordPlays()
        useModel(Full)
        settle()
        assertReadsOnIn(Fast)
        assertEquals(emptyList<Boolean>(), plays)
        assertEquals(listOf(Fast, Full, Fast), speech.loads.toList())
        assertEquals(listOf(PlaybackNotice.ModelNotLoaded(wanted = "Full quality", used = "Fast", lowMemory = false)), told.toList())
    }

    @Test
    fun `when the old one can't be loaded any more either, the reading stops`() {
        hearHalfOfSentence10()
        speech.broken += listOf(Fast, Full)
        useModel(Full)
        settle()
        passTimeUntil(PlaybackStatus.VoiceFailed)
        assertFalse(player.playWhenReady)
        assertEquals(11, sentence)
        speech.broken.clear()
        controller.play()
        assertReadsOnIn(Full)
    }

    private companion object {
        const val HALF = SENTENCE_MS / 2

        /** At its end the player's clock can be a few milliseconds past the sentence. Two models differ by more. */
        const val CLOCK_MS = 100
    }
}
