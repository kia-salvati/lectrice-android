package app.lectrice.feature.reader

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How long something stays on the screen that offers a way back: only the time counts in which somebody could see it. */
internal class Countdown(private val scope: CoroutineScope, private val elapsedMs: () -> Long, private val onOver: () -> Unit) {
    private var leftMs = 0L
    private var isHeld = false
    private var running: Job? = null
    private var countingSince = 0L

    val isOpen: Boolean get() = leftMs > 0

    fun start(durationMs: Long) {
        stop()
        leftMs = durationMs
        count()
    }

    /** Without [onOver]. */
    fun stop() {
        rest()
        leftMs = 0
    }

    /** Covered, or in the focus of a keyboard: the time stands still meanwhile. */
    fun hold(isHeld: Boolean) {
        if (this.isHeld == isHeld) return
        this.isHeld = isHeld
        if (isHeld) rest() else count()
    }

    private fun count() {
        if (isHeld || !isOpen) return
        countingSince = elapsedMs()
        running = scope.launch {
            delay(leftMs)
            running = null
            leftMs = 0
            onOver()
        }
    }

    private fun rest() {
        val job = running ?: return
        job.cancel()
        running = null
        leftMs = (leftMs - (elapsedMs() - countingSince)).coerceAtLeast(1)
    }
}

/** A clock that nobody sets. */
internal fun elapsedNowMs(): Long = System.nanoTime() / NANOS_PER_MS

private const val NANOS_PER_MS = 1_000_000
