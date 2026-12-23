package app.lectrice.core.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ForeignCallsTest {
    private val never = CountDownLatch(1)

    @Test
    fun `an answer or an error comes back as it is`() {
        assertEquals(7, ForeignCalls.await(1_000) { 7 })
        assertEquals("gone", assertThrows(IOException::class.java) { ForeignCalls.await(1_000) { throw IOException("gone") } }.message)
    }

    @Test
    fun `no answer ends after the limit`() {
        assertThrows(NoAnswerException::class.java) { ForeignCalls.await(200) { never.await() } }
    }

    @Test
    fun `giving up doesn't wait for the limit`() {
        assertThrows(CancellationException::class.java) { ForeignCalls.await(60_000, stopped = { true }) { never.await() } }
    }

    @Test
    fun `an answer that comes too late is handed over to be closed`() {
        val closed = CountDownLatch(1)
        assertThrows(NoAnswerException::class.java) {
            ForeignCalls.await(150, whenLate = { closed.countDown() }) {
                // The interrupt of the given-up call doesn't end every call to another app.
                val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(600)
                while (System.nanoTime() < end) Thread.onSpinWait()
            }
        }
        assertTrue(closed.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun `a hundred apps that never answer leave the threads of the core's calls free`() = runBlocking {
        List(100) { launch(Dispatchers.IO) { runCatching { ForeignCalls.await(200) { never.await() } } } }.forEach { it.join() }
        assertEquals("answered", withTimeout(5_000) { async(Dispatchers.IO) { "answered" }.await() })
    }

    @Test
    fun `a cancelled coroutine doesn't wait for the other app`() = runBlocking {
        val asking = launch(Dispatchers.Default) { ForeignCalls.ask(60_000) { never.await() } }
        delay(100)
        withTimeout(5_000) { asking.cancelAndJoin() }
    }
}
