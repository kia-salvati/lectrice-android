package app.lectrice.core.playback

import android.os.Looper
import androidx.media3.common.Player
import app.lectrice.core.data.ModelSpec
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.Document
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.PauseStyle
import app.lectrice.core.model.PlaybackSpeed
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.SleepTimer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
        Step("pauses", 3, quiet = true) { settings.update { it.copy(pauses = PauseStyle.entries.random(random)) } },
        Step("words", 3, quiet = true) { wordChanges.update { it + 1 } },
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
        Step("model", 3, quiet = true) { useModel(ModelSpec.entries.random(random)) },
        Step("remove", 2, stops = true) { state.documentId?.let(::remove) },
        Step("remove another", 3, quiet = true) { remove(anotherBook()) },
        Step("undo", 5, quiet = true) { bringBackRemoved() },
        Step("new text", 3) { state.documentId?.let(::makeAnew) },
        Step("new text of another", 3, quiet = true) { makeAnew(anotherBook()) },
        Step("bring back", 3, quiet = true) { answers += scope.async(Dispatchers.Main.immediate) { controller.bringBack() } },
        Step("swipe", 1, stops = true) { if (!player.playWhenReady) silence(controller::onSwipedAway) },
        Step("stop key", 2, stops = true) { silence(session::stop) },
        Step("app left", 3, quiet = true) { openOrLeave(isInFront = false) },
        Step("app opened", 4, quiet = true) { openOrLeave(isInFront = true) },
        Step("next", 3) { controller.next() },
        Step("jump", 3) { controller.jumpTo(random.nextInt(SENTENCES)) },
        Step("source", 5) { state.documentId?.let { controller.setAudioSource(it, AudioSource.entries.random(random)) } },
        Step("source of another", 3, quiet = true) { controller.setAudioSource(anotherBook(), AudioSource.entries.random(random)) },
        Step("read aloud", 3) { controller.setReadAloud(ReadAloud(footnotes = random.nextBoolean())) },
        Step("timer", 3) { controller.setSleepTimer(listOfNotNull(SleepTimer.Off, SleepTimer.EndOfChapter.takeIf { state.documentId != "c" }, SleepTimer.Minutes(1, 1_500)).random(random)) },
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

    private var isAppInFront = true

    /** So many sentences were asked for until the voice was silent and the app left. Null while somebody is there. */
    private var askedUntilThen: Int? = null

    private fun openOrLeave(isInFront: Boolean) {
        isAppInFront = isInFront
        controller.onAppInFront(isInFront)
    }

    private val ids = listOf("a", "b", "c")

    /** The books that are removed, for which nobody can ask any more. */
    private val gone = mutableSetOf<String>()

    /** All that each book said so far, the newest text last. "c" has no chapters. */
    private val texts = ids.associateWith { id -> mutableListOf(if (id == "c") book(id) else book(id, 0, 50, 120)) }

    private fun pagesOf(id: String, sentenceId: Int) = texts.getValue(id).mapNotNull { text -> text.blocks.getOrNull(sentenceId)?.let { text.pages[it.pageIndex].label } }

    private inner class Walk(val random: Random) {
        val gates = mutableListOf<CompletableDeferred<Unit>>()
        val looks = mutableListOf<Deferred<Boolean>>()

        /** What else waits for an answer. */
        val answers = mutableListOf<Job>()
        val newTexts = mutableListOf<Job>()

        fun silence(how: () -> Unit) {
            how()
            isSilenceWanted = true
        }

        fun anyBook() = ids.random(random)

        fun anotherBook() = (ids - setOfNotNull(state.documentId)).random(random)

        /** Now and then that of "c" can't be read. */
        fun text(id: String): Document = when {
            id in library.removed -> throw LectriceError(ErrorName.DocumentNotFound)
            id == "c" && random.nextInt(8) == 0 -> throw LectriceError(ErrorName.DocumentDamaged)
            else -> texts.getValue(id).last()
        }

        fun remove(id: String) {
            val isHeard = id == state.documentId
            answers += scope.launch(Dispatchers.Main.immediate) {
                controller.stopFor(id)
                library.removed += id
                controller.stopFor(id)
                gone += id
            }
            if (isHeard && state.onItsWay?.plays != true) isSilenceWanted = true
        }

        fun bringBackRemoved() {
            library.removed -= gone
            gone.clear()
        }

        fun makeAnew(id: String) {
            val before = texts.getValue(id)
            val text = madeAnew(id, from = random.nextInt(SENTENCES), added = random.nextInt(1, 30)).copy(toc = before.first().toc)
            before += text
            library.texts[id] = text
            newTexts += scope.launch(Dispatchers.Main.immediate) { controller.readAgain(id) }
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
        speech.install(*ModelSpec.entries.toTypedArray())
        speech.pauseMs = { it.pauses.ordinal * 300 }
        library.footnotes["a"] = setOf(20, 30, SENTENCES - 1)
        library.footnotes["b"] = setOf(0, 21, 31)
        settings.sources["b"] = AudioSource.Generated
        ids.forEach { library.texts[it] = texts.getValue(it).last() }
        for (seed in 1..10) {
            // Else whatever the voice is asked to say fails.
            speech.speaks = seed % 2 == 0
            walk(seed, calls = 100)
        }
        assertEquals("engines in memory", 1, speech.mostInMemory)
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
            val isTextNew = walk.newTexts.any { !it.isCompleted }
            plays.clear()
            if (step.starts) isSilenceWanted = false
            step.does(walk)
            check(where)
            repeat(walk.random.nextInt(4)) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(1)
            }
            check("$where, a moment later")
            checkQuiet(where)
            if (false in plays) {
                assertTrue("$where stopped $was, now $state", step.stops || isStopExplained(was))
                // With another book it can also be off because that one has no chapters.
                if (isTimerOver(was) && was.documentId == state.documentId && !step.starts) isSilenceWanted = true
                check("$where, stopped")
            }
            if (step.quiet && was.isListenedTo && was.onItsWay == null) {
                val isStopped = false in plays
                assertTrue("$where stopped it", !isStopped || isTimerOver(was) || isGone())
                // Once the timer has ended the voice, the book that is looked at is the heard one.
                if (isStopped && state.documentId != was.documentId) return@repeat
                assertEquals("$where changed the heard book", was.documentId, state.documentId)
                // The voice reads on meanwhile, here faster than anywhere else. In a new text the same sentence has another number.
                val goneOn = checkNotNull(sentence) - checkNotNull(was.currentSentenceId)
                assertTrue("$where moved it by $goneOn", goneOn in 0..20 || isTextNew)
            }
        }
        walk.openGates()
        until("an answer for everybody, seed $seed") { state.onItsWay == null && (walk.looks + walk.answers + walk.newTexts).all { it.isCompleted } }
        settle()
        check("seed $seed at the end")
        val isSilent = player.playbackState in setOf(Player.STATE_IDLE, Player.STATE_ENDED)
        assertFalse("seed $seed: silent, and everybody believes that it reads: $state", isSilent && player.playWhenReady)
        checkText("seed $seed")
        checkListening("seed $seed", walk)
        val isFromFile = state.documentId != null && state.source == AudioSource.Audiobook
        // They are closed on a thread of their own, and stay so: a file that was given up can't be opened again.
        until("closed files, seed $seed") { slicers.count { it.openUri != null } <= if (isFromFile) 1 else 0 }
    }

    /** Whatever could not be read or loaded meanwhile, the next change brings the newest text. */
    private fun checkText(where: String) {
        val heard = state.documentId ?: return
        val change = scope.launch(Dispatchers.Main.immediate) {
            controller.setReadAloud(state.readAloud)
            controller.readAgain(heard)
        }
        until("the new text, $where") { change.isCompleted }
        assertEquals("$where: the newest text", pagesOf(heard, checkNotNull(sentence)).last(), state.pageLabel)
    }

    /** Whatever was before, the book that somebody listens to plays, with what was just chosen for it. */
    private fun checkListening(where: String, walk: Walk) {
        walk.bringBackRemoved()
        controller.setSleepTimer(SleepTimer.Off)
        isSilenceWanted = false
        val id = walk.anyBook()
        val source = AudioSource.entries.random(walk.random)
        controller.setAudioSource(id, source)
        listenTo(id) { texts.getValue(id).last() }
        arrive()
        settle()
        check("$where, listening to $id")
        assertEquals("$where: listening to $id", id to source, state.documentId to state.source)
        assertTrue("$where: $id is silent, $state", player.playWhenReady || isGone())
    }

    /** What is pressed meanwhile asks for no speech either. */
    private fun checkQuiet(where: String) {
        fun isAnybodyThere() = isAppInFront || player.playWhenReady
        val asked = askedUntilThen
        if (isAnybodyThere()) {
            askedUntilThen = null
        } else if (asked != null) {
            assertEquals("$where: sentences that nobody waits for", asked, speech.asked.size)
        } else {
            // One can be on its way.
            settle()
            if (!isAnybodyThere()) askedUntilThen = speech.asked.size
        }
    }

    /** The voice or the file, or what was left of the book. */
    private fun isGone() = state.status in setOf(PlaybackStatus.VoiceMissing, PlaybackStatus.VoiceFailed, PlaybackStatus.Finished) || state.audiobookMissing

    /** By what happens by itself, or by what was asked for earlier. */
    private fun isStopExplained(was: PlaybackState): Boolean {
        val isBackAtPausedBook = was.onItsWay?.plays == false && state.documentId == was.onItsWay?.documentId
        val isNoteOpen = state.documentId != was.documentId && state.isWaiting
        return isTimerOver(was) || isBackAtPausedBook || isNoteOpen || isGone()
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
            assertTrue("$where: page ${state.pageLabel} of $sentence", state.pageLabel in pagesOf(heard, checkNotNull(sentence)))
        }
        assertFalse("$where: a removed book", heard in gone || controller.waiting.value?.documentId in gone)
        assertEquals("$where: both know who plays", player.playWhenReady, state.isPlaying)
        assertFalse("$where: it is heard and waits", heard != null && heard == controller.waiting.value?.documentId)
        assertTrue("$where: a place of a book that nobody heard", everHeard.containsAll(library.saved.map { it.first }))
        if (state.wasPlayed) assertEquals("$where: a restart brings it", settings.settings.value.lastPlayedDocumentId, heard)
        if (isSilenceWanted) assertFalse("$where: nobody asked for a voice", state.isListenedTo || state.onItsWay?.plays == true)
    }
}
