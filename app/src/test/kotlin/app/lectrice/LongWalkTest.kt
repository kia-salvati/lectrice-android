package app.lectrice

import androidx.media3.common.util.UnstableApi
import app.lectrice.core.data.ModelSpec
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.PlaybackSpeed
import app.lectrice.core.model.SleepTimer
import app.lectrice.feature.reader.ReaderWish
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import kotlin.random.Random

/**
 * Whatever is pressed, on whichever screen and in any order: the voice stops only for a reason and speaks only for somebody, everything about it is of
 * one book, and a book that is only looked at stays as it is. The screens' view models, the player and all that lies between them are the real ones
 * ([WalkingProcess]); only what the core, the files and the engine do is invented. What is always so is in [Walk].
 */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(application = WalkingApplication::class, qualifiers = "w412dp-h800dp-xhdpi")
internal class LongWalkTest {
    @Test
    fun `a thousand steps`() {
        for (seed in 1..SEEDS) walk(seed, steps = 1_000 / SEEDS)
    }

    /** The same seed takes the same steps, but how far the player's own threads are at each of them differs. */
    fun walk(seed: Int, steps: Int) {
        ShadowLog.clear()
        val walk = Walk(Random(seed))
        try {
            walk.start()
            repeat(steps) { walk.step(ALL_STEPS) }
            walk.end()
        } catch (error: Throwable) {
            throw AssertionError("seed $seed, ${walk.path}: ${error.message}", error)
        } finally {
            walk.close()
        }
        val private = ShadowLog.getLogs().map { it.msg.orEmpty() }.filter { it.contains(Regex("Invented|entence \\d")) }
        assertEquals("seed $seed: names and words in the log", emptyList<String>(), private)
    }

    private companion object {
        const val SEEDS = 5

        val WAYS = listOf(
            Step("open", 10, isQuiet = true) { anyBook()?.let { show(it, ReaderWish.Look) } },
            Step("listen", 8) { anyBook()?.let { id -> expected.ask { show(id, ReaderWish.Listen) } } },
            Step("back", 8, isQuiet = true) { navigator.pop() },
            Step("settings", 3, isQuiet = true) { navigator.push(Screen.Settings) },
            Step("storage", 2, isQuiet = true) { navigator.push(Screen.Storage()) },
            Step("library", 4, isQuiet = true) { navigator.resetTo(Screen.Library) },
            Step("a sheet opens or closes", 3, isQuiet = true) { app.isCovered = !app.isCovered },
            Step("the Listen view opens or closes", 2, isQuiet = true) { app.isScreenUsed = !app.isScreenUsed },
            Step("larger letters", 4, isQuiet = true) { makeLetters(size = if (random.nextBoolean()) 1f else 1.3f) },
            Step("Home", 3, isQuiet = true) { leaveForHome() },
            Step("back to the app", 12, Needs.NoWindow, isQuiet = true) { openApp() },
            Step("closed", 1, isQuiet = true) { closeForGood(isSwiped = false) },
            Step("swiped away", 2, isQuiet = true) { closeForGood(isSwiped = true) },
            Step("the process ends", 2) { endProcess(comesBack = true) },
            Step("the process ends unseen", 1, Needs.NoWindow) { endProcess(comesBack = false) },
        )
        val SMALL_PLAYER_AND_MESSAGES = listOf(
            Step("small player: words", 3, isQuiet = true) { press("Back to") },
            Step("small player: play or pause", 5) { playPauseInSmallPlayer() },
            Step("small player: next", 2) { press("Next sentence") },
            Step("small player: previous", 2) { press("Previous sentence") },
            Step("Go back", 5) { goBackToWaiting() },
            Step("Open", 2, isQuiet = true) { press("Open") },
        )
        val READER = listOf(
            Step("reader: play or pause", 8, Needs.Reader) { playPauseInReader() },
            Step("reader: Listen to", 5, Needs.Reader) { expected.ask { reader.listen() } },
            Step("reader: sentence", 5, Needs.Reader) { pressSentence() },
            Step("reader: play from here", 3, Needs.Reader) { expected.ask { reader.playFrom(anySentence()) } },
            Step("reader: chapter", 4, Needs.Reader) { reader.goToChapter(listOf(0, 50, 120).random(random)) },
            Step("reader: place found", 3, Needs.Reader, isQuiet = true) { reader.lookAtPlace(anySentence()) },
            Step("reader: its last sentence", 2, Needs.Reader) { pressSentence { lastSentence() } },
            Step("reader: slider", 1, Needs.Reader) { reader.seekTo(random.nextFloat()) },
            Step("reader: back after a jump", 2, Needs.Reader) { reader.goBack() },
            Step("reader: next section", 1, Needs.Reader) { reader.nextSection() },
            Step("reader: footnotes", 2, Needs.Reader) { reader.setReadFootnotes(random.nextBoolean()) },
            Step("reader: source", 4, Needs.Reader) { reader.setAudioSource(AudioSource.entries.random(random)) },
            Step("a note begins", 4, Needs.Reader) { beginNote() },
            Step("a note ends", 5, Needs.Reader) { endWait { reader.closeNote() } },
        )
        val OUTSIDE = listOf(
            Step("a sample", 3) { app.samples.play(WalkingVoices.ids.random(random)) },
            Step("the sample ends", 3, Needs.Nothing) { endWait { app.sample.end() } },
            Step("the sample is stopped", 1) { endWait { app.samples.stop() } },
            Step("headset: play", 4, Needs.Nothing) { playInSession() },
            Step("headset: pause", 3, Needs.Nothing) { expected.silence { app.session.pause() } },
            Step("headset: stop", 1, Needs.Nothing) { expected.silence { app.stop() } },
            Step("the card is swiped away", 3, Needs.NoWindow) { if (!state.isPlaying) expected.silence { app.stop() } },
            Step("lock screen: next", 2, Needs.Nothing) { app.session.seekToNext() },
            Step("lock screen: previous", 2, Needs.Nothing) { app.session.seekToPrevious() },
            Step("the headset is pulled out", 2, Needs.Nothing) { pullOutHeadset() },
            Step("another app takes the sound", 1, Needs.Nothing) { loseSound() },
            Step("a call begins or ends", 4, Needs.Nothing, isQuiet = true) { call() },
        )
        val CHOICES = listOf(
            Step("sleep timer", 3) { setTimer(listOf(SleepTimer.Off, SleepTimer.EndOfChapter, SleepTimer.Minutes(1, 3_000)).random(random)) },
            Step("speed", 2, isQuiet = true) { app.player.setSpeed(PlaybackSpeed.ALL.random(random)) },
            Step("pauses", 3, isQuiet = true) { choosePauses() },
            Step("a sample of the pauses", 3) { hearPauses() },
            Step("words are switched", 3, isQuiet = true) { switchWords() },
            Step("voice", 2, isQuiet = true) { app.player.setVoice(WalkingVoices.ids.random(random)) },
            Step("voice model", 2, isQuiet = true) { useModel(ModelSpec.entries.random(random), works = true) },
            Step("voice model that fails", 2, isQuiet = true) { useModel(ModelSpec.entries.random(random), works = false) },
            Step("a backup is restored", 2, isQuiet = true) { restoreBackup() },
            Step("another name", 2, Needs.Library, isQuiet = true) { rename() },
        )
        val BOOKS = listOf(
            Step("a PDF is picked", 4, Needs.Library, isQuiet = true) { library.pickedPdf(anyFile()) },
            Step("a PDF is sent", 3, isQuiet = true) { send(anyFile()) },
            Step("yes to the PDF", 8, Needs.Library, isQuiet = true) { library.uiState.value.incomingConfirm?.let { library.acceptIncoming(it.key) } },
            Step("the heard book is removed", 1) { state.documentId?.let(::remove) },
            Step("another book is removed", 2, isQuiet = true) { anyOtherBook()?.let(::remove) },
            Step("Undo", 8, Needs.Library, isQuiet = true) { undo() },
        )
        val TIME = listOf(
            Step("some time", 10, Needs.Nothing, isQuiet = true) { pass(frames = random.nextInt(2, 20)) },
            Step("more time", 1, Needs.Nothing, isQuiet = true) { pass(frames = 150) },
            Step("a book is slow", 5, Needs.Nothing, isQuiet = true) { slowBook() },
            Step("an import is slow", 3, Needs.Nothing, isQuiet = true) { slowImport() },
            Step("a sentence can't be read", 1, Needs.Nothing, isQuiet = true) { breakSentence() },
            Step("what was slow is ready", 6, Needs.Nothing, isQuiet = true) { openGates() },
        )
        val ALL_STEPS = WAYS + SMALL_PLAYER_AND_MESSAGES + READER + OUTSIDE + CHOICES + BOOKS + TIME
    }
}
