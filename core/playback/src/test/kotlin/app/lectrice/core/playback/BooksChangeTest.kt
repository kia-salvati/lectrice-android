package app.lectrice.core.playback

import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.BookPlace
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.OnItsWay
import app.lectrice.core.model.PlaybackNotice
import app.lectrice.core.model.PlaybackSpeed
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.SleepTimer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** A book is removed, its text is made anew, it gets another name or other audio, or the app comes back after its process was ended. */
internal class BooksChangeTest : PlayerTest() {
    private fun begin(call: suspend () -> Unit) = scope.launch(Dispatchers.Main) { call() }

    private fun finish(call: suspend () -> Unit) {
        val job = begin(call)
        until("end of the call") { job.isCompleted }
        settle()
    }

    private fun remove(id: String) = finish { controller.stopFor(id) }

    // ---- Removed ------------------------------------------------------------------------------------------------

    @Test
    fun `the heard book is removed - nothing is left of it, and its place was written before`() {
        play("a", 10)
        controller.setSleepTimer(SleepTimer.Minutes(5, 300_000))
        val write = gate().also { library.slowSave = it }
        controller.next()
        val removal = begin { controller.stopFor("a") }
        settle()
        assertEquals("it stops at once", null, state.documentId)
        assertFalse("the place isn't written yet", removal.isCompleted)
        write.complete(Unit)
        until("end of the call") { removal.isCompleted }
        assertEquals("a" to 11, library.saved.last())

        val written = library.saved.size
        settle()
        assertEquals(PlaybackState(speed = state.speed, voiceId = state.voiceId), state)
        assertEquals("the lock screen", 0 to null, player.mediaItemCount to player.mediaMetadata.title)
        assertFalse(player.playWhenReady)
        until("the end of its file") { slicers.single().isEnded }
        assertEquals(written, library.saved.size)
    }

    @Test
    fun `another book is removed - the heard one goes on`() {
        play("a", 10)
        controller.setSleepTimer(SleepTimer.EndOfChapter)
        val plays = recordPlays()
        remove("b")
        assertHeard("a", 10)
        assertEquals(emptyList<Boolean>() to SleepTimer.EndOfChapter, plays to state.sleep)
    }

    /** Its place is still being written: it gave way a moment ago. */
    @Test
    fun `the book that waits is removed - there is no way back, and its place was written before`() {
        play("a", 10)
        val write = gate().also { library.slowSave = it }
        controller.next()
        play("b", 20)
        val plays = recordPlays()
        val removal = begin { controller.stopFor("a") }
        settle()
        assertEquals(null, controller.waiting.value)
        assertFalse(removal.isCompleted)
        write.complete(Unit)
        until("end of the call") { removal.isCompleted }
        assertEquals("a" to 11, library.saved.last { it.first == "a" })
        controller.goBackToWaiting()
        settle()
        assertHeard("b", 20)
        assertEquals(emptyList<Boolean>(), plays)
    }

    @Test
    fun `a book on its way is removed - it doesn't come, and the heard one goes on`() {
        val ways = listOf<Pair<String, () -> Unit>>("b" to { listenTo("b") }, "a" to controller::goBackToWaiting)
        play("a", 10)
        play("c", 20)
        for ((id, wants) in ways) {
            val order = slow(id)
            wants()
            settle()
            assertEquals(OnItsWay(id, plays = true), state.onItsWay)
            remove(id)
            assertEquals(null, state.onItsWay)
            order.complete(Unit)
            settle()
            assertHeard("c", 20)
            assertTrue(player.playWhenReady)
        }
    }

    @Test
    fun `a book that is looked at is removed - the reader gets its answer`() {
        val order = slow("b")
        val answer = look("b")
        settle()
        remove("b")
        order.complete(Unit)
        until("answer") { answer.isCompleted }
        assertFalse(runBlocking { answer.await() })
        assertEquals(null, state.documentId)
    }

    /** Else it would read all night: the timer was meant for whatever is heard. */
    @Test
    fun `the heard book is removed while another one is about to take over - that one comes, and the timer goes on`() {
        play("a", 10)
        controller.setSleepTimer(SleepTimer.Minutes(5, 300_000))
        val order = slow("b")
        listenTo("b", 20)
        settle()
        remove("a")
        assertEquals(null to OnItsWay("b", plays = true), state.documentId to state.onItsWay)
        order.complete(Unit)
        playsAt("b", 20)
        assertTrue(state.sleep is SleepTimer.Minutes)
        assertEquals("there is no way back to it", null, controller.waiting.value)
    }

    @Test
    fun `the heard book is removed while another one is looked at - that one comes, paused`() {
        play("a", 10)
        controller.pause()
        controller.setSleepTimer(SleepTimer.Minutes(5, 300_000))
        val order = slow("b")
        look("b")
        settle()
        remove("a")
        order.complete(Unit)
        until("book b") { state.documentId == "b" }
        settle()
        assertHeard("b", 0)
        assertEquals(false to SleepTimer.Off, player.playWhenReady to state.sleep)
    }

    @Test
    fun `the heard book is removed - the way back to the one before stays`() {
        play("a", 10)
        play("b", 20)
        remove("b")
        assertEquals("a", controller.waiting.value?.documentId)
        controller.goBackToWaiting()
        playsAt("a", 10)
    }

    @Test
    fun `it is brought back and opened again - it is at its place`() {
        play("a", 10)
        controller.next()
        remove("a")
        look("a")
        until("book a") { state.documentId == "a" }
        assertHeard("a", 11)
        assertFalse(player.playWhenReady)
    }

    // ---- Another name -------------------------------------------------------------------------------------------

    @Test
    fun `a book gets another name while it is on its way`() {
        val text = gate()
        listenTo("a") {
            text.await()
            book("a")
        }
        settle()
        controller.retitle("b", "Not this one")
        controller.retitle("a", "Another name")
        text.complete(Unit)
        arrive()
        settle()
        assertEquals("Another name", state.title)
        assertEquals(setOf<CharSequence?>("Another name"), itemsInPlayer.map { it.mediaMetadata.albumTitle }.toSet())
    }

    // ---- Its audio ----------------------------------------------------------------------------------------------

    @Test
    fun `the source of a book that is only shown changes nothing about the heard one`() {
        useVoice()
        play("a", 10)
        val plays = recordPlays()
        controller.setAudioSource("b", AudioSource.Generated)
        settle()
        assertEquals(AudioSource.Audiobook to AudioSource.Audiobook, state.source to settings.sources["a"])
        assertEquals("only the file of the heard book was looked up", 1, slicers.size)
        assertEquals(emptyList<Boolean>(), plays)
        listenTo("b", 20)
        playsAt("b", 20)
        assertEquals("it counts as soon as it is heard", AudioSource.Generated, state.source)
    }

    @Test
    fun `the source of the heard book changes in place`() {
        useVoice()
        play("a", 10)
        controller.setAudioSource("a", AudioSource.Generated)
        until("speech") { state.source == AudioSource.Generated }
        settle()
        assertHeard("a", 10)
        assertTrue(player.playWhenReady)
    }

    @Test
    fun `the state has the times of the file for as long as the book plays from it`() {
        useVoice()
        open("a", 190)
        assertEquals(10 * SENTENCE_MS / 1_000.0, state.fileTimes!!.secondsBetween(190, null, PlaybackSpeed.X1), 0.0)
        controller.setAudioSource("a", AudioSource.Generated)
        until("source") { state.source == AudioSource.Generated }
        assertNull(state.fileTimes)
    }

    @Test
    fun `the source is chosen while the book is on its way - it comes with it`() {
        useVoice()
        val lookUp = gate().also { audiobooks.slow["b"] = it }
        listenTo("b", 20)
        settle()
        controller.setAudioSource("b", AudioSource.Generated)
        lookUp.complete(Unit)
        playsAt("b", 20)
        assertEquals(AudioSource.Generated, state.source)
    }

    /** "Listen" to a file that was linked again: the one before is gone, so the book can't be played before the new one is there. */
    @Test
    fun `the source is chosen and the book listened to at once - it plays as soon as it can`() {
        audiobooks.missing += "a"
        listenTo("a", 10)
        until("the missing file") { state.audiobookMissing }
        audiobooks.missing -= "a"
        val lookUp = gate().also { audiobooks.slow["a"] = it }
        controller.setAudioSource("a", AudioSource.Audiobook)
        listenTo("a")
        settle()
        assertEquals(OnItsWay("a", plays = true), state.onItsWay)
        lookUp.complete(Unit)
        playsAt("a", 10)
        assertFalse(state.audiobookMissing)
        assertEquals(1, slicers.count { it.openUri != null })
    }

    @Test
    fun `silence is wanted right after the source was chosen and the book listened to - it stays silent`() {
        useVoice()
        play("a", 10)
        controller.pause()
        val lookUp = gate().also { audiobooks.slow["a"] = it }
        controller.setAudioSource("a", AudioSource.Generated)
        controller.setAudioSource("a", AudioSource.Audiobook)
        listenTo("a")
        controller.pause()
        lookUp.complete(Unit)
        settle()
        assertHeard("a", 10)
        assertFalse(player.playWhenReady)
    }

    @Test
    fun `a sentence is pressed right after the source was chosen - it is read first, and there is a way back`() {
        useVoice()
        library.places["a"] = BookPlace(10, null)
        play("a", 10)
        controller.pause()
        controller.setAudioSource("a", AudioSource.Generated)
        listenTo("a", 60)
        playsAt("a", 60)
        assertEquals(AudioSource.Generated to 10, state.source to state.jumps.backTo)
    }

    @Test
    fun `what was chosen comes in just before the book that is to be heard with it - it plays`() {
        useVoice("a")
        play("a", 10)
        controller.pause()
        val chosen = gate().also { library.slow["a"] = it }
        settings.update { it.copy(readAloud = ReadAloud(footnotes = true)) }
        settle()
        val listened = gate().also { library.slow["a"] = it }
        listenTo("a")
        settle()
        chosen.complete(Unit)
        until("footnotes") { state.readAloud.footnotes }
        settle()
        assertFalse(player.playWhenReady)
        listened.complete(Unit)
        playsAt("a", 10)
        assertEquals("a book doesn't wait for itself", null, controller.waiting.value)
    }

    /** It has what was chosen already. Once more, its sentence would be started again. */
    @Test
    fun `the book that is to be heard with what was chosen comes in first - it doesn't come twice`() {
        play("a", 10)
        controller.pause()
        val chosen = gate().also { audiobooks.slow["a"] = it }
        controller.setAudioSource("a", AudioSource.Audiobook)
        settle()
        val listened = gate().also { audiobooks.slow["a"] = it }
        listenTo("a")
        settle()
        listened.complete(Unit)
        playsAt("a", 10)
        chosen.complete(Unit)
        settle()
        assertHeard("a", 10)
        assertEquals("before, and with what was chosen", 2, slicers.size)
    }

    // ---- Its text is made anew ----------------------------------------------------------------------------------

    /** The core has moved the place, as it does. */
    private fun makeAnew(id: String, from: Int, placeAt: Int? = null) {
        library.texts[id] = madeAnew(id, from)
        if (placeAt != null) library.places[id] = BookPlace(placeAt, System.currentTimeMillis())
    }

    private fun readAgain(id: String) = finish { controller.readAgain(id) }

    @Test
    fun `the text is the same at the sentence - it goes on without a break, and then with the new text`() {
        useVoice("a")
        play("a", 10)
        val plays = recordPlays()
        val sentencePlaying = player.currentMediaItem
        makeAnew("a", from = 12, placeAt = 150)
        readAgain("a")
        assertHeard("a", 10)
        assertSame("it wasn't started again", sentencePlaying, player.currentMediaItem)
        controller.jumpTo(20)
        assertEquals("sentence 15 of before", "101" to "Sentence 15.", state.pageLabel to player.mediaMetadata.title.toString())
        assertEquals(emptyList<Boolean>(), plays)
    }

    @Test
    fun `its number means another sentence now - it goes on where the core has moved the place`() {
        for (source in listOf(AudioSource.Audiobook, AudioSource.Generated)) {
            useVoice()
            settings.sources["a"] = source
            library.texts.clear()
            play("a", 10)
            val plays = recordPlays()
            makeAnew("a", from = 4, placeAt = 15)
            readAgain("a")
            assertHeard("a", 15)
            assertEquals("Sentence 10.", player.mediaMetadata.title.toString())
            assertEquals(source to emptyList<Boolean>(), state.source to plays)
            remove("a")
        }
    }

    /** A book can say "Yes." on many pages. */
    @Test
    fun `its number means the same words on another page - it goes on where the core has moved the place`() {
        play("a", 10)
        library.texts["a"] = book("a").run { copy(blocks = blocks.map { it.copy(sentences = it.sentences.map { sentence -> sentence.copy(pageIndex = sentence.pageIndex + 1) }) }) }
        library.places["a"] = BookPlace(40, System.currentTimeMillis())
        readAgain("a")
        assertHeard("a", 40)
    }

    @Test
    fun `a paused book is made anew - it stays paused, at its place`() {
        play("a", 10)
        controller.pause()
        settle()
        makeAnew("a", from = 4, placeAt = 15)
        readAgain("a")
        assertHeard("a", 15)
        assertFalse(player.playWhenReady)
        assertTrue(state.wasPlayed)
    }

    /** What can be read of a damaged book doesn't always tell its place. */
    @Test
    fun `the core knows no place any more - it goes on near where it was, not at the beginning`() {
        play("a", 10)
        controller.pause()
        settle()
        library.places.clear()
        makeAnew("a", from = 4)
        readAgain("a")
        assertHeard("a", 10)
    }

    /** Every import of a book asks for this, also when it was there and nothing was wrong with it. */
    @Test
    fun `nothing has changed - the sentence isn't even started again`() {
        play("a", 10)
        val sentencePlaying = player.currentMediaItem
        readAgain("a")
        assertHeard("a", 10)
        assertSame(sentencePlaying, player.currentMediaItem)
        assertEquals("its file wasn't opened again", 1 to 1, library.textsRead.get() to slicers.size)
    }

    @Test
    fun `a book that nobody hears is made anew - the heard one goes on`() {
        play("a", 10)
        makeAnew("b", from = 4)
        readAgain("b")
        assertHeard("a", 10)
        assertEquals("its reader reads it", 0, library.textsRead.get())
    }

    /** Until the new text is there the book reads on, and its place is kept with numbers that mean other sentences by now. */
    @Test
    fun `it reads on while the new text loads - then its place is written with the new number`() {
        play("a", 10)
        makeAnew("a", from = 4, placeAt = 15)
        val lookUp = gate().also { audiobooks.slow["a"] = it }
        val reading = begin { controller.readAgain("a") }
        settle()
        controller.next()
        until("the old number") { library.saved.lastOrNull() == "a" to 11 }
        lookUp.complete(Unit)
        until("end of the call") { reading.isCompleted }
        assertHeard("a", 15)
        until("the new number") { library.saved.last() == "a" to 15 }
    }

    /** Its number is another one now. */
    @Test
    fun `a way back after a jump is gone with the old text`() {
        library.places["a"] = BookPlace(10, null)
        play("a", 10)
        controller.jumpTo(60)
        assertEquals(10, state.jumps.backTo)
        until("its place") { library.saved.lastOrNull() == "a" to 60 }
        makeAnew("a", from = 4, placeAt = 65)
        readAgain("a")
        assertHeard("a", 65)
        assertEquals(null, state.jumps.backTo)
    }

    @Test
    fun `the new text has no chapters - the timer that waits for the end of one goes off, and that is told`() {
        val told = CopyOnWriteArrayList<PlaybackNotice>()
        scope.launch(Dispatchers.Unconfined) { controller.notices.collect(told::add) }
        controller.listenTo("a", 10) { book("a", 0, 100) }
        playsAt("a", 10)
        controller.setSleepTimer(SleepTimer.EndOfChapter)
        makeAnew("a", from = 150)
        readAgain("a")
        assertEquals(SleepTimer.Off to listOf(PlaybackNotice.NoChapters), state.sleep to told.toList())
        assertHeard("a", 10)
        assertTrue(player.playWhenReady)
    }

    /** What was read of a damaged book can be its name, too. */
    @Test
    fun `a repaired book can have another name`() {
        play("a", 10)
        library.texts["a"] = book("a").copy(title = "Another name")
        readAgain("a")
        assertEquals("Another name", state.title)
        assertEquals("its file wasn't opened again", 1, slicers.size)
    }

    /** The newer change replaces the older one, and does its work, too. */
    @Test
    fun `another source and another text at the same time both count`() {
        useVoice()
        val changes = listOf<() -> Unit>({ controller.setAudioSource("a", AudioSource.Generated) }, { begin { controller.readAgain("a") } })
        for (order in listOf(changes, changes.reversed())) {
            settings.sources["a"] = AudioSource.Audiobook
            library.texts.clear()
            play("a", 10)
            makeAnew("a", from = 4, placeAt = 15)
            // Neither of them is ready before both are asked for.
            val load = slow("a")
            order.forEach { it() }
            settle()
            load.complete(Unit)
            until("speech") { state.source == AudioSource.Generated }
            settle()
            assertHeard("a", 15)
            assertEquals("Sentence 10.", player.mediaMetadata.title.toString())
            remove("a")
        }
    }

    @Test
    fun `another source is chosen just before the text is read again, which hasn't changed - it counts`() {
        useVoice()
        play("a", 10)
        controller.setAudioSource("a", AudioSource.Generated)
        readAgain("a")
        assertEquals(AudioSource.Generated, state.source)
        assertHeard("a", 10)
    }

    @Test
    fun `who asks for the new text waits also when another change takes the place of his own`() {
        useVoice()
        play("a", 10)
        makeAnew("a", from = 4, placeAt = 15)
        val lookUp = gate().also { library.slow["a"] = it }
        settings.sources["a"] = AudioSource.Generated
        val reading = begin { controller.readAgain("a") }
        settle()
        settings.update { it.copy(readAloud = ReadAloud(footnotes = true)) }
        settle()
        assertFalse(reading.isCompleted)
        lookUp.complete(Unit)
        until("end of the call") { reading.isCompleted }
        assertHeard("a", 15)
    }

    @Test
    fun `a new text that can't be read leaves everything as it was, and the next change brings it`() {
        useVoice("a")
        play("a", 10)
        makeAnew("a", from = 4, placeAt = 15)
        library.removed += "a"
        readAgain("a")
        assertHeard("a", 10)
        assertTrue(player.playWhenReady)
        library.removed -= "a"
        settings.update { it.copy(readAloud = ReadAloud(footnotes = true)) }
        until("the new text") { state.readAloud.footnotes }
        settle()
        assertHeard("a", 15)
    }

    @Test
    fun `it gives way to another book before the new text is there - the way back leads to the new one`() {
        play("a", 10)
        controller.pause()
        settle()
        makeAnew("a", from = 4, placeAt = 15)
        val lookUp = gate().also { audiobooks.slow["a"] = it }
        val reading = begin { controller.readAgain("a") }
        settle()
        play("b", 20)
        assertTrue("nobody waits for it any more", reading.isCompleted)
        lookUp.complete(Unit)
        controller.goBackToWaiting()
        arrive()
        settle()
        assertHeard("a", 15)
        assertEquals("Sentence 10.", player.mediaMetadata.title.toString())
    }

    @Test
    fun `a book that waits or is on its way is made anew - it comes with the new text`() {
        play("a", 10)
        play("c", 20)
        makeAnew("a", from = 4, placeAt = 15)
        readAgain("a")
        controller.goBackToWaiting()
        playsAt("a", 15)
        assertEquals("Sentence 10.", player.mediaMetadata.title.toString())

        val order = slow("b")
        listenTo("b")
        settle()
        makeAnew("b", from = 4, placeAt = 25)
        readAgain("b")
        order.complete(Unit)
        playsAt("b", 25)
        assertEquals("Sentence 20.", player.mediaMetadata.title.toString())
    }

    /** The core doesn't know a sentence of the player: only another text explains that. */
    @Test
    fun `the player finds out by itself that the text is another one`() {
        useVoice("a")
        val answer = gate()
        speech.instead = { asked ->
            if (asked.sentenceId == 20u) {
                runBlocking { answer.await() }
                throw LectriceError(ErrorName.SentenceNotFound)
            }
            null
        }
        play("a", 20)
        makeAnew("a", from = 4, placeAt = 25)
        answer.complete(Unit)
        until("the new place") {
            passTime(20)
            sentence == 25
        }
        assertEquals("Sentence 20.", player.mediaMetadata.title.toString())
    }

    // ---- A backup -----------------------------------------------------------------------------------------------

    @Test
    fun `a backup is restored - the heard book keeps its place, and what is read aloud and its name follow`() {
        useVoice("a")
        library.footnotes["a"] = setOf(11)
        play("a", 10)
        val plays = recordPlays()
        library.places["a"] = BookPlace(150, 1_000)
        settings.update { it.copy(readAloud = ReadAloud(footnotes = true)) }
        controller.retitle("a", "Another name")
        until("footnotes") { state.readAloud.footnotes }
        settle()
        assertEquals("Another name" to 10, state.title to sentence)
        controller.next()
        assertEquals("a footnote", 11, sentence)
        assertEquals(emptyList<Boolean>(), plays)
    }

    // ---- After the process was ended ----------------------------------------------------------------------------

    private fun bringBack() = scope.async(Dispatchers.Main) { controller.bringBack() }

    private fun assertBroughtBack(): Boolean = bringBack().let { answer ->
        until("answer") { answer.isCompleted }
        runBlocking { answer.await() }
    }

    private fun wasPlayedLast(id: String) = settings.update { it.copy(lastPlayedDocumentId = id) }

    @Test
    fun `the book played last is brought back, paused at its place`() {
        library.places["a"] = BookPlace(25, 1_000)
        wasPlayedLast("a")
        assertTrue(assertBroughtBack())
        assertHeard("a", 25)
        assertEquals(PlaybackStatus.Paused to true, state.status to state.wasPlayed)
        play("b", 20)
        assertEquals("he had listened to it", "a", controller.waiting.value?.documentId)
    }

    @Test
    fun `a book that is there stays`() {
        play("a", 10)
        wasPlayedLast("b")
        val plays = recordPlays()
        for (rest in listOf<() -> Unit>({}, controller::pause)) {
            rest()
            assertTrue(assertBroughtBack())
            assertHeard("a", 10)
        }
        assertEquals("only the pause", listOf(false), plays)
    }

    /** A headset, and the app that is opened at the same time. */
    @Test
    fun `two ask for it at the same time - it is loaded once`() {
        wasPlayedLast("a")
        val order = slow("a")
        val answers = List(2) { bringBack().also { settle() } }
        assertEquals(OnItsWay("a", plays = false, isBroughtBack = true), state.onItsWay)
        order.complete(Unit)
        until("answers") { answers.all { it.isCompleted } }
        assertEquals(listOf(true, true), runBlocking { answers.map { it.await() } })
        assertEquals(1 to 1, library.textsRead.get() to slicers.size)
        assertHeard("a", 0)
    }

    private fun bringBackWhile(id: String, isOpened: (CompletableDeferred<Unit>) -> Unit) {
        wasPlayedLast("a")
        val order = slow(id)
        look(id)
        settle()
        val answer = bringBack()
        settle()
        assertEquals("that one goes first", OnItsWay(id, plays = false), state.onItsWay)
        isOpened(order)
        until("answer") { answer.isCompleted }
        assertTrue(runBlocking { answer.await() })
        settle()
    }

    @Test
    fun `a book that somebody opens goes first`() {
        bringBackWhile("b") { it.complete(Unit) }
        assertHeard("b", 0)
        assertFalse("nobody began to listen to it", state.wasPlayed)
    }

    @Test
    fun `a book that somebody opens goes first, and if it doesn't come, the one played last does`() {
        bringBackWhile("b") { it.completeExceptionally(LectriceError(ErrorName.StorageFailed)) }
        assertHeard("a", 0)
        assertTrue(state.wasPlayed)
    }

    @Test
    fun `it is opened while it is brought back - it comes once, as the one that was played`() {
        wasPlayedLast("a")
        val order = slow("a")
        bringBack()
        settle()
        val answer = look("a")
        settle()
        order.complete(Unit)
        until("answer") { answer.isCompleted }
        assertTrue(runBlocking { answer.await() })
        assertHeard("a", 0)
        assertEquals(true to 1, state.wasPlayed to slicers.size)
    }

    @Test
    fun `another one is opened while it is brought back - only that one comes`() {
        wasPlayedLast("a")
        val order = slow("a")
        val answer = bringBack()
        settle()
        look("b")
        until("book b") { state.documentId == "b" }
        order.complete(Unit)
        until("answer") { answer.isCompleted }
        assertTrue("a book is there", runBlocking { answer.await() })
        assertHeard("b", 0)
    }

    @Test
    fun `play is pressed while it is brought back - it plays`() {
        wasPlayedLast("a")
        val order = slow("a")
        bringBack()
        settle()
        listenTo("a")
        order.complete(Unit)
        playsAt("a", 0)
    }

    @Test
    fun `no book was played, or it is gone - there is none`() {
        assertFalse(assertBroughtBack())
        wasPlayedLast("a")
        library.removed += "a"
        assertFalse(assertBroughtBack())
        assertEquals(null to null, state.documentId to state.onItsWay)
    }

    @Test
    fun `the window is closed while it is brought back - it doesn't come any more`() {
        wasPlayedLast("a")
        val order = slow("a")
        val answer = bringBack()
        settle()
        controller.closed()
        order.complete(Unit)
        until("answer") { answer.isCompleted }
        assertFalse(runBlocking { answer.await() })
        assertEquals(null, state.documentId)
    }
}
