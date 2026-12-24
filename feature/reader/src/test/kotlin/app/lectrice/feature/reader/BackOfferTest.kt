package app.lectrice.feature.reader

import app.lectrice.core.model.JumpHistory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BackOfferTest {
    private var changes = 0

    private fun TestScope.offer(known: JumpHistory = JumpHistory()) = BackOffer(known, backgroundScope, elapsedMs = { testScheduler.currentTime }) { changes++ }

    private fun arrival(number: Int) = JumpHistory(backTo = 7, arrival = number)

    @Test
    fun `the button stays for ten seconds after each jump`() = runTest {
        val offer = offer()
        offer.onJumps(arrival(1))
        advanceTimeBy(9_000)
        offer.onJumps(arrival(1))
        assertTrue(offer.isOpen)
        offer.onJumps(arrival(2))
        advanceTimeBy(9_999)
        assertTrue(offer.isOpen)
        advanceTimeBy(2)
        assertFalse(offer.isOpen)
        assertEquals(1, changes)
    }

    @Test
    fun `its time stands still while it is covered or in focus`() = runTest {
        val offer = offer()
        offer.hold(true)
        offer.onJumps(arrival(1))
        advanceTimeBy(60_000)
        assertTrue("the jump was made in the sheet that covers it", offer.isOpen)
        offer.hold(false)
        advanceTimeBy(4_000)
        offer.hold(true)
        advanceTimeBy(60_000)
        offer.hold(false)
        advanceTimeBy(5_999)
        assertTrue(offer.isOpen)
        advanceTimeBy(2)
        assertFalse(offer.isOpen)
    }

    @Test
    fun `a jump from before the book was opened again isn't offered`() = runTest {
        val offer = offer(known = arrival(3))
        offer.onJumps(arrival(3))
        assertFalse(offer.isOpen)
    }
}
