package app.lectrice

import app.lectrice.core.model.AppMessage
import app.lectrice.core.model.BookThatWaits
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.HelperNotice
import app.lectrice.core.model.PlaybackNotice
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.plus
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the player, the computer and the phone's storage have to say, without any screen. */
@OptIn(ExperimentalCoroutinesApi::class)
class MessageCenterTest {
    private val player = PlayerWithOneBook()
    private val helper = MutableSharedFlow<HelperNotice>(extraBufferCapacity = 1)
    private val placeProblem = MutableStateFlow<ErrorName?>(null)

    private val a = BookThatWaits("a", "The Long Book", "265")
    private val b = BookThatWaits("b", "Quarterly Notes", "9")
    private val BookThatWaits.message get() = AppMessage.Waits(documentId, title, pageLabel)

    private val TestScope.main: CoroutineScope get() = backgroundScope + UnconfinedTestDispatcher(testScheduler)

    private fun test(isInSight: Boolean = true, body: suspend TestScope.(MessageCenter) -> Unit) = runTest {
        val messages = MessageCenter(player, helper, placeProblem, main) { testScheduler.currentTime }
        if (isInSight) messages.comesInSight()
        body(messages)
    }

    private fun TestScope.pass(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    private fun TestScope.assertSeenFor(ms: Long, message: AppMessage, messages: MessageCenter) {
        assertEquals(message, messages.seen.value)
        pass(ms - 1)
        assertEquals("until the end", message, messages.seen.value)
        pass(1)
        assertEquals(false, messages.seen.value == message)
    }

    @Test
    fun `a book that waits and a sleep timer that has no chapters, told in the same moment`() = test { messages ->
        player.waiting.value = a
        player.notices.emit(PlaybackNotice.NoChapters)
        assertSeenFor(10_000, a.message, messages)
        assertEquals("nobody can go back any more, so its text isn't kept", listOf("forget a"), player.pressed)
        assertSeenFor(4_000, AppMessage.NoChapters, messages)
        assertEquals(null, messages.seen.value)
        assertEquals(listOf("forget a"), player.pressed)
    }

    @Test
    fun `what each source says`() = test { messages ->
        val told = listOf<Pair<suspend () -> Unit, AppMessage>>(
            suspend { player.notices.emit(PlaybackNotice.SentenceLeftOut) } to AppMessage.SentenceLeftOut,
            suspend { player.notices.emit(PlaybackNotice.NotOpened("Quarterly Notes")) } to AppMessage.NotOpened("Quarterly Notes"),
            suspend { player.notices.emit(PlaybackNotice.ModelNotLoaded("Full quality", "Fast", lowMemory = true)) } to AppMessage.ModelNotLoaded("Full quality", "Fast", lowMemory = true),
            suspend { helper.emit(HelperNotice.ComputerLost) } to AppMessage.ComputerLost,
            suspend { placeProblem.value = ErrorName.StorageFull } to AppMessage.PlaceNotSaved(isStorageFull = true),
            suspend { placeProblem.value = ErrorName.StorageFailed } to AppMessage.PlaceNotSaved(isStorageFull = false),
        )
        for ((tell, message) in told) {
            tell()
            assertSeenFor(4_000, message, messages)
        }
    }

    @Test
    fun `a place that can't be saved is said once, and again only after it worked`() = test { messages ->
        placeProblem.value = ErrorName.StorageFull
        pass(4_000)
        placeProblem.value = ErrorName.StorageFull
        assertEquals(null, messages.seen.value)
        placeProblem.value = null
        placeProblem.value = ErrorName.StorageFull
        assertEquals(AppMessage.PlaceNotSaved(isStorageFull = true), messages.seen.value)
    }

    @Test
    fun `a place that couldn't be saved while nobody looked is told however late, but not once it is saved`() = test(isInSight = false) { messages ->
        placeProblem.value = ErrorName.StorageFull
        pass(3_600_000)
        messages.comesInSight()
        assertEquals(AppMessage.PlaceNotSaved(isStorageFull = true), messages.seen.value)
        messages.goesOutOfSight()
        placeProblem.value = null
        messages.comesInSight()
        assertEquals(null, messages.seen.value)
    }

    @Test
    fun `the way back is taken once, and a second press takes nothing from the next message`() = test { messages ->
        messages.post(AppMessage.Added("c", "one.pdf"))
        player.waiting.value = a
        messages.press(a.message)
        messages.press(a.message)
        assertEquals("the text isn't forgotten before it is used", listOf("back to a"), player.pressed)
        assertEquals(AppMessage.Added("c", "one.pdf"), messages.seen.value)
        pass(120_000)
        assertEquals(listOf("back to a"), player.pressed)
    }

    @Test
    fun `a book that is removed takes its message with it`() = test { messages ->
        player.waiting.value = a
        player.waiting.value = null
        assertEquals(null, messages.seen.value)
        messages.press(a.message)
        pass(120_000)
        assertEquals(emptyList<String>(), player.pressed)
    }

    /** The player is ahead of the message, which hears of everything one turn later. */
    @Test
    fun `the button and the end of the time are only about the book that the message names`() = runTest {
        // Told only when something runs.
        val messages = MessageCenter(player, helper, placeProblem, backgroundScope) { testScheduler.currentTime }.apply { comesInSight() }
        player.waiting.value = a
        runCurrent()
        assertEquals(a.message, messages.seen.value)
        player.waiting.value = b
        messages.press(a.message)
        assertEquals("not back to a book that nobody has been told of", emptyList<String>(), player.pressed)
        runCurrent()
        assertEquals(b.message, messages.seen.value)

        player.waiting.value = a
        testScheduler.advanceTimeBy(10_000)
        player.waiting.value = b
        messages.hold(false)
        runCurrent()
        assertEquals("nor is it forgotten", emptyList<String>() to b.message, player.pressed to messages.seen.value)
    }

    @Test
    fun `a book that gives way while another one waits has its own time`() = test { messages ->
        player.waiting.value = a
        pass(9_000)
        player.waiting.value = b
        assertSeenFor(10_000, b.message, messages)
        assertEquals(listOf("forget b"), player.pressed)
    }

    @Test
    fun `another name for the book that waits doesn't start its time again`() = test { messages ->
        player.waiting.value = a
        pass(9_000)
        player.waiting.value = a.copy(title = "Another Name")
        assertSeenFor(1_000, a.copy(title = "Another Name").message, messages)
        assertEquals(listOf("forget a"), player.pressed)
    }

    @Test
    fun `without a window a book that waits is forgotten after two minutes`() = test(isInSight = false) { messages ->
        player.waiting.value = a
        pass(119_999)
        assertEquals(emptyList<String>() to null, player.pressed to messages.seen.value)
        pass(1)
        assertEquals(listOf("forget a"), player.pressed)
    }

    @Test
    fun `time stands still while nobody can see it, under a finger and behind the screen's own`() = test { messages ->
        player.waiting.value = a
        pass(2_000)
        messages.goesOutOfSight()
        assertEquals(null, messages.seen.value)
        pass(60_000)
        messages.comesInSight()
        messages.hold(true)
        pass(60_000)
        messages.hold(false)
        assertSeenFor(8_000, a.message, messages)

        player.notices.emit(PlaybackNotice.SentenceLeftOut)
        pass(1_000)
        messages.screenHasOwn(true)
        assertEquals(null, messages.seen.value)
        pass(10_000)
        messages.screenHasOwn(false)
        assertSeenFor(3_000, AppMessage.SentenceLeftOut, messages)
    }

    /** Left by Back and opened again at once, the app can have its new window before the old one has ended. */
    @Test
    fun `an old window that goes doesn't hide what the new one shows`() = test { messages ->
        messages.comesInSight()
        messages.goesOutOfSight()
        player.waiting.value = a
        assertEquals(a.message, messages.seen.value)
    }
}
