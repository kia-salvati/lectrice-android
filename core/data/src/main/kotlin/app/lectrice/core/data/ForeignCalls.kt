package app.lectrice.core.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Another app didn't answer in time. The call may still reach it. */
class NoAnswerException : IOException("no answer from another app")

/** How long to wait for a file of another app: until it is open, and then for each piece. */
data class ForeignLimits(val openMs: Long, val pieceMs: Long) {
    companion object {
        private const val MINUTE_MS = 60_000L

        val SMALL_FILE = ForeignLimits(openMs = MINUTE_MS, pieceMs = MINUTE_MS)

        /** A cloud folder can fetch the whole file before it is open: 200 MB take 5 minutes at 5 Mbit/s. */
        val LARGE_FILE = ForeignLimits(openMs = 10 * MINUTE_MS, pieceMs = MINUTE_MS)
    }
}

/**
 * Calls into other apps (their file providers), which can take any time or never answer. They run on threads of their own, so
 * one that hangs holds none that the core's calls need, and nobody waits for it without an end.
 */
object ForeignCalls {
    /** For a name, a type or a size. */
    const val QUESTION_MS = 10_000L
    private const val POLL_MS = 100L

    private val threads = Executors.newCachedThreadPool { work -> Thread(work, "foreign-call").apply { isDaemon = true } }

    /**
     * What [call] returns or throws. Throws [NoAnswerException] after [limitMs], and [CancellationException] once [stopped] while
     * it waits; an answer that comes after that goes to [whenLate].
     */
    fun <T> await(limitMs: Long, stopped: () -> Boolean = { false }, whenLate: (T) -> Unit = {}, call: () -> T): T {
        val answer = CompletableFuture<T>()
        val worker = threads.submit {
            val value = try {
                call()
            } catch (error: Throwable) {
                answer.completeExceptionally(error)
                return@submit
            }
            if (!answer.complete(value)) whenLate(value)
        }
        val started = System.nanoTime()
        try {
            while (true) {
                try {
                    return answer.get(POLL_MS, TimeUnit.MILLISECONDS)
                } catch (_: TimeoutException) {
                    if (stopped()) throw CancellationException("given up")
                    if (TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) >= limitMs) throw NoAnswerException()
                }
            }
        } catch (failed: ExecutionException) {
            throw failed.cause ?: failed
        } finally {
            if (answer.cancel(false)) worker.cancel(true)
        }
    }

    /** [await] that ends when the coroutine is cancelled. */
    suspend fun <T> ask(limitMs: Long, whenLate: (T) -> Unit = {}, call: () -> T): T = withContext(Dispatchers.IO) {
        val job = currentCoroutineContext().job
        await(limitMs, { !job.isActive }, whenLate, call)
    }

    /** Nobody waits for it, and nobody needs to know how it ended. */
    fun later(call: () -> Unit) {
        threads.execute { runCatching(call) }
    }
}
