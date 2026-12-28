package app.lectrice.core.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch

class ResultsTest {
    @Test
    fun `failures become results and cancellation is rethrown`() = runBlocking {
        assertEquals(2, suspendRunCatching { 1 + 1 }.getOrNull())
        assertTrue(suspendRunCatching { throw LectriceError(ErrorName.Internal) }.isFailure)
        val rethrown = runCatching { suspendRunCatching { throw CancellationException("stop") } }.exceptionOrNull()
        assertTrue(rethrown is CancellationException)
    }

    /** Whether [caller] goes on after a call that nobody can stop, and that fails after its coroutine was cancelled. */
    private fun goesOn(caller: suspend (call: suspend () -> Unit, goOn: () -> Unit) -> Unit): Boolean = runBlocking {
        val hasBegun = CompletableDeferred<Unit>()
        val mayEnd = CountDownLatch(1)
        var hasGoneOn = false
        val call = suspend {
            withContext(Dispatchers.IO) {
                hasBegun.complete(Unit)
                mayEnd.await()
                throw LectriceError(ErrorName.Internal)
            }
        }
        val job = launch(Dispatchers.Default) { caller(call) { hasGoneOn = true } }
        hasBegun.await()
        job.cancel()
        mayEnd.countDown()
        job.join()
        hasGoneOn
    }

    @Test
    fun `whoever was cancelled doesn't go on after a call that fails`() {
        assertEquals(false, goesOn { call, goOn -> suspendRunCatching { call() }.onFailure { goOn() } })
    }

    @Test
    fun `what has to be finished goes on also then`() {
        assertEquals(true, goesOn { call, goOn -> withContext(NonCancellable) { suspendRunCatching { call() }.onFailure { goOn() } } })
    }
}
