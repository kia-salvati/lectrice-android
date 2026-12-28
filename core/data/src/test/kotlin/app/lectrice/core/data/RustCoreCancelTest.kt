package app.lectrice.core.data

import android.content.ContextWrapper
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch

class RustCoreCancelTest {
    private val hasBegun = CompletableDeferred<Unit>()
    private val mayEnd = CountDownLatch(1)

    /** It fails before it looks for its library, and only when it may. */
    private val core = RustCore(
        object : ContextWrapper(null) {
            override fun getFilesDir(): File {
                hasBegun.complete(Unit)
                mayEnd.await()
                throw LectriceError(ErrorName.DocumentNotFound)
            }
        },
        debug = false,
    )

    private fun failureOfCall(isCancelled: Boolean): Throwable? = runBlocking {
        var failure: Throwable? = null
        val caller = launch(Dispatchers.Default) { failure = runCatching { core.call("get_document") { } }.exceptionOrNull() }
        hasBegun.await()
        if (isCancelled) caller.cancel()
        mayEnd.countDown()
        caller.join()
        failure
    }

    @Test
    fun `whoever waits hears of the error`() {
        assertEquals(ErrorName.DocumentNotFound, (failureOfCall(isCancelled = false) as? LectriceError)?.name)
    }

    @Test
    fun `whoever was cancelled hears of that, and not of an error that comes later`() {
        assertTrue(failureOfCall(isCancelled = true) is CancellationException)
    }
}
