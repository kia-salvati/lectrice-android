package app.lectrice.core.model

/** The player as [NotePause] sees it. */
interface PausingPlayer {
    val isPlaying: Boolean

    /** A phone call, or a microphone that listens, has the sound for now. */
    val isSoundAway: Boolean

    fun pause()

    fun play()
}

/**
 * Reading waits while a note is written and goes on by itself, unless somebody decided otherwise meanwhile: [forget] is for every
 * play, pause and move that isn't its own, wherever it comes from. The page has the same rule (`shared-cases/note-resume.json`).
 * Not thread-safe: the player's thread only.
 */
class NotePause(private val player: PausingPlayer, private val elapsedMs: () -> Long) {
    private enum class Wait { None, Writing, SoundAway }

    private var wait = Wait.None

    /** When the app went out of sight, or a call ended since. Null while it is seen. */
    private var hiddenAtMs: Long? = null

    /** Reading is paused now and goes on by itself. */
    val isWaiting: Boolean get() = wait != Wait.None

    /** The cursor is in the field, also again. */
    fun onWriting() {
        if (!player.isPlaying && !isWaiting) return
        // Before the pause: who hears of that can ask why.
        wait = Wait.Writing
        if (player.isPlaying) player.pause()
    }

    fun onWritten() {
        if (wait != Wait.Writing) return
        // Started now, it would speak into the call.
        if (player.isSoundAway) wait = Wait.SoundAway else goOn()
    }

    /** A call begins. */
    fun onSoundAway() {
        if (isAwayTooLong()) forget()
    }

    /** The call is over. Its time is no time that somebody stayed away. */
    fun onSoundBack() {
        if (hiddenAtMs != null) hiddenAtMs = elapsedMs()
        if (wait == Wait.SoundAway) goOn()
    }

    fun onOutOfSight() {
        hiddenAtMs = elapsedMs()
    }

    /** Back from a short look elsewhere, reading still waits for the note. After a longer one nobody expects "Done" to start it. */
    fun onInSight() {
        if (!player.isSoundAway && isAwayTooLong()) forget()
        hiddenAtMs = null
    }

    private fun isAwayTooLong() = hiddenAtMs?.let { elapsedMs() - it > SHORT_LOOK_MS } == true

    fun forget() {
        wait = Wait.None
    }

    private fun goOn() {
        wait = Wait.None
        player.play()
    }

    companion object {
        /** Enough to look something up in another app, or to copy it. */
        const val SHORT_LOOK_MS = 2 * 60_000L
    }
}
