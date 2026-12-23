package app.lectrice.core.model

/**
 * What the player remembers about the reader's place in the open book besides the place itself: when it was last heard,
 * and the way back after a jump. Every play button, also those on the lock screen and a headset, asks the same one.
 * Not thread-safe: the player's thread only.
 */
class PlaceMemory(
    /** The calendar's clock: a pause can go over a restart. */
    private val wallMs: () -> Long,
    /** A clock that nobody sets, for how long sound was heard. */
    private val elapsedMs: () -> Long,
) {
    var jumps = JumpHistory()
        private set

    /** Null: the reader moved here in silence. While sound plays, this moment ([heardAtMs]). */
    private var heardAt: Long? = null
    /** On [elapsedMs]; null while nothing sounds. */
    private var soundingSince: Long? = null
    /** Sound heard since the last far jump, without what plays now. */
    private var heardSinceArrivalMs = 0L
    /** The voice, speed or what is read was changed, or a voice sample was played: the next Play tries it out. */
    private var isTrial = false

    /** When the current place was last heard; null when the reader only moved there. */
    val heardAtMs: Long? get() = if (soundingSince != null) wallMs() else heardAt

    /** Another book is open. Its way back starts empty, but arrivals go on counting. */
    fun openBook(heardAtMs: Long?) {
        jumps = jumps.settled()
        heardAt = heardAtMs
        soundingSince = null
        heardSinceArrivalMs = 0
        isTrial = false
    }

    fun onSound(isSounding: Boolean) {
        val since = soundingSince
        if (isSounding == (since != null)) return
        heardAt = wallMs()
        if (since == null) {
            soundingSince = elapsedMs()
            isTrial = false
        } else {
            heardSinceArrivalMs += elapsedMs() - since
            soundingSince = null
        }
    }

    /** [keepsPlaying] false: a move in silence, so the new place isn't one that was heard. */
    fun onMove(change: PlaceChange, from: Int, to: Int, order: PlaybackOrder, keepsPlaying: Boolean) {
        val arrival = jumps.arrival
        jumps = jumps.after(change, from, to, order::positionNear)
        if (jumps.arrival != arrival) {
            heardSinceArrivalMs = 0
            if (soundingSince != null) soundingSince = elapsedMs()
        }
        if (!keepsPlaying && change != PlaceChange.Heard) heardAt = null
    }

    /** Play after a change of the sound is a trial of it, not a return to the book. */
    fun onSoundChanged() {
        if (soundingSince == null) isTrial = true
    }

    /** How long sound must still be heard until the reader has settled here; null when nothing waits for it. */
    fun settlesInMs(): Long? {
        val since = soundingSince ?: return null
        if (jumps.backTo == null) return null
        return (JumpHistory.SETTLE_MS - heardSinceArrivalMs - (elapsedMs() - since)).coerceAtLeast(0)
    }

    fun settle() {
        jumps = jumps.settled()
    }

    /**
     * Playing starts now: how many sentences before [sentenceId] it starts. Asked once for each start, since the pause is
     * over then, also when the sound takes its time.
     */
    fun stepsBackAt(sentenceId: Int, order: PlaybackOrder, toc: List<TocEntry>): Int {
        val heard = heardAtMs
        if (isTrial || heard == null) return 0
        val steps = StepBack.steps(
            pausedMs = wallMs() - heard,
            charsBefore = { order.stepFrom(sentenceId, -it)?.let(order::sentence)?.text?.length },
            isPartStart = { isPartStart(sentenceId, it, order, toc) },
        )
        if (steps > 0) heardAt = wallMs()
        return steps
    }

    /** A part's title may not be read aloud itself, so it counts for the first sentence after it that is. */
    private fun isPartStart(sentenceId: Int, stepsBack: Int, order: PlaybackOrder, toc: List<TocEntry>): Boolean {
        val at = order.stepFrom(sentenceId, -stepsBack) ?: return false
        val before = order.stepFrom(at, -1) ?: -1
        return toc.any { it.sentenceId in before + 1..at }
    }
}
