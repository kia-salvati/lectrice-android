package app.lectrice.feature.reader

import app.lectrice.core.model.JumpHistory
import kotlinx.coroutines.CoroutineScope

/**
 * How long the "Back to p. 37" button stays after a jump: 10 seconds in which somebody could see it. The way back itself
 * stays longer ([JumpHistory.backTo]). A jump from before the reader was opened ([known]) isn't offered again.
 */
internal class BackOffer(known: JumpHistory, scope: CoroutineScope, elapsedMs: () -> Long = ::elapsedNowMs, onChange: () -> Unit) {
    private var arrival = known.arrival
    private val countdown = Countdown(scope, elapsedMs, onChange)

    val isOpen: Boolean get() = countdown.isOpen

    fun onJumps(jumps: JumpHistory) {
        if (jumps.arrival == arrival) return
        arrival = jumps.arrival
        countdown.start(JumpHistory.OFFER_MS)
    }

    fun hold(isHeld: Boolean) = countdown.hold(isHeld)
}
