package app.lectrice.core.playback

import android.os.Looper
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.BookPlace
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.PlaybackNotice
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.SleepTimer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/** Books and what is changed about them come into the player as a whole, or not at all. */
internal class BookLoadingTest : PlayerTest() {
    private fun failure() = gate().apply { completeExceptionally(LectriceError(ErrorName.StorageFailed)) }

    // ---- Another book -------------------------------------------------------------------------------------------

    @Test
    fun `another book is opened - the place of the one before is kept`() {
        open("a", 10)
        controller.next()
        open("b", 20)
        assertHeard("b", 20)
        assertFalse(player.playWhenReady)
        assertEquals(PlaybackStatus.Paused, state.status)
        until("place of a") { library.saved.lastOrNull() == "a" to 11 }
        settle()
        assertTrue("nobody listened to b", library.saved.none { it.first == "b" })
    }

    @Test
    fun `another book is listened to - speech is made ahead for that one only`() {
        fun isMadeAhead(id: String) = controller.readAhead.speak(id) { planAhead -> planAhead }
        useVoice("a", "b")
        open("a", 10)
        controller.play()
        assertTrue(isMadeAhead("a"))
        play("b", 20)
        assertEquals(false to true, isMadeAhead("a") to isMadeAhead("b"))
    }

    @Test
    fun `a book that can't be loaded leaves the one before in the player, with its own sound`() {
        open("a", 10)
        controller.setSleepTimer(SleepTimer.EndOfChapter)
        settings.sources["b"] = AudioSource.Generated
        library.slow["b"] = failure()
        look("b")
        settle()
        assertHeard("a", 10)
        assertEquals(SleepTimer.EndOfChapter, state.sleep)
        session.play()
        assertTrue(player.playWhenReady)
        until("file of a") { slicers.single().openUri == "file:///a.m4b" }
    }

    @Test
    fun `an opening and a change of the heard book don't replace each other`() {
        useVoice()
        open("a", 10)
        val lookUp = gate().also { audiobooks.slow["b"] = it }
        look("b")
        settle()
        controller.setAudioSource("a", AudioSource.Generated)
        settle()
        assertEquals("a" to AudioSource.Generated, state.documentId to state.source)
        lookUp.complete(Unit)
        until("book b") { state.documentId == "b" }
        assertHeard("b", 0)
    }

    @Test
    fun `a change that is still loading ends with its book`() {
        useVoice("a")
        open("a", 10)
        val lookUp = gate().also { audiobooks.slow["a"] = it }
        controller.setAudioSource("a", AudioSource.Audiobook)
        settle()
        open("b", 20)
        lookUp.complete(Unit)
        settle()
        assertHeard("b", 20)
        assertEquals("it counts the next time", AudioSource.Audiobook, settings.sources["a"])
    }

    /** A call that fails ends with its error also when nobody wants its answer any more. */
    @Test
    fun `a change ends with its book also when the core fails just then`() {
        useVoice()
        open("a", 10)
        val asked = CountDownLatch(1)
        val answers = CountDownLatch(1)
        speech.onCall = {
            asked.countDown()
            answers.await()
        }
        controller.setAudioSource("a", AudioSource.Generated)
        until("a call") { asked.count == 0L }
        open("b", 20)
        answers.countDown()
        settle()
        assertHeard("b", 20)
        assertEquals(AudioSource.Audiobook, state.source)
    }

    /** After a media button Media3 puts a list in by itself, which it was given a moment before. */
    @Test
    fun `an item of the book before means nothing any more`() {
        open("a", 10)
        val ofBefore = player.getMediaItemAt(5)
        open("b", 20)
        player.setMediaItem(ofBefore)
        settle()
        assertEquals("b" to 20, state.documentId to state.currentSentenceId)
        assertTrue(library.saved.none { it.first == "b" })
    }

    // ---- Errors of the book before ------------------------------------------------------------------------------

    /** The player tries a sentence four times within three seconds, then it tells the error. */
    private fun failFourTimes(attempts: AtomicInteger) {
        val deadline = System.nanoTime() + 5_000_000_000
        while (attempts.get() < ATTEMPTS) {
            check(System.nanoTime() < deadline) { "only ${attempts.get()} attempts" }
            passTime()
        }
    }

    /** The clock of all threads but this one, whose messages wait. */
    private fun passTime() {
        ShadowSystemClock.advanceBy(Duration.ofMillis(50))
        Thread.sleep(2)
    }

    @Test
    fun `a sentence of the book before that fails while another one loads is not that one's fault`() {
        open("a", 10)
        val attempts = AtomicInteger()
        slicers.single().onSlice = {
            attempts.incrementAndGet()
            throw LectriceError(ErrorName.FileUnreadable)
        }
        controller.play()
        settle()
        failFourTimes(attempts)
        repeat(20) { passTime() }
        val order = gate().also { library.slow["b"] = it }
        settings.sources["b"] = AudioSource.Generated
        listenTo("b", 20)
        settle()
        order.complete(Unit)
        until("book b") { state.documentId == "b" }
        assertHeard("b", 20)
        assertFalse(state.audiobookMissing)
    }

    /** The player learns of the error on its own thread while the other book goes in on this one, and tells it with that book's list. */
    @Test
    fun `a sentence of the book before that fails while another one goes in doesn't stop that one`() {
        open("a", 10)
        val attempts = AtomicInteger()
        val lastAttempt = CountDownLatch(1)
        slicers.single().onSlice = {
            if (attempts.incrementAndGet() == ATTEMPTS) lastAttempt.await()
            throw LectriceError(ErrorName.FileUnreadable)
        }
        controller.play()
        settle()
        failFourTimes(attempts)
        scope.launch(Dispatchers.Unconfined) {
            controller.state.collect {
                if (it.documentId != "b" || lastAttempt.count == 0L) return@collect
                lastAttempt.countDown()
                repeat(50) { passTime() }
            }
        }
        val told = CopyOnWriteArrayList<PlaybackNotice>()
        scope.launch(Dispatchers.Unconfined) { controller.notices.collect(told::add) }
        listenTo("b", 20)
        until("book b") { state.documentId == "b" }
        until("file of b") { slicers.last().openUri == "file:///b.m4b" }
        settle()
        assertHeard("b", 20)
        assertTrue(player.playWhenReady)
        assertFalse(state.audiobookMissing)
        assertEquals("nothing is left out", emptyList<PlaybackNotice>(), told)
    }

    // ---- Changes of the heard book ------------------------------------------------------------------------------

    /** Every status that the state told from now on. */
    private fun recordStatus() = mutableSetOf<PlaybackStatus>().also { seen ->
        scope.launch(Dispatchers.Unconfined) { controller.state.collect { seen += it.status } }
    }

    @Test
    fun `another source comes in without a pause`() {
        useVoice()
        open("a", 10)
        controller.play()
        controller.next()
        val plays = recordPlays()
        val seen = recordStatus()
        for (source in listOf(AudioSource.Generated, AudioSource.Audiobook)) {
            val lookUp = gate().also { audiobooks.slow["a"] = it }
            controller.setAudioSource("a", source)
            settle()
            lookUp.complete(Unit)
            until("$source") { state.source == source }
            settle()
            assertHeard("a", 11)
        }
        assertEquals(emptyList<Boolean>(), plays)
        assertFalse(PlaybackStatus.Paused in seen)
        until("the end of the file before") { slicers.map { it.isEnded } == listOf(true, false) }
    }

    @Test
    fun `another source comes in during a call, and is heard after it`() {
        useVoice()
        open("a", 10)
        controller.play()
        val endCall = beginCall()
        controller.setAudioSource("a", AudioSource.Generated)
        until("speech") { state.source == AudioSource.Generated }
        settle()
        assertTrue("the call goes on", player.playWhenReady && state.isInterrupted)
        endCall()
        assertTrue("after it", player.playWhenReady && !state.isInterrupted)
    }

    @Test
    fun `speech instead of the audiobook stops the reading when there is no voice`() {
        open("a", 10)
        controller.play()
        controller.setAudioSource("a", AudioSource.Generated)
        until("speech") { state.source == AudioSource.Generated }
        assertEquals(false to PlaybackStatus.VoiceMissing, player.playWhenReady to state.status)
        controller.setAudioSource("a", AudioSource.Audiobook)
        until("audiobook") { state.source == AudioSource.Audiobook }
        assertEquals("a file needs no voice", PlaybackStatus.Paused, state.status)
    }

    @Test
    fun `an audiobook that can't be read stops the reading, and the voice doesn't go on instead`() {
        useVoice("a")
        open("a", 10)
        controller.play()
        audiobooks.missing += "a"
        controller.setAudioSource("a", AudioSource.Audiobook)
        until("audiobook") { state.source == AudioSource.Audiobook }
        assertEquals(false to PlaybackStatus.Paused, player.playWhenReady to state.status)
        assertTrue(state.audiobookMissing)
    }

    /** After another cleaning its sentences have other numbers, and those of the file would be some sentences off. */
    @Test
    fun `an audiobook is looked up for the text that is read`() {
        library.texts["a"] = book("a").copy(cleanerVersion = 5)
        look("a") { book("a").copy(cleanerVersion = 5) }
        until("book a") { state.documentId == "a" }
        library.texts["a"] = madeAnew("a", from = 4).copy(cleanerVersion = 21)
        val change = scope.launch(Dispatchers.Main) { controller.readAgain("a") }
        until("the new text") { change.isCompleted }
        assertEquals(listOf("a" to 5, "a" to 21), audiobooks.askedFor.distinct())
    }

    @Test
    fun `a change that can't be loaded leaves the book as it was`() {
        open("a", 10)
        controller.play()
        library.slow["a"] = failure()
        controller.setAudioSource("a", AudioSource.Generated)
        settle()
        assertHeard("a", 10)
        assertTrue(player.playWhenReady)
        assertEquals(AudioSource.Audiobook, state.source)
        assertFalse(slicers.single().isEnded)
    }

    /**
     * [EngineHost.unload] leaves it to the one who holds it. Whether it is loaded afterwards says nothing: the player also asks for the next sentences
     * while it is paused, and has it loaded again.
     */
    @Test
    fun `the voice is held exactly while it reads`() {
        fun isHeld(): Boolean {
            val before = speech.unloads.get()
            runBlocking {
                engine.ensureLoaded()
                engine.unload("test")
            }
            return speech.unloads.get() == before
        }
        useVoice("b")
        open("a", 10)
        controller.play()
        assertFalse("a file", isHeld())
        controller.setAudioSource("a", AudioSource.Generated)
        until("speech") { state.source == AudioSource.Generated }
        assertTrue("speech", isHeld())
        controller.setAudioSource("a", AudioSource.Audiobook)
        until("a file") { state.source == AudioSource.Audiobook }
        assertFalse("a file again", isHeld())
        listenTo("b", 20)
        until("book b") { state.documentId == "b" }
        assertTrue("another book", isHeld())
        controller.pause()
        assertFalse("paused", isHeld())
    }

    @Test
    fun `a name given while a change loads stays`() {
        useVoice("a")
        open("a", 10)
        val lookUp = gate().also { audiobooks.slow["a"] = it }
        controller.setAudioSource("a", AudioSource.Audiobook)
        settle()
        controller.retitle("a", "Another name")
        lookUp.complete(Unit)
        until("a file") { state.source == AudioSource.Audiobook }
        assertEquals(setOf<CharSequence?>("Another name"), itemsInPlayer.map { it.mediaMetadata.albumTitle }.toSet())
    }

    // ---- What is read aloud -------------------------------------------------------------------------------------

    private val withFootnotes = ReadAloud(footnotes = true)

    /** As the reader and the backup do it. */
    private fun choose(readAloud: ReadAloud) {
        settings.update { it.copy(readAloud = readAloud) }
        controller.setReadAloud(readAloud)
    }

    @Test
    fun `the sentence that plays goes on when something else is left out`() {
        useVoice("a")
        library.footnotes["a"] = setOf(12)
        settings.update { it.copy(readAloud = withFootnotes) }
        open("a", 10)
        controller.play()
        val plays = recordPlays()
        choose(ReadAloud())
        until("no footnotes") { !state.readAloud.footnotes }
        settle()
        assertHeard("a", 10)
        controller.next()
        controller.next()
        assertHeard("a", 13)
        assertEquals(emptyList<Boolean>(), plays)
    }

    private fun leaveOutTheSentenceAt(footnote: Int) {
        useVoice("a")
        library.footnotes["a"] = setOf(footnote)
        settings.update { it.copy(readAloud = withFootnotes) }
        open("a", footnote)
        choose(ReadAloud())
        until("no footnotes") { !state.readAloud.footnotes }
        settle()
    }

    @Test
    fun `a sentence that isn't read any more gives way to the next one`() {
        leaveOutTheSentenceAt(10)
        assertHeard("a", 11)
    }

    @Test
    fun `at the end of the book it gives way to the one before, not to the first`() {
        leaveOutTheSentenceAt(SENTENCES - 1)
        assertHeard("a", SENTENCES - 2)
    }

    @Test
    fun `what was chosen for the book before doesn't come to another one`() {
        useVoice("a", "b")
        library.footnotes["a"] = setOf(20)
        settings.update { it.copy(readAloud = withFootnotes) }
        open("a", 10)
        val order = gate().also { library.slow["a"] = it }
        choose(ReadAloud())
        settle()
        open("b", 20)
        order.complete(Unit)
        settle()
        assertHeard("b", 20)
    }

    @Test
    fun `what is chosen while a book loads counts for it`() {
        useVoice("b")
        library.footnotes["b"] = setOf(20)
        library.places["b"] = BookPlace(20, null)
        settings.update { it.copy(readAloud = withFootnotes) }
        val order = gate().also { library.slow["b"] = it }
        look("b")
        settle()
        choose(ReadAloud())
        order.complete(Unit)
        until("book b") { state.documentId == "b" }
        settle()
        assertEquals(ReadAloud(), state.readAloud)
        assertHeard("b", 21)
    }

    /** The core doesn't know the sentence any more: its order is asked for again. */
    private fun loseSentence20() {
        useVoice("a", "b")
        speech.instead = { if (it.sentenceId == 20u) throw LectriceError(ErrorName.SentenceNotFound) else null }
        open("a", 20)
        library.footnotes["a"] = setOf(20)
    }

    @Test
    fun `an order that has changed is loaded again, and the reading goes on`() {
        loseSentence20()
        controller.play()
        val plays = recordPlays()
        until("sentence 21") {
            passTime(20)
            sentence == 21
        }
        settle()
        assertHeard("a", 21)
        assertTrue(player.playWhenReady)
        assertEquals(emptyList<Boolean>(), plays)
    }

    @Test
    fun `an order that is loaded again doesn't come to another book`() {
        loseSentence20()
        val order = gate().also { library.slow["a"] = it }
        controller.play()
        until("the book is read again") {
            passTime(20)
            library.textsRead.get() == 1
        }
        listenTo("b", 20)
        order.complete(Unit)
        settle()
        assertHeard("b", 20)
    }

    private companion object {
        /** Of Media3's loader for one sentence. */
        const val ATTEMPTS = 4
    }
}
