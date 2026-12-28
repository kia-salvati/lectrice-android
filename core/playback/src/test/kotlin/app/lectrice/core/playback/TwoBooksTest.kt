package app.lectrice.core.playback

import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.BookPlace
import app.lectrice.core.model.BookThatWaits
import app.lectrice.core.model.Document
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.OnItsWay
import app.lectrice.core.model.PlaybackNotice
import app.lectrice.core.model.PlaybackStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** One book is heard. Another one is looked at, takes over, and gives it back. */
internal class TwoBooksTest : PlayerTest() {
    private fun answer(id: String): Boolean = look(id).let { answer ->
        until("answer") { answer.isCompleted }
        runBlocking { answer.await() }
    }

    // ---- Looking ------------------------------------------------------------------------------------------------

    @Test
    fun `a book that is only looked at asks for nothing while somebody listens`() {
        play("a", 10)
        val plays = recordPlays()
        for (listens in listOf<() -> Unit>({}, controller::waitForNote)) {
            listens()
            val answer = look("b") { error("its text isn't needed") }
            until("answer") { answer.isCompleted }
            assertFalse(runBlocking { answer.await() })
            assertEquals(null, state.onItsWay)
            assertHeard("a", 10)
        }
        assertEquals("only the note", listOf(false), plays)
        assertTrue(library.saved.none { it.first == "b" })
    }

    @Test
    fun `a book that is opened while nobody listens is the heard one, at its place and paused`() {
        library.places["b"] = BookPlace(25, 1_000)
        play("a", 10)
        controller.pause()
        assertTrue(answer("b"))
        assertHeard("b", 25)
        assertEquals(PlaybackStatus.Paused, state.status)
        assertEquals("Invented b" to "102", state.title to state.pageLabel)
        assertEquals("nobody began to listen to it", false, state.wasPlayed)
        assertEquals("a", settings.settings.value.lastPlayedDocumentId)
        assertEquals("nothing is said about the one before", null, controller.waiting.value)
        settle()
        assertEquals("a" to 10, library.saved.last())
    }

    @Test
    fun `the heard book is opened again - it is the heard one, and nothing is loaded`() {
        play("a", 10)
        assertTrue(answer("a"))
        controller.pause()
        assertTrue(answer("a"))
        assertHeard("a", 10)
        assertEquals(1, slicers.size)
    }

    @Test
    fun `a look that is left changes nothing, whatever it waits for`() {
        play("a", 10)
        controller.pause()
        val order = slow("b")
        for (open in listOf({ look("b") { awaitCancellation() } }, { look("b") })) {
            val answer = open()
            settle()
            assertEquals(OnItsWay("b", plays = false), state.onItsWay)
            answer.cancel()
            settle()
            assertEquals(null, state.onItsWay)
        }
        order.complete(Unit)
        settle()
        assertHeard("a", 10)
    }

    @Test
    fun `a book that can't be opened is only shown`() {
        play("a", 10)
        controller.pause()
        failToLoad("b")
        assertFalse(answer("b"))
        assertHeard("a", 10)
        assertEquals(null, state.onItsWay)
    }

    @Test
    fun `a book is left at once and another one opened - only that one comes`() {
        val order = slow("b")
        val left = look("b")
        settle()
        assertTrue(answer("c"))
        order.complete(Unit)
        until("answer") { left.isCompleted }
        assertFalse(runBlocking { left.await() })
        assertHeard("c", 0)
    }

    @Test
    fun `the heard book is opened while another one is on its way to be looked at - that one stays out`() {
        play("a", 10)
        controller.pause()
        val order = slow("b")
        look("b")
        settle()
        assertTrue(answer("a"))
        order.complete(Unit)
        settle()
        assertHeard("a", 10)
    }

    // ---- Play while another book is looked at -------------------------------------------------------------------

    private fun startWhileLookedAt(start: () -> Unit) {
        play("a", 10)
        controller.pause()
        val order = slow("b")
        val answer = look("b")
        settle()
        start()
        assertTrue(player.playWhenReady)
        order.complete(Unit)
        until("answer") { answer.isCompleted }
        settle()
        assertFalse(runBlocking { answer.await() })
        assertHeard("a", 10)
        assertTrue(player.playWhenReady)
    }

    @Test
    fun `play while another book is looked at - the heard one plays, in the app`() = startWhileLookedAt(controller::play)

    @Test
    fun `play while another book is looked at - the heard one plays, on the lock screen`() = startWhileLookedAt(session::play)

    /** The rule is asked again when the book is ready, whatever started the other one. */
    @Test
    fun `play while another book is looked at - the heard one plays, whoever starts it`() = startWhileLookedAt(player::play)

    @Test
    fun `play and pause while another book is looked at - that one stays out`() {
        play("a", 10)
        controller.pause()
        val order = slow("b")
        look("b")
        settle()
        controller.play()
        controller.pause()
        order.complete(Unit)
        settle()
        assertHeard("a", 10)
        assertFalse(player.playWhenReady)
    }

    /** The play button of a book that still loads. */
    @Test
    fun `a book that is looked at is listened to - it comes once and plays`() {
        val order = slow("b")
        val answer = look("b")
        settle()
        listenTo("b")
        assertEquals(OnItsWay("b", plays = true), state.onItsWay)
        order.complete(Unit)
        playsAt("b", 0)
        assertTrue(runBlocking { answer.await() })
        assertEquals(1, slicers.size)
    }

    @Test
    fun `it is pressed again - the book comes paused`() {
        val order = slow("b")
        val answer = look("b")
        settle()
        listenTo("b")
        controller.pause()
        assertEquals(OnItsWay("b", plays = false), state.onItsWay)
        order.complete(Unit)
        until("answer") { answer.isCompleted }
        assertHeard("b", 0)
        assertFalse(player.playWhenReady)
    }

    @Test
    fun `a book that is listened to while it loads comes also when its reader is left`() {
        val order = slow("b")
        val answer = look("b")
        settle()
        listenTo("b")
        answer.cancel()
        settle()
        assertEquals(OnItsWay("b", plays = true), state.onItsWay)
        controller.pause()
        assertEquals("nobody looks at it any more", null, state.onItsWay)
        order.complete(Unit)
        settle()
        assertEquals(null, state.documentId)
    }

    // ---- Taking over --------------------------------------------------------------------------------------------

    @Test
    fun `another book takes over - the one before reads on until that one is there, and nothing is paused`() {
        play("a", 10)
        controller.next()
        val plays = recordPlays()
        val order = slow("b")
        listenTo("b", 25)
        assertEquals(OnItsWay("b", plays = true), state.onItsWay)
        controller.next()
        settle()
        assertHeard("a", 12)
        order.complete(Unit)
        playsAt("b", 25)
        assertEquals(emptyList<Boolean>(), plays)
        assertEquals(BookThatWaits("a", "Invented a", "101"), controller.waiting.value)
        assertEquals(true to "b", state.wasPlayed to settings.settings.value.lastPlayedDocumentId)
        assertEquals("a" to 12, library.saved.last { it.first == "a" })
    }

    @Test
    fun `the button is pressed twice - the book is loaded once, and the sentence pressed last counts`() {
        play("a", 10)
        val order = slow("b")
        listenTo("b", 20)
        settle()
        listenTo("b", 30)
        listenTo("b")
        order.complete(Unit)
        playsAt("b", 30)
        assertEquals(2, slicers.size)
    }

    @Test
    fun `a third book takes over before the second is there - the first one waits`() {
        play("a", 10)
        val order = slow("b")
        listenTo("b")
        settle()
        listenTo("c")
        playsAt("c", 0)
        order.complete(Unit)
        settle()
        assertHeard("c", 0)
        assertEquals("a", controller.waiting.value?.documentId)
    }

    @Test
    fun `a third book is looked at while the second is about to take over - it is only shown`() {
        play("a", 10)
        for (rest in listOf<() -> Unit>({}, controller::pause)) {
            rest()
            val order = slow("b")
            listenTo("b")
            settle()
            assertFalse(answer("c"))
            assertFalse("it isn't there yet", answer("b"))
            order.complete(Unit)
            playsAt("b", 0)
            play("a", 10)
        }
    }

    @Test
    fun `the heard book is listened to while another one is on its way - that one stays out`() {
        play("a", 10)
        controller.pause()
        val order = slow("b")
        listenTo("b")
        settle()
        listenTo("a", 40)
        assertEquals(null, state.onItsWay)
        order.complete(Unit)
        playsAt("a", 40)
    }

    @Test
    fun `a book that can't be loaded costs the one before nothing, and is told`() {
        val told = CopyOnWriteArrayList<PlaybackNotice>()
        scope.launch(Dispatchers.Unconfined) { controller.notices.collect(told::add) }
        play("a", 10)
        val plays = recordPlays()
        failToLoad("b")
        listenTo("b")
        arrive()
        listenTo("b") { throw LectriceError(ErrorName.DocumentDamaged) }
        arrive()
        settle()
        assertHeard("a", 10)
        assertEquals(emptyList<Boolean>() to null, plays to controller.waiting.value)
        assertEquals("whose text is missing knows it already", listOf(PlaybackNotice.NotOpened("Invented b")), told)
    }

    @Test
    fun `a reader that is left before the text is there takes its wish along`() {
        play("a", 10)
        val text = scope.async<Document>(Dispatchers.Main) { awaitCancellation() }
        listenTo("b") { text.await() }
        settle()
        assertEquals(OnItsWay("b", plays = true), state.onItsWay)
        text.cancel()
        arrive()
        settle()
        assertHeard("a", 10)
        assertTrue(player.playWhenReady)
    }

    @Test
    fun `the audiobook of the next book is gone - it stands there, and there is a way back`() {
        play("a", 10)
        audiobooks.missing += "b"
        listenTo("b")
        arrive()
        settle()
        assertEquals("b" to true, state.documentId to state.audiobookMissing)
        assertFalse(player.playWhenReady)
        controller.goBackToWaiting()
        playsAt("a", 10)
    }

    /** No voice is installed, and the audiobook of the one before needs none. */
    @Test
    fun `what was wrong with a book says nothing about the next one`() {
        play("a", 10)
        controller.pause()
        settings.sources["b"] = AudioSource.Generated
        listenTo("b")
        arrive()
        settle()
        assertEquals(PlaybackStatus.VoiceMissing, state.status)
        controller.goBackToWaiting()
        arrive()
        settle()
        assertHeard("a", 10)
        assertEquals(PlaybackStatus.Paused, state.status)
    }

    // ---- Where a book starts ------------------------------------------------------------------------------------

    private val longAgo = System.currentTimeMillis() - 3_600_000

    @Test
    fun `a sentence that is pressed is read first, however long ago the book was heard`() {
        library.places["b"] = BookPlace(100, longAgo)
        play("a", 10)
        listenTo("b", 25)
        playsAt("b", 25)
        assertEquals("the way back to its own place", 100, state.jumps.backTo)
    }

    @Test
    fun `without a sentence it goes on at its own place, after a long pause with a step back`() {
        library.places["b"] = BookPlace(100, longAgo)
        play("a", 10)
        listenTo("b")
        playsAt("b", 98)
        assertEquals(null, state.jumps.backTo)
    }

    /** The text of the reader that is still open, with the place it was opened at. */
    @Test
    fun `a book that was heard since its text was read goes on where it was heard`() {
        play("a", 10)
        val opened = book("b").copy(lastSentenceId = 20)
        listenTo("b", 25) { opened }
        playsAt("b", 25)
        repeat(3) { controller.next() }
        controller.goBackToWaiting()
        playsAt("a", 10)
        listenTo("b") { opened }
        playsAt("b", 28)
    }

    // ---- Going back ---------------------------------------------------------------------------------------------

    /** The voice begins at once in the book that is still there, and isn't taken away again by the one that comes. */
    @Test
    fun `Play on the way back to a paused book is meant for that book, too`() {
        play("a", 10)
        controller.pause()
        play("b", 20)
        controller.pause()
        val order = slow("a")
        controller.goBackToWaiting()
        assertEquals(OnItsWay("a", plays = false), state.onItsWay)
        controller.play()
        settle()
        val plays = recordPlays()
        order.complete(Unit)
        playsAt("a", 10)
        assertEquals(emptyList<Boolean>(), plays)
    }

    @Test
    fun `back to the book before - it goes on, once, and a restart would bring it`() {
        play("a", 10)
        play("b", 20)
        controller.next()
        val plays = recordPlays()
        val order = slow("a")
        controller.goBackToWaiting()
        assertEquals(OnItsWay("a", plays = true) to null, state.onItsWay to controller.waiting.value)
        controller.goBackToWaiting()
        order.complete(Unit)
        playsAt("a", 10)
        assertEquals(emptyList<Boolean>(), plays)
        assertEquals("nothing is said about the other one", null, controller.waiting.value)
        assertEquals("a", settings.settings.value.lastPlayedDocumentId)
        assertEquals("b" to 21, library.saved.last { it.first == "b" })
    }

    @Test
    fun `back to a book that was paused - the voice stops`() {
        play("a", 10)
        controller.pause()
        play("b", 20)
        controller.goBackToWaiting()
        arrive()
        settle()
        assertHeard("a", 10)
        assertFalse(player.playWhenReady)
        assertEquals(true to "a", state.wasPlayed to settings.settings.value.lastPlayedDocumentId)
        assertEquals("b" to 20, library.saved.last { it.first == "b" })
    }

    @Test
    fun `there is no way back once it is forgotten or the book is heard again`() {
        play("a", 10)
        play("b", 20)
        controller.forgetWaiting()
        controller.goBackToWaiting()
        settle()
        assertHeard("b", 20)
        play("a", 10)
        assertEquals("b", controller.waiting.value?.documentId)
        controller.pause()
        assertTrue(answer("b"))
        assertEquals(null, controller.waiting.value)
    }

    @Test
    fun `a book that waits or is heard gets another name`() {
        play("a", 10)
        play("b", 20)
        controller.retitle("a", "Another name")
        controller.retitle("b", "A third one")
        assertEquals("Another name" to "A third one", controller.waiting.value?.title to state.title)
        controller.goBackToWaiting()
        arrive()
        settle()
        assertEquals("Another name", state.title)
    }

    // ---- The end of the app -------------------------------------------------------------------------------------

    @Test
    fun `the window is closed while the first book is on its way - it doesn't come any more`() {
        for (wish in listOf<() -> Unit>({ look("a") }, { listenTo("a") })) {
            val order = slow("a")
            wish()
            settle()
            controller.closed()
            assertEquals(null, state.onItsWay)
            order.complete(Unit)
            settle()
            assertEquals(null, state.documentId)
        }
    }

    @Test
    fun `the window is closed while a book is read - the one that takes over still comes`() {
        play("a", 10)
        val order = slow("b")
        listenTo("b")
        settle()
        controller.closed()
        order.complete(Unit)
        playsAt("b", 0)
    }

    @Test
    fun `the app is swiped away while another book is about to take over - nothing comes, and nothing waits`() {
        play("c", 10)
        play("a", 10)
        controller.pause()
        val order = slow("b")
        listenTo("b")
        settle()
        controller.onSwipedAway()
        order.complete(Unit)
        settle()
        assertHeard("a", 10)
        assertFalse(player.playWhenReady)
        assertEquals(false to null, state.wasPlayed to controller.waiting.value)
    }

    @Test
    fun `a source that was chosen just before the app is swiped away still counts`() {
        play("a", 10)
        controller.pause()
        val lookUp = gate().also { audiobooks.slow["a"] = it }
        useVoice()
        controller.setAudioSource("a", AudioSource.Generated)
        controller.setAudioSource("a", AudioSource.Audiobook)
        settle()
        controller.setAudioSource("a", AudioSource.Generated)
        controller.onSwipedAway()
        lookUp.complete(Unit)
        settle()
        assertEquals(settings.sources["a"], state.source)
        assertFalse(player.playWhenReady)
    }
}
