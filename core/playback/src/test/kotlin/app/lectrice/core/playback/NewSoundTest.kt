package app.lectrice.core.playback

import androidx.media3.common.Player
import app.lectrice.core.data.ModelSpec.Fast
import app.lectrice.core.data.ModelSpec.Full
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.BookPlace
import app.lectrice.core.model.Document
import app.lectrice.core.model.PauseStyle
import app.lectrice.core.model.PlaybackSpeed
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.SleepTimer
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.shadows.ShadowSystemClock
import uniffi.lectrice_ffi.PauseStyleRecord
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The silence at the end of a clip, before the next sentence, and what is chosen anew while a book is read: other pauses, other words. The sentence
 * that is heard stays, and only the ones after it are made anew.
 */
internal class NewSoundTest : PlayerTest() {
    /** What was heard of a sentence, from where to where in its clip. */
    private data class Heard(val sentenceId: Int, val fromMs: Long, val toMs: Long)

    private val heard = mutableListOf<Heard>()

    private val stylesAskedFor get() = speech.asked.map { it.sentenceId.toInt() to it.pauses }

    @Before
    fun aVoiceThatPauses() {
        useVoice("a", "b")
        speech.install(Fast, Full)
        speech.pauseMs = { if (it.pauses == PauseStyleRecord.SHORT) 0 else if (it.pauses == PauseStyleRecord.NATURAL) NATURAL_MS else LONG_MS }
    }

    /** Sentence 10 of "a" is at this place of its clip, and the clock stands still. From here on what is [heard] is written down. */
    private fun hearSentence10(atMs: Long = HALF_MS, text: Document = book("a")) {
        listenTo("a", 10) { text }
        passTimeUntil(PlaybackStatus.Playing)
        // With a moving clock the player reads faster than anybody speaks, and on a busy computer it can be past the place again.
        until("sentence 10 at $atMs ms") {
            player.seekTo(itemsInPlayer.indexOfFirst { it.mediaId == "a:10" }, atMs)
            creepUntil(PlaybackStatus.Playing)
            settle()
            sentence == 10 && player.currentPosition in atMs until atMs + 100
        }
        writeDown(atMs)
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
                if (hasSounded) heard += Heard(checkNotNull(oldPosition.mediaItem).mediaId.substringAfter(':').toInt(), began, oldPosition.positionMs)
                began = newPosition.positionMs
                hasSounded = player.isPlaying
            }
        })
    }

    private fun readUntil(sentenceId: Int) = until("sentence $sentenceId") {
        passTime(20)
        checkNotNull(sentence) >= sentenceId && state.status == PlaybackStatus.Playing
    }

    private fun assertHeardNext(vararg expected: Heard) {
        readUntil(expected.last().sentenceId + 1)
        assertEquals(expected.toList(), heard.take(expected.size))
    }

    private fun choose(pauses: PauseStyle) {
        settings.update { it.copy(pauses = pauses) }
        settle()
    }

    private fun switchWord() {
        wordChanges.update { it + 1 }
        settle()
    }

    // ---- The setting --------------------------------------------------------------------------------------------

    @Test
    fun `the voice is asked with the setting, Natural at first, and the player adds and leaves out nothing`() {
        hearSentence10()
        assertHeardNext(Heard(10, HALF_MS, SENTENCE_MS + NATURAL_MS), Heard(11, 0, SENTENCE_MS + NATURAL_MS), Heard(12, 0, SENTENCE_MS + NATURAL_MS))
        assertEquals(setOf(PauseStyleRecord.NATURAL), speech.asked.map { it.pauses }.toSet())
        assertEquals(PauseStyle.Natural, state.pauses)
    }

    @Test
    fun `other pauses count from the next sentence on, and the one that is heard stays`() {
        hearSentence10()
        val plays = recordPlays()
        choose(PauseStyle.Long)
        assertEquals(PauseStyle.Long, state.pauses)
        assertEquals(10 to PlaybackStatus.Playing, sentence to state.status)
        choose(PauseStyle.Short)
        choose(PauseStyle.Long)
        assertHeardNext(Heard(10, HALF_MS, SENTENCE_MS + NATURAL_MS), Heard(11, 0, SENTENCE_MS + LONG_MS), Heard(12, 0, SENTENCE_MS + LONG_MS))
        assertEquals("nothing was paused", emptyList<Boolean>(), plays)
        assertEquals("the one that is heard isn't made again", listOf(10 to PauseStyleRecord.NATURAL), stylesAskedFor.filter { it.first == 10 }.distinct())
    }

    @Test
    fun `a book that comes later is read with what is chosen by then`() {
        hearSentence10()
        val gate = slow("b")
        listenTo("b", 30)
        settle()
        choose(PauseStyle.Short)
        gate.complete(Unit)
        playsAt("b", 30)
        assertEquals(setOf(PauseStyleRecord.SHORT), speech.asked.filter { it.documentId == "b" }.map { it.pauses }.toSet())
        assertEquals(PauseStyle.Short, state.pauses)
    }

    @Test
    fun `without a book nothing happens, and the next one has what was chosen`() {
        choose(PauseStyle.Long)
        switchWord()
        assertEquals(null to 0, state.documentId to player.mediaItemCount)
        assertEquals(PlaybackStatus.Idle, state.status)

        play("a", 10)
        assertEquals(setOf(PauseStyleRecord.LONG) to PauseStyle.Long, speech.asked.map { it.pauses }.toSet() to state.pauses)
    }

    // ---- Other words --------------------------------------------------------------------------------------------

    /** The core tells nobody which sentences they are, so all of them are asked for again; most of them it still has. */
    @Test
    fun `other words count from the next sentence on, and the one that is heard stays`() {
        hearSentence10()
        val plays = recordPlays()
        until("sentence 11") { stylesAskedFor.any { it.first == 11 } }
        speech.asked.clear()
        switchWord()
        until("sentence 11 with the new words") { stylesAskedFor.any { it.first == 11 } }
        assertHeardNext(Heard(10, HALF_MS, SENTENCE_MS + NATURAL_MS), Heard(11, 0, SENTENCE_MS + NATURAL_MS), Heard(12, 0, SENTENCE_MS + NATURAL_MS))
        assertEquals("nothing was paused", emptyList<Boolean>(), plays)
        assertFalse("the one that is heard isn't made again", stylesAskedFor.any { it.first == 10 })
    }

    // ---- What is read aloud -------------------------------------------------------------------------------------

    private fun readFootnotes(areRead: Boolean) = settings.update { it.copy(readAloud = ReadAloud(footnotes = areRead)) }

    @Test
    fun `footnotes that aren't read any more are left out from the next sentence on, and the one that is heard stays`() {
        library.footnotes["a"] = setOf(12)
        readFootnotes(true)
        hearSentence10()
        val plays = recordPlays()
        speech.asked.clear()
        readFootnotes(false)
        settle()
        assertEquals(ReadAloud(), state.readAloud)
        assertEquals(10 to PlaybackStatus.Playing, sentence to state.status)
        assertHeardNext(Heard(10, HALF_MS, SENTENCE_MS + NATURAL_MS), Heard(11, 0, SENTENCE_MS + NATURAL_MS), Heard(13, 0, SENTENCE_MS + NATURAL_MS))
        assertEquals("nothing was paused", emptyList<Boolean>(), plays)
        assertFalse("the one that is heard isn't made again", stylesAskedFor.any { it.first == 10 })
    }

    @Test
    fun `the core plans with what is read aloud now, and the sentences that it has made stay`() {
        library.footnotes["a"] = setOf(12)
        hearSentence10()
        readFootnotes(true)
        assertHeardNext(Heard(10, HALF_MS, SENTENCE_MS + NATURAL_MS), Heard(11, 0, SENTENCE_MS + NATURAL_MS), Heard(12, 0, SENTENCE_MS + NATURAL_MS))
        assertTrue(speech.asked.last().readAloud.footnotes)
    }

    @Test
    fun `switched to and fro it stays as it was`() {
        library.footnotes["a"] = setOf(12)
        hearSentence10()
        val order = gate().also { library.slow["a"] = it }
        readFootnotes(true)
        settle()
        readFootnotes(false)
        settle()
        order.complete(Unit)
        settle()
        assertEquals(ReadAloud(), state.readAloud)
        assertHeardNext(Heard(10, HALF_MS, SENTENCE_MS + NATURAL_MS), Heard(11, 0, SENTENCE_MS + NATURAL_MS), Heard(13, 0, SENTENCE_MS + NATURAL_MS))
    }

    /** The new order is ready, and the core is just told to drop what it had planned. */
    @Test
    fun `switched back in the last moment it stays as it was, too`() {
        library.footnotes["a"] = setOf(12)
        hearSentence10()
        val isSwitchedBack = AtomicBoolean()
        speech.onCall = {
            if (settings.settings.value.readAloud.footnotes && !isSwitchedBack.getAndSet(true)) {
                readFootnotes(false)
                // The player hears of the switch before the order comes in.
                Thread.sleep(300)
            }
        }
        readFootnotes(true)
        until("the moment") { isSwitchedBack.get() }
        repeat(4) { settle() }
        assertEquals(ReadAloud(), state.readAloud)
        assertHeardNext(Heard(10, HALF_MS, SENTENCE_MS + NATURAL_MS), Heard(11, 0, SENTENCE_MS + NATURAL_MS), Heard(13, 0, SENTENCE_MS + NATURAL_MS))
    }

    // ---- While a computer makes the speech ----------------------------------------------------------------------

    /** Told to make nothing more ahead, the core would call back what the computer has to do, and the computer would make it twice. */
    @Test
    fun `a change tells the core nothing but to say the next sentences`() {
        hearSentence10()
        settle()
        speech.otherCalls.set(0)
        choose(PauseStyle.Long)
        switchWord()
        assertHeardNext(Heard(10, HALF_MS, SENTENCE_MS + NATURAL_MS), Heard(11, 0, SENTENCE_MS + LONG_MS))
        assertEquals(0, speech.otherCalls.get())
    }

    @Test
    fun `a sentence that is on its way comes with what was chosen last`() {
        val clip = gate().also { speech.slow[Spoken(11, Fast)] = it }
        hearSentence10()
        until("sentence 11 on its way") { stylesAskedFor.any { it.first == 11 } }
        choose(PauseStyle.Long)
        choose(PauseStyle.Short)
        clip.complete(Unit)
        assertHeardNext(Heard(10, HALF_MS, SENTENCE_MS + NATURAL_MS), Heard(11, 0, SENTENCE_MS), Heard(12, 0, SENTENCE_MS))
    }

    /** The engine is built anew around it, by the next sentence that is asked for. */
    @Test
    fun `nobody hears that a computer is paired or forgotten`() {
        hearSentence10()
        settle()
        speech.spoken.clear()
        val plays = recordPlays()
        repeat(2) { change ->
            runBlocking { engine.computerChanged(withComputer = true) }
            until("the engine") {
                passTime(20)
                speech.loads.size == 2 + change
            }
        }
        val last = checkNotNull(sentence) + 2
        readUntil(last + 1)
        assertEquals(Heard(10, HALF_MS, SENTENCE_MS + NATURAL_MS), heard.first())
        assertEquals((11..last).map { Heard(it, 0, SENTENCE_MS + NATURAL_MS) }, heard.drop(1).take(last - 10))
        assertEquals("nothing was paused", emptyList<Boolean>(), plays)
        assertEquals("nothing is asked for again", speech.spoken.distinct(), speech.spoken.toList())
    }

    @Test
    fun `what is chosen while the engine is built around the computer counts from the next sentence on`() {
        hearSentence10()
        val built = gate().also { speech.slowLoad = it }
        runBlocking { engine.computerChanged(withComputer = true) }
        choose(PauseStyle.Long)
        switchWord()
        until("the engine") { speech.loads.size == 2 }
        built.complete(Unit)
        assertHeardNext(Heard(10, HALF_MS, SENTENCE_MS + NATURAL_MS), Heard(11, 0, SENTENCE_MS + LONG_MS), Heard(12, 0, SENTENCE_MS + LONG_MS))
        assertEquals("built once", 2, speech.loads.size)
    }

    // ---- When it isn't read just now ----------------------------------------------------------------------------

    /** Somebody hears a wrong word, moves back to the sentence, and switches it in the settings. */
    @Test
    fun `a paused sentence that nobody has heard anything of is made anew, too`() {
        for (change in listOf({ choose(PauseStyle.Long) }, ::switchWord)) {
            hearSentence10()
            controller.pause()
            controller.jumpTo(20)
            until("sentence 20") { stylesAskedFor.any { it.first == 20 } }
            settle()
            speech.asked.clear()
            change()
            assertFalse(player.playWhenReady)
            until("sentence 20 again") { stylesAskedFor.any { it.first == 20 } }
            stop()
        }
    }

    @Test
    fun `paused in the middle of a sentence it goes on there`() {
        hearSentence10()
        controller.pause()
        settle()
        choose(PauseStyle.Long)
        switchWord()
        assertEquals(10 to false, sentence to player.playWhenReady)
        controller.play()
        assertHeardNext(Heard(10, HALF_MS, SENTENCE_MS + NATURAL_MS), Heard(11, 0, SENTENCE_MS + LONG_MS))
    }

    @Test
    fun `during a call the reading goes on after the call`() {
        hearSentence10()
        val hangUp = beginCall()
        val plays = recordPlays()
        choose(PauseStyle.Long)
        switchWord()
        assertEquals("told again to play, the player would read into the call", emptyList<Boolean>(), plays)
        assertTrue(state.isInterrupted)
        hangUp()
        assertHeardNext(Heard(10, HALF_MS, SENTENCE_MS + NATURAL_MS), Heard(11, 0, SENTENCE_MS + LONG_MS))
    }

    @Test
    fun `whoever waits for a sentence hears it as it is being made`() {
        speech.slow[Spoken(10, Fast)] = gate()
        listenTo("a", 10)
        until("the wait") { stylesAskedFor.any { it.first == 10 } }
        settle()
        choose(PauseStyle.Long)
        speech.slow.getValue(Spoken(10, Fast)).complete(Unit)
        writeDown(from = 0)
        assertHeardNext(Heard(10, 0, SENTENCE_MS + NATURAL_MS), Heard(11, 0, SENTENCE_MS + LONG_MS))
    }

    /** As after another voice: Play tries it out. A file sounds as before. */
    @Test
    fun `after a long pause it steps back only where nothing sounds different`() {
        for ((id, first) in listOf("b" to 10, "c" to 8)) {
            library.places[id] = BookPlace(10, heardAtMs = System.currentTimeMillis() - 10 * 60_000)
            look(id)
            until("book $id") { state.documentId == id }
            switchWord()
            controller.play()
            assertEquals(id, first, sentence)
            controller.pause()
        }
    }

    // ---- From a file --------------------------------------------------------------------------------------------

    @Test
    fun `an audiobook file is played as it is, and hears nothing of a change`() {
        play("c", 10)
        val items = itemsInPlayer
        val slicer = slicers.last()
        var cuts = 0
        settle()
        slicer.onSlice = { cuts++ }
        val plays = recordPlays()
        choose(PauseStyle.Long)
        switchWord()
        readFootnotes(true)
        settle()
        assertEquals("the file has what it has", ReadAloud(), state.readAloud)
        assertTrue("the player's list is the same", items.zip(itemsInPlayer).all { (before, now) -> before === now })
        assertEquals(0 to emptyList<Boolean>(), cuts to plays)
        assertEquals(emptyList<Any>(), speech.asked.toList())
        assertEquals("what is chosen is told all the same", PauseStyle.Long, state.pauses)

        controller.setAudioSource("c", AudioSource.Generated)
        until("a voice") { speech.asked.isNotEmpty() }
        assertEquals(setOf(PauseStyleRecord.LONG), speech.asked.map { it.pauses }.toSet())
        assertEquals(setOf(true), speech.asked.map { it.readAloud.footnotes }.toSet())
    }

    // ---- The silence before the next sentence -------------------------------------------------------------------

    @Test
    fun `the sentence stays the current one until the next one begins`() {
        hearSentence10(atMs = SENTENCE_MS + 100)
        assertEquals(10 to PlaybackStatus.Playing, sentence to state.status)
        assertHeardNext(Heard(10, SENTENCE_MS + 100, SENTENCE_MS + NATURAL_MS))
    }

    @Test
    fun `paused in the silence, the reading goes on with the rest of it and then the next sentence`() {
        hearSentence10(atMs = SENTENCE_MS + 100)
        controller.pause()
        settle()
        assertEquals("the place is the sentence that was heard", "a" to 10, library.saved.last())
        controller.play()
        assertHeardNext(Heard(10, SENTENCE_MS + 100, SENTENCE_MS + NATURAL_MS), Heard(11, 0, SENTENCE_MS + NATURAL_MS))
    }

    @Test
    fun `a jump in the silence doesn't wait for its end`() {
        hearSentence10(atMs = SENTENCE_MS + 100)
        controller.jumpTo(50)
        creepUntil(PlaybackStatus.Playing)
        assertEquals(50, sentence)
        assertTrue("${player.currentPosition} ms", player.currentPosition < 100)
        assertEquals(Heard(10, SENTENCE_MS + 100, SENTENCE_MS + 100), heard.first().let { it.copy(toMs = it.toMs.coerceIn(SENTENCE_MS + 100, SENTENCE_MS + 200) / 100 * 100) })
    }

    // ---- A sentence that is started again after a change --------------------------------------------------------

    /** The player loads its clip again and would play as much of it as the one before was long. */
    @Test
    fun `the sentence that was heard during a change is whole when it is started again`() {
        hearSentence10()
        choose(PauseStyle.Long)
        controller.jumpTo(10)
        val items = itemsInPlayer
        controller.jumpTo(10)
        assertTrue("its clip is new only once", items.zip(itemsInPlayer).all { (before, now) -> before === now })
        creepUntil(PlaybackStatus.Playing)
        heard.clear()
        assertHeardNext(Heard(10, 0, SENTENCE_MS + LONG_MS), Heard(11, 0, SENTENCE_MS + LONG_MS))
    }

    @Test
    fun `so it is after another voice model`() {
        hearSentence10()
        useModel(Full)
        settle()
        controller.jumpTo(10)
        until("the new voice") {
            passTime(20)
            Spoken(10, Full) in speech.spoken
        }
        creepUntil(PlaybackStatus.Playing)
        assertEquals(Full.sentenceMs + NATURAL_MS, player.duration)
    }

    /** Whether a phone is too slow for its voice, and how long an export takes, is said by it. */
    @Test
    fun `while another voice model loads the player doesn't tell how fast the one before was`() {
        speech.pace = 1.76f
        hearSentence10()
        // It is measured every 30 seconds.
        ShadowSystemClock.advanceBy(Duration.ofMillis(29_000))
        settle()
        assertEquals("too early", null, state.rtf)
        speech.slowLoad = gate()
        useModel(Full)
        until("the load") { speech.loads.lastOrNull() == Full }
        ShadowSystemClock.advanceBy(Duration.ofMillis(1_500))
        settle()
        assertEquals("the core still has the old model", null, state.rtf)
        speech.slowLoad?.complete(Unit)
        until("the new voice") { engine.loadedModel() == Full }
        readUntil(12)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(31))
        until("its own measurement") { state.rtf == 1.76f }
    }

    // ---- The sleep timer ----------------------------------------------------------------------------------------

    /** How fast it fades: [SleepWatchTest]. A fade that went on to the end of the clip would begin only now. */
    private fun assertSilentAfterItsWords(timer: SleepTimer) {
        speech.pauseMs = { LONG_MS }
        hearSentence10(atMs = SENTENCE_MS + 200, text = book("a", 0, 11))
        controller.setSleepTimer(timer)
        settle()
        assertEquals("the last word ends the fade, and the silence is played, too", Triple(10, true, 0f), Triple(sentence, player.isPlaying, player.volume))
        until("the end") {
            passTime(20)
            !player.playWhenReady
        }
        assertEquals("the next Play begins with the next sentence", Triple(11, SleepTimer.Off, 1f), Triple(sentence, state.sleep, player.volume))
    }

    @Test
    fun `when the time is up the last sentence fades with its last word and not in the silence`() = assertSilentAfterItsWords(SleepTimer.Minutes(1, 500))

    @Test
    fun `at the end of a chapter, too`() = assertSilentAfterItsWords(SleepTimer.EndOfChapter)

    /** The player has stopped for the timer, and what tells it is still on its way. */
    private fun changeJustWhenItHasStopped(change: () -> Unit) {
        hearSentence10(atMs = SENTENCE_MS, text = book("a", 0, 11, 40))
        controller.setSleepTimer(SleepTimer.EndOfChapter)
        settle()
        assertEquals(10 to true, sentence to player.isPlaying)
        repeat(100) { letPlayerReadOn() }
        change()
        settle()
        assertEquals("silent, and the timer is over", false to SleepTimer.Off, player.playWhenReady to state.sleep)
    }

    @Test
    fun `another speed that comes in just when the timer has stopped it changes nothing about that`() {
        changeJustWhenItHasStopped { settings.update { it.copy(speed = PlaybackSpeed.fromPercent(150)) } }
        assertHeard("a", 11)
    }

    @Test
    fun `a jump just when the timer has stopped it ends the timer, too, and Play begins there`() {
        changeJustWhenItHasStopped { controller.jumpTo(20) }
        assertHeard("a", 20)
    }

    /** Asked for once more, so that the core plans its read-ahead anew, the same sentence can have another pause than the clip that is heard. */
    @Test
    fun `it goes by the clip that is heard`() {
        speech.pauseMs = { if (it.pauses == PauseStyleRecord.NATURAL) LONG_MS else 0 }
        hearSentence10(atMs = SENTENCE_MS + 200)
        choose(PauseStyle.Short)
        controller.readAhead.onSleepTimerFired()
        controller.readAhead.onReading(Reading.UnderWay)
        until("the new plan") { 10 to PauseStyleRecord.SHORT in stylesAskedFor }
        settle()
        controller.setSleepTimer(SleepTimer.Minutes(1, 500))
        settle()
        assertEquals(Triple(10, true, 0f), Triple(sentence, player.isPlaying, player.volume))
    }

    private companion object {
        const val HALF_MS = SENTENCE_MS / 2
        const val NATURAL_MS = 550
        const val LONG_MS = 900
    }
}
