package app.lectrice.core.playback

import android.media.AudioTrack
import app.lectrice.core.data.ModelSpec
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.PlaybackNotice
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.SleepTimer
import app.lectrice.core.model.SmallPlayerWords
import app.lectrice.core.model.VoiceState
import app.lectrice.core.model.VoiceStop
import app.lectrice.core.model.Voices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAudioTrack
import uniffi.lectrice_ffi.SpeakArgs
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CopyOnWriteArraySet

/** The phone's sound output, which can break. */
@Implements(AudioTrack::class)
class BreakingAudioTrack : ShadowAudioTrack() {
    @Implementation
    override fun native_write_native_bytes(data: ByteBuffer, position: Int, size: Int, format: Int, isBlocking: Boolean): Int =
        if (isBroken) AudioTrack.ERROR_INVALID_OPERATION else super.native_write_native_bytes(data, position, size, format, isBlocking)

    companion object {
        @Volatile var isBroken = false
    }
}

/** A sentence that is to be heard can't be. The rule is [PlaybackErrorPolicy]'s; here is what the player makes of it. */
@Config(shadows = [BreakingAudioTrack::class])
internal class FailuresTest : PlayerTest() {
    private val notices = CopyOnWriteArrayList<PlaybackNotice>()

    /** What still goes wrong with a sentence, one after the other. Then it is read, like all others. */
    private val failures = ConcurrentHashMap<Int, MutableList<String>>()

    /** The sentences that began to sound. */
    private val heard = CopyOnWriteArraySet<Int>()

    /** The sentences that the player asked the voice for, and in which voice. */
    private val asked = CopyOnWriteArrayList<Pair<Int, String>>()

    @Before
    fun aVoice() {
        useVoice("a")
        settings.update { it.copy(voiceId = CHOSEN_VOICE) }
        speech.instead = { args -> if (isAskedByPlayer()) answer(args) else null }
        scope.launch(Dispatchers.Unconfined) { controller.notices.collect(notices::add) }
        scope.launch(Dispatchers.Unconfined) { controller.state.collect { if (it.status == PlaybackStatus.Playing) heard += checkNotNull(it.currentSentenceId) } }
        settle()
    }

    @After
    fun mendSound() {
        BreakingAudioTrack.isBroken = false
    }

    /** The read-ahead asks for the first sentence, too, on a thread of its own. */
    private fun isAskedByPlayer() = Thread.currentThread().name.startsWith("ExoPlayer:Loader")

    private fun answer(args: SpeakArgs): ByteArray? {
        val sentenceId = args.sentenceId.toInt()
        asked += sentenceId to args.voiceId
        return when (val failure = failures[sentenceId]?.removeFirstOrNull()) {
            null -> null
            "AudioPlaybackFailed" -> ByteArray(100) { 7 }
            "SoundOutputFailed" -> null.also { BreakingAudioTrack.isBroken = true }
            else -> throw LectriceError(ErrorName.valueOf(failure))
        }
    }

    private fun fail(sentenceId: Int, vararg names: String) {
        failures[sentenceId] = CopyOnWriteArrayList(names)
    }

    private fun cannotBeMade(vararg sentenceIds: Int) = sentenceIds.forEach { fail(it, FAILED, FAILED) }

    private fun timesAsked(sentenceId: Int) = asked.count { it.first == sentenceId }

    private fun begin(sentenceId: Int) {
        listenTo("a", sentenceId)
        arrive()
    }

    private fun again() {
        stop()
        settle()
        mendSound()
        failures.clear()
        heard.clear()
        asked.clear()
        notices.clear()
        library.places.clear()
    }

    private fun untilHeard(sentenceId: Int) = until("sentence $sentenceId") {
        passTime(20)
        sentenceId in heard
    }

    private fun untilStopped() = until("stop") {
        passTime(20)
        state.status == PlaybackStatus.VoiceFailed || state.status == PlaybackStatus.VoiceMissing
    }

    private fun assertStopped(sentenceId: Int, why: VoiceStop) {
        untilStopped()
        assertEquals(sentenceId to why, sentence to state.voiceStop)
        assertFalse(player.playWhenReady)
        assertEquals(SmallPlayerWords.Stopped, SmallPlayerWords.of(state))
    }

    // ---- The shared cases ---------------------------------------------------------------------------------------

    @Test
    fun `the player does what the shared cases say`() {
        val wrong = sharedCases("audio-errors.json").cases().mapNotNull { case ->
            again()
            runCatching { check(case) }.exceptionOrNull()?.let { "\n${case.getString("name")}: ${it.message}" }
        }
        assertEquals("[]", wrong.toString())
    }

    private fun check(case: JSONObject) {
        val leftOut = case.getInt("leftOut")
        cannotBeMade(*IntArray(leftOut) { AT - leftOut + it })
        val tried = case.getJSONArray("tried").strings()
        val failure = case.getString("failure")
        fail(AT, *tried.map(CAUSES::getValue).toTypedArray(), failure)
        val textsBefore = library.textsRead.get()
        begin(AT - leftOut)

        val does = case.getString("does")
        when (does) {
            "stop" -> untilStopped()
            "leaveOut" -> untilHeard(AT + 1)
            else -> untilHeard(AT)
        }
        val asksAgain = does != "stop" && does != "leaveOut"
        assertEquals("times asked for", tried.size + if (asksAgain) 2 else 1, timesAsked(AT))
        assertEquals("times the book was read", (tried + does).count { it == "readBookAgain" }, library.textsRead.get() - textsBefore)
        assertEquals("voice", if ("defaultVoice" in tried + does) Voices.DEFAULT_VOICE_ID else CHOSEN_VOICE, asked.last { it.first == AT }.second)

        val says = case.stringOrNull("says")
        assertEquals("times left out", leftOut + if (says == "sentenceLeftOut") 1 else 0, notices.count { it == PlaybackNotice.SentenceLeftOut })
        val stop = when (says) {
            "voiceStopped" -> VoiceStop.SentencesFailed
            "noSound" -> VoiceStop.NoSound
            // The phone has a status of its own for a model that isn't there.
            "noVoice" -> if (failure == "ModelMissing") null else VoiceStop.NoVoice
            else -> null
        }
        assertEquals("why it stopped", stop, state.voiceStop)
        if (does != "stop") return
        assertEquals("paused at", AT to false, sentence to player.playWhenReady)
        assertEquals(SmallPlayerWords.Stopped, SmallPlayerWords.of(state))
    }

    // ---- Nothing goes round without end --------------------------------------------------------------------------

    @Test
    fun `sentences that aren't in the book, however often it is read again`() {
        speech.speaks = false
        speech.error = ErrorName.SentenceNotFound
        begin(20)
        assertStopped(22, VoiceStop.SentencesFailed)
        assertEquals("once for each", 3, library.textsRead.get())
        assertEquals(listOf(2, 2, 2), listOf(20, 21, 22).map(::timesAsked))
        assertEquals("left out", 2, notices.size)
    }

    @Test
    fun `a model that doesn't have the default voice either`() {
        speech.speaks = false
        speech.error = ErrorName.VoiceUnknown
        begin(20)
        assertStopped(20, VoiceStop.NoVoice)
        assertEquals(listOf(20 to CHOSEN_VOICE, 20 to Voices.DEFAULT_VOICE_ID), asked.toList())
    }

    @Test
    fun `a book that can't be read again doesn't fall silent without a word`() {
        begin(20)
        library.removed += "a"
        speech.speaks = false
        speech.error = ErrorName.SentenceNotFound
        untilStopped()
        assertEquals(VoiceStop.SentencesFailed, state.voiceStop)
    }

    /** The player makes up a position in a sentence that it waits for. */
    @Test
    fun `a sentence that comes only after a failure is heard from its beginning`() {
        val slow = gate()
        val answers = speech.instead
        speech.instead = { args ->
            while (args.sentenceId == 21u && !slow.isCompleted) runCatching { Thread.sleep(1) }
            answers(args)
        }
        fail(21, "SpeechEngineUnavailable")
        begin(20)
        until("the end of sentence 20") {
            passTime(20)
            sentence == 21
        }
        passTime(500)
        slow.complete(Unit)
        assertStopped(21, VoiceStop.NoVoice)
        assertEquals(0, player.currentPosition)
    }

    /** The phone's own voice is loaded only when the computer is away. */
    @Test
    fun `the computer is away and there is no memory for the phone's own voice - that is told, and Play tries again`() {
        runBlocking { engine.computerChanged(withComputer = true) }
        begin(20)
        untilHeard(20)
        speech.freeMemory = 100_000_000
        fail(sentenceAhead(), "SpeechEngineUnavailable")
        untilStopped()
        assertEquals(VoiceStop.NoVoice to VoiceState.Failed(lowMemory = true), state.voiceStop to engine.state.value)

        speech.freeMemory = null
        val stoppedAt = checkNotNull(sentence)
        controller.play()
        untilHeard(stoppedAt)
        assertEquals(null to VoiceState.Installed, state.voiceStop to engine.state.value)
    }

    /** One that the player hasn't asked for yet. */
    private fun sentenceAhead() = asked.maxOf { it.first } + 3

    // ---- What begins anew, and when -----------------------------------------------------------------------------

    @Test
    fun `a sentence that was heard to its end ends the row`() {
        cannotBeMade(20, 21, 23, 24)
        begin(20)
        untilHeard(25)
        assertEquals(4, notices.size)
    }

    @Test
    fun `Play asks for the same sentence again, and begins anew`() {
        for (play in listOf({ controller.play() }, { session.play() })) {
            again()
            cannotBeMade(20, 21, 22)
            begin(20)
            assertStopped(22, VoiceStop.SentencesFailed)
            cannotBeMade(22, 23)
            play()
            untilHeard(24)
            assertEquals(null, state.voiceStop)
        }
    }

    @Test
    fun `a move begins anew`() {
        class Move(val name: String, val firstThere: Int, val move: () -> Unit)
        val moves = listOf(
            Move("next", 23) { controller.next() },
            Move("previous", 21) { controller.previous() },
            Move("a sentence that is pressed", 40) { controller.jumpTo(40) },
            Move("next on the lock screen", 23) { session.seekToNextMediaItem() },
        )
        for (it in moves) {
            again()
            cannotBeMade(20, 21)
            val third = gate()
            speech.slow[Spoken(22, ModelSpec.Fast, CHOSEN_VOICE)] = third
            begin(20)
            until("sentence 22") {
                passTime(20)
                timesAsked(22) == 1
            }
            cannotBeMade(it.firstThere, it.firstThere + 1)
            it.move()
            settle()
            third.complete(Unit)
            untilHeard(it.firstThere + 2)
            assertEquals(it.name, null, state.voiceStop)
        }
    }

    @Test
    fun `why it stopped is told until the reading goes on, also after a move`() {
        cannotBeMade(20, 21, 22)
        begin(20)
        assertStopped(22, VoiceStop.SentencesFailed)
        controller.next()
        settle()
        assertStopped(23, VoiceStop.SentencesFailed)
        controller.play()
        untilHeard(23)
        assertEquals(null, state.voiceStop)
    }

    // ---- Nobody listens -----------------------------------------------------------------------------------------

    @Test
    fun `while nobody listens nothing happens, and Play asks for the sentence again`() {
        val answers = speech.instead
        for (failure in listOf(FAILED, "SentenceNotFound", "VoiceUnknown", "SpeechEngineUnavailable", "ModelMissing", "AudioPlaybackFailed")) {
            again()
            fail(20, failure)
            val answer = gate()
            val textsBefore = library.textsRead.get()
            speech.instead = { args ->
                while (!answer.isCompleted) runCatching { Thread.sleep(1) }
                answers(args)
            }
            begin(20)
            settle()
            controller.pause()
            answer.complete(Unit)
            repeat(10) { passTime(500) }
            settle()
            assertEquals(failure, Triple(20, PlaybackStatus.Paused, null), Triple(sentence, state.status, state.voiceStop))
            assertEquals(failure, listOf(20 to CHOSEN_VOICE) to 0, asked.toList() to notices.size)
            assertEquals(failure, textsBefore, library.textsRead.get())
            controller.play()
            untilHeard(20)
        }
    }

    // ---- As if it had been heard to its end ---------------------------------------------------------------------

    @Test
    fun `the last sentence of the book is left out - the book is finished`() {
        cannotBeMade(SENTENCES - 1)
        begin(SENTENCES - 1)
        until("the end") {
            passTime(20)
            !state.isPlaying
        }
        assertEquals(SENTENCES - 1 to PlaybackStatus.Finished, sentence to state.status)
        assertEquals(1 to false, notices.size to player.playWhenReady)
    }

    @Test
    fun `the last sentence of the chapter is left out - the timer that waits for its end stops there`() {
        cannotBeMade(20)
        // On a slow computer the sentence would be left out before the timer is set, which then waits for the end of the next chapter.
        val timerIsSet = gate()
        val answers = speech.instead
        speech.instead = { args ->
            runBlocking { timerIsSet.await() }
            answers(args)
        }
        controller.listenTo("a", 20) { book("a", 0, 21, 100) }
        arrive()
        controller.setSleepTimer(SleepTimer.EndOfChapter)
        timerIsSet.complete(Unit)
        until("the end of the chapter") {
            passTime(20)
            state.sleep == SleepTimer.Off
        }
        settle()
        assertEquals(21 to PlaybackStatus.Paused, sentence to state.status)
        controller.play()
        untilHeard(21)
    }

    // ---- The sound output ---------------------------------------------------------------------------------------

    @Test
    fun `the sound output breaks - nothing is left out, and Play goes on at the same sentence`() {
        begin(20)
        untilHeard(20)
        BreakingAudioTrack.isBroken = true
        untilStopped()
        val at = checkNotNull(sentence)
        assertStopped(at, VoiceStop.NoSound)
        controller.play()
        assertStopped(at, VoiceStop.NoSound)
        assertEquals(emptyList<PlaybackNotice>(), notices.toList())
        heard.clear()
        mendSound()
        controller.play()
        untilHeard(at)
        assertEquals(null, state.voiceStop)
    }

    // ---- The phone's own case: the audiobook's file -------------------------------------------------------------

    @Test
    fun `an audiobook file that can't be read any more stops the reading, and nothing is left out`() {
        settings.sources["a"] = AudioSource.Audiobook
        begin(20)
        untilHeard(20)
        slicers.last().onSlice = { throw LectriceError(ErrorName.AudiobookUnreadable) }
        until("the missing file") {
            passTime(20)
            state.audiobookMissing
        }
        assertFalse(player.playWhenReady)
        assertEquals(null to 0, state.voiceStop to notices.size)
        assertEquals(SmallPlayerWords.Stopped, SmallPlayerWords.of(state))
        assertTrue("no voice instead", asked.isEmpty())
    }

    private companion object {
        const val AT = 30
        const val CHOSEN_VOICE = "af_bella"
        const val FAILED = "SpeechSynthesisFailed"

        /** What brings each cure about. */
        val CAUSES = mapOf("tryAgain" to FAILED, "readBookAgain" to "SentenceNotFound", "defaultVoice" to "VoiceUnknown")
    }
}
