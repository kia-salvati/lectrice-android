package app.lectrice.core.model

import kotlin.math.abs

/** What moved the reader. Only a [Jump] can offer the way back; [Heard]: playback went on by itself. */
enum class PlaceChange { Step, Jump, Back, Heard }

/**
 * The way back after a jump. The web page has the same rules; the core's `shared-cases/jump-history.json` holds both to
 * them.
 */
data class JumpHistory(
    /** The last place of real listening or reading, as a sentence id; null when there is nothing to go back to. */
    val backTo: Int? = null,
    /** Sentences heard to their end since the last far jump. */
    val finished: Int = 0,
    /** Another number for every far jump: the Back button is offered anew. */
    val arrival: Int = 0,
) {
    /** [positionOf] places any sentence id in the playing order. */
    fun after(change: PlaceChange, from: Int, to: Int, positionOf: (Int) -> Int): JumpHistory {
        fun isFar(a: Int, b: Int) = abs(positionOf(a) - positionOf(b)) > FAR_JUMP_SENTENCES
        // Back at the last place that was heard: the one just left was only looked at, so there is no way back to it.
        if (change == PlaceChange.Back) return settled()
        val isFarJump = change == PlaceChange.Jump && isFar(from, to)
        val target = (if (isFarJump) backTo ?: from else backTo) ?: return this
        return when {
            !isFar(target, to) -> settled()
            isFarJump -> JumpHistory(target, arrival = arrival + 1)
            change != PlaceChange.Heard -> this
            finished + 1 >= SETTLE_SENTENCES -> settled()
            else -> copy(finished = finished + 1)
        }
    }

    /** Listening goes on here, so this is the place a next jump leads back to. */
    fun settled(): JumpHistory = JumpHistory(arrival = arrival)

    companion object {
        const val FAR_JUMP_SENTENCES = 5
        const val SETTLE_SENTENCES = 3
        const val SETTLE_MS = 30_000L
        /** How long the Back button stays. */
        const val OFFER_MS = 10_000L
    }
}
