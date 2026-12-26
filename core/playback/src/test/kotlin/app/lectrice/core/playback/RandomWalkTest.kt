package app.lectrice.core.playback

import android.os.Looper
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.PlaybackSpeed
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.SleepTimer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import kotlin.random.Random

/** Whatever is pressed, in any order and at any moment of a load: one book is heard, as a whole, and it starts and stops only for a reason. */
internal class RandomWalkTest : PlayerTest() {
    /** [stops], [starts]: whether it may pause a book that plays, and make one play. A call without them that touches nothing else is [quiet]. */
    private class Step(val name: String, val weight: Int, val stops: Boolean = false, val starts: Boolean = false, val quiet: Boolean = false, val does: Walk.() -> Unit)

    private val steps = listOf(
        Step("look", 12, quiet = true) { anyBook().let { id -> looks += look(id) { text(id) } } },
        Step("leave", 5, quiet = true) { looks.randomOrNull(random)?.cancel() },
        Step("closed", 1, quiet = true) { controller.closed() },
        Step("forget", 1, quiet = true) { controller.forgetWaiting() },
        Step("retitle", 1, quiet = true) { anyBook().let { controller.retitle(it, "Invented $it") } },
        Step("speed", 2, quiet = true) { settings.update { it.copy(speed = PlaybackSpeed.ALL.random(random)) } },
        Step("listen", 10, starts = true) { anyBook().let { id -> listenTo(id, random.nextInt(SENTENCES).takeIf { random.nextBoolean() }) { text(id) } } },
        Step("back", 6, stops = true, starts = true) { controller.goBackToWaiting() },
        Step("play", 6, starts = true) { controller.play() },
        Step("session play", 3, starts = true) { session.play() },
        Step("note ends", 5) { controller.goOnAfterNote() },
        Step("sample ends", 4) { controller.goOnAfterSample() },
        Step("pause", 3, stops = true) { silence(controller::pause) },
        Step("session pause", 2, stops = true) { silence(session::pause) },
        Step("headset", 2, stops = true) { silence(::pullOutHeadset) },
        Step("note", 6, stops = true) { controller.waitForNote() },
        Step("note left", 1, stops = true) { controller.forgetNote() },
        Step("sample", 4, stops = true) { controller.waitForSample() },
        Step("model", 3, stops = true) { controller.modelChanged() },
        Step("remove", 1, stops = true) { silence(controller::stop) },
        Step("swipe", 1, stops = true) { if (!player.playWhenReady) silence(controller::onSwipedAway) },
        Step("next", 3) { controller.next() },
        Step("jump", 3) { controller.jumpTo(random.nextInt(SENTENCES)) },
        Step("source", 5) { controller.setAudioSource(AudioSource.entries.random(random)) },
        Step("read aloud", 3) { controller.setReadAloud(ReadAloud(footnotes = random.nextBoolean())) },
        Step("timer", 3) { controller.setSleepTimer(listOf(SleepTimer.Off, SleepTimer.EndOfChapter, SleepTimer.Minutes(1, 1_500)).random(random)) },
        Step("time", 8) { passTime(random.nextLong(20, 400)) },
        Step("slow", 8) { gates += slow(anyBook()) },
        Step("broken", 1) { failToLoad(anyBook()) },
        Step("ready", 8) { openGates() },
    )

    private val byWeight = steps.flatMap { step -> List(step.weight) { step } }

    /** Silence was wanted, and nobody has pressed anything since that makes a book play. */
    private var isSilenceWanted = true

    /** The books that were heard since the start, so that their places may be written. */
    private val everHeard = mutableSetOf<String>()

    private inner class Walk(val random: Random) {
        val gates = mutableListOf<CompletableDeferred<Unit>>()
        val looks = mutableListOf<Deferred<Boolean>>()

        fun silence(how: () -> Unit) {
            how()
            isSilenceWanted = true
        }

        fun anyBook() = listOf("a", "b", "c").random(random)

        /** "c" has no chapters, and now and then its text can't be read. */
        fun text(id: String) = when {
            id != "c" -> book(id, 0, 50, 120)
            random.nextInt(8) > 0 -> book(id)
            else -> throw LectriceError(ErrorName.DocumentDamaged)
        }

        fun openGates() {
            gates.forEach { it.complete(Unit) }
            gates.clear()
            library.slow.clear()
            audiobooks.slow.clear()
        }
    }

    @Test
    fun `a thousand calls`() {
        speech.install()
        library.footnotes["a"] = setOf(20, 30, SENTENCES - 1)
        library.footnotes["b"] = setOf(0, 21, 31)
        settings.sources["b"] = AudioSource.Generated
        for (seed in 1..10) walk(seed, calls = 100)
    }

    private fun walk(seed: Int, calls: Int) {
        val walk = Walk(Random(seed))
        val before = mutableListOf<String>()
        val plays = recordPlays()
        repeat(calls) { call ->
            val step = walk.random.let(byWeight::random)
            before += step.name
            val where = "seed $seed call $call: ${before.takeLast(12)}"
            val was = state
            plays.clear()
            if (step.starts) isSilenceWanted = false
            step.does(walk)
            check(where)
            repeat(walk.random.nextInt(4)) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(1)
            }
            check("$where, a moment later")
            if (false in plays) {
                assertTrue("$where stopped $was, now $state", step.stops || isStopExplained(was))
                // With another book it can also be off because that one has no chapters.
                if (isTimerOver(was) && was.documentId == state.documentId && !step.starts) isSilenceWanted = true
                check("$where, stopped")
            }
            if (step.quiet && was.isListenedTo && was.onItsWay == null) {
                assertEquals("$where changed the heard book", was.documentId, state.documentId)
                // The voice reads on meanwhile, here faster than anywhere else.
                val goneOn = checkNotNull(sentence) - checkNotNull(was.currentSentenceId)
                assertTrue("$where moved it by $goneOn", goneOn in 0..20)
                assertFalse("$where stopped it", false in plays)
            }
        }
        walk.openGates()
        until("an answer for every opening, seed $seed") { state.onItsWay == null && walk.looks.all { it.isCompleted } }
        settle()
        check("seed $seed at the end")
        val isFromFile = state.documentId != null && state.source == AudioSource.Audiobook
        assertTrue("seed $seed: files of other books are open", slicers.count { it.openUri != null } <= if (isFromFile) 1 else 0)
    }

    /** By what happens by itself, or by what was asked for earlier. */
    private fun isStopExplained(was: PlaybackState): Boolean {
        val isBackAtPausedBook = was.onItsWay?.plays == false && state.documentId == was.onItsWay?.documentId
        val isGone = state.status in setOf(PlaybackStatus.VoiceMissing, PlaybackStatus.VoiceFailed, PlaybackStatus.Finished) || state.audiobookMissing
        val isNoteOpen = state.documentId != was.documentId && state.isWaiting
        return isTimerOver(was) || isBackAtPausedBook || isNoteOpen || isGone
    }

    private fun isTimerOver(was: PlaybackState) = was.sleep != SleepTimer.Off && state.sleep == SleepTimer.Off

    private fun check(where: String) {
        val heard = state.documentId
        val ofBooks = itemsInPlayer.map { it.mediaId.substringBefore(':') }.toSet()
        assertEquals("$where: items", setOfNotNull(heard), ofBooks)
        if (heard != null) {
            everHeard += heard
            assertHeard(heard, checkNotNull(sentence) { where })
            assertEquals("$where: title", "Invented $heard", state.title)
            assertEquals("$where: page", "${checkNotNull(sentence) / 10 + 100}", state.pageLabel)
        }
        assertEquals("$where: both know who plays", player.playWhenReady, state.isPlaying)
        assertFalse("$where: it is heard and waits", heard != null && heard == controller.waiting.value?.documentId)
        assertTrue("$where: a place of a book that nobody heard", everHeard.containsAll(library.saved.map { it.first }))
        if (state.wasPlayed) assertEquals("$where: a restart brings it", settings.settings.value.lastPlayedDocumentId, heard)
        if (isSilenceWanted) assertFalse("$where: nobody asked for a voice", state.isListenedTo || state.onItsWay?.plays == true)
    }
}
