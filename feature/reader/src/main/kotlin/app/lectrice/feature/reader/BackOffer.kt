package app.lectrice.feature.reader

import app.lectrice.core.model.JumpHistory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * How long the "Back to p. 37" button stays after a jump: 10 seconds in which somebody could see it. The way back itself
 * stays longer ([JumpHistory.backTo]). A jump from before the reader was opened ([known]) isn't offered again.
 */
internal class BackOffer(
    known: JumpHistory,
    private val scope: CoroutineScope,
    private val elapsedMs: () -> Long = { System.nanoTime() / NANOS_PER_MS },
    private val onChange: () -> Unit,
) {
    private var arrival = known.arrival
    private var leftMs = 0L
    private var isHeld = false
    private var countdown: Job? = null
    private var countingSince = 0L

    val isOpen: Boolean get() = leftMs > 0

    fun onJumps(jumps: JumpHistory) {
        if (jumps.arrival == arrival) return
        arrival = jumps.arrival
        stopCounting()
        leftMs = JumpHistory.OFFER_MS
        count()
    }

    /** Covered, or in the focus of a keyboard: its time stands still meanwhile. */
    fun hold(isHeld: Boolean) {
        if (this.isHeld == isHeld) return
        this.isHeld = isHeld
        if (isHeld) stopCounting() else count()
    }

    private fun count() {
        if (isHeld || !isOpen) return
        countingSince = elapsedMs()
        countdown = scope.launch {
            delay(leftMs)
            countdown = null
            leftMs = 0
            onChange()
        }
    }

    private fun stopCounting() {
        val running = countdown ?: return
        running.cancel()
        countdown = null
        leftMs = (leftMs - (elapsedMs() - countingSince)).coerceAtLeast(1)
    }

    private companion object {
        const val NANOS_PER_MS = 1_000_000
    }
}
