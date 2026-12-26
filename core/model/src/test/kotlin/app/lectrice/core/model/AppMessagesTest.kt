package app.lectrice.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppMessagesTest {
    private var now = 1_000L
    private val messages = AppMessages { now }.apply { inSight(true) }
    private val waits = AppMessage.Waits("a", "The Long Book", "265")
    private val added = AppMessage.Added("b", "one.pdf")

    private fun pass(ms: Long) {
        now += ms
        messages.look()
    }

    /** It is seen for just [ms] from now on, and says itself when to look again. */
    private fun assertSeenFor(ms: Long, message: AppMessage) {
        assertEquals(message to ms, messages.seen to messages.lookAgainInMs)
        pass(ms - 1)
        assertEquals(message, messages.seen)
        pass(1)
        assertEquals(false, messages.seen == message)
    }

    @Test
    fun `each kind is seen for its time`() {
        for ((message, ms) in listOf(waits to 10_000L, added to 8_000L, AppMessage.AlreadyThere("b") to 8_000L, AppMessage.ComputerLost to 4_000L, AppMessage.PlaceNotSaved(true) to 4_000L)) {
            messages.post(message)
            assertSeenFor(ms, message)
            assertEquals(null to null, messages.seen to messages.lookAgainInMs)
        }
    }

    @Test
    fun `a higher one comes at once, and the lower one has its remaining time afterwards`() {
        messages.post(AppMessage.NoChapters)
        pass(1_000)
        messages.post(added)
        pass(3_000)
        messages.post(waits)
        assertSeenFor(10_000, waits)
        assertSeenFor(5_000, added)
        assertSeenFor(3_000, AppMessage.NoChapters)
        assertNull(messages.seen)
    }

    @Test
    fun `a lower one waits for a higher one`() {
        messages.post(waits)
        messages.post(AppMessage.NoChapters)
        assertSeenFor(10_000, waits)
        assertSeenFor(4_000, AppMessage.NoChapters)
    }

    @Test
    fun `the screen's own message comes before all others, and they lose no time by it`() {
        messages.post(added)
        pass(2_000)
        messages.post(waits)
        pass(3_000)
        messages.screenHasOwn(true)
        assertNull(messages.seen)
        pass(8_000)
        assertEquals("the way back is still there", null to waits, messages.seen to messages.waits)
        messages.screenHasOwn(false)
        assertSeenFor(7_000, waits)
        assertSeenFor(6_000, added)
    }

    @Test
    fun `behind a message of the screen that stays the way back ends after two minutes, too`() {
        messages.screenHasOwn(true)
        messages.post(waits)
        pass(119_999)
        assertEquals(waits, messages.waits)
        pass(1)
        assertNull(messages.waits)
    }

    @Test
    fun `added PDFs are counted together`() {
        messages.post(added)
        pass(7_000)
        messages.post(AppMessage.Added("c", "two.pdf"))
        assertEquals(AppMessage.SeveralAdded(2) to 8_000L, messages.seen to messages.lookAgainInMs)
        messages.post(AppMessage.Added("d", "three.pdf"))
        messages.post(AppMessage.AlreadyThere("e"))
        assertSeenFor(8_000, AppMessage.SeveralAdded(3))
        messages.post(added)
        assertEquals("counted anew after it was gone", added, messages.seen)
        messages.post(AppMessage.AlreadyThere("e"))
        assertEquals(AppMessage.AlreadyThere("e"), messages.seen)
    }

    @Test
    fun `a book that waits and a plain message are replaced by the next one`() {
        messages.post(AppMessage.SentenceLeftOut)
        pass(3_000)
        messages.post(AppMessage.ComputerLost)
        assertSeenFor(4_000, AppMessage.ComputerLost)
        messages.post(waits)
        pass(9_000)
        val other = AppMessage.Waits("b", "Quarterly Notes", "9")
        messages.post(other)
        assertSeenFor(10_000, other)
    }

    @Test
    fun `another name for the book that waits doesn't start its time again`() {
        messages.post(waits)
        pass(9_000)
        messages.post(waits.copy(title = "Another Name"))
        assertSeenFor(1_000, waits.copy(title = "Another Name"))
        assertNull(messages.waits)
    }

    @Test
    fun `time stands still while nobody can see it`() {
        messages.post(added)
        pass(3_000)
        messages.inSight(false)
        assertEquals(null to null, messages.seen to messages.lookAgainInMs)
        pass(3_600_000)
        messages.inSight(true)
        assertSeenFor(5_000, added)
    }

    @Test
    fun `time stands still under a finger or the focus`() {
        messages.post(AppMessage.ComputerLost)
        pass(3_000)
        messages.hold(true)
        assertNull(messages.lookAgainInMs)
        pass(120_000)
        assertEquals(AppMessage.ComputerLost, messages.seen)
        messages.hold(false)
        assertSeenFor(1_000, AppMessage.ComputerLost)
    }

    @Test
    fun `a plain one that nobody could see for a minute is dropped`() {
        messages.inSight(false)
        messages.post(AppMessage.ComputerLost)
        assertEquals(60_000L, messages.lookAgainInMs)
        pass(59_999)
        messages.inSight(true)
        assertEquals("just in time", AppMessage.ComputerLost, messages.seen)
        messages.inSight(false)
        pass(60_000)
        messages.inSight(true)
        assertNull(messages.seen)
    }

    @Test
    fun `that the place isn't saved is told however late`() {
        messages.inSight(false)
        messages.post(AppMessage.PlaceNotSaved(false))
        assertNull(messages.lookAgainInMs)
        pass(3_600_000)
        messages.inSight(true)
        assertSeenFor(4_000, AppMessage.PlaceNotSaved(false))
    }

    @Test
    fun `but it isn't told once places are saved again`() {
        messages.inSight(false)
        messages.post(AppMessage.PlaceNotSaved(false))
        messages.post(AppMessage.ComputerLost)
        messages.placeIsSaved()
        messages.inSight(true)
        assertSeenFor(4_000, AppMessage.ComputerLost)
        assertNull(messages.seen)
    }

    @Test
    fun `a newer plain one stands behind that the place isn't saved`() {
        messages.post(AppMessage.PlaceNotSaved(false))
        pass(1_000)
        messages.post(AppMessage.ComputerLost)
        assertSeenFor(3_000, AppMessage.PlaceNotSaved(false))
        assertSeenFor(4_000, AppMessage.ComputerLost)
        messages.post(AppMessage.PlaceNotSaved(false))
        messages.post(AppMessage.PlaceNotSaved(true))
        assertSeenFor(4_000, AppMessage.PlaceNotSaved(true))
        assertNull(messages.seen)
    }

    /** The app has changed a setting by itself. */
    @Test
    fun `that another voice model is used again is told however late, also when something else happened since`() {
        val notLoaded = AppMessage.ModelNotLoaded("Full quality", "Fast", lowMemory = true)
        messages.inSight(false)
        messages.post(notLoaded)
        assertNull(messages.lookAgainInMs)
        pass(3_600_000)
        messages.post(AppMessage.SentenceLeftOut)
        messages.post(AppMessage.PlaceNotSaved(false))
        messages.inSight(true)
        assertSeenFor(4_000, AppMessage.PlaceNotSaved(false))
        assertSeenFor(4_000, notLoaded)
        assertSeenFor(4_000, AppMessage.SentenceLeftOut)
        assertNull(messages.seen)
    }

    @Test
    fun `the way back ends after two minutes out of sight`() {
        messages.post(waits)
        pass(4_000)
        messages.inSight(false)
        assertEquals(120_000L, messages.lookAgainInMs)
        pass(119_999)
        assertEquals(waits, messages.waits)
        pass(1)
        assertNull(messages.waits)
    }

    @Test
    fun `after its button was pressed, or when its book no longer waits, the next one comes`() {
        messages.post(added)
        messages.post(waits)
        messages.pressed()
        assertEquals(null to added, messages.waits to messages.seen)
        messages.post(waits)
        messages.nobodyWaits()
        assertEquals(added, messages.seen)
        messages.pressed()
        assertNull(messages.seen)
    }

    /** The phone slept, or was busy: what stood on the screen all the time is over, and the next one has all its time. */
    @Test
    fun `a late look takes no time from the next one`() {
        messages.post(waits)
        messages.post(added)
        pass(50_000)
        assertSeenFor(8_000, added)
    }
}
