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
class NotePause(private val player: PausingPlayer) {
    private enum class Wait { None, Writing, SoundAway }

    private var wait = Wait.None

    /** The cursor is in the field, also again. */
    fun onWriting() {
        if (player.isPlaying) player.pause() else if (wait == Wait.None) return
        wait = Wait.Writing
    }

    fun onWritten() {
        if (wait != Wait.Writing) return
        // Started now, it would speak into the call.
        if (player.isSoundAway) wait = Wait.SoundAway else goOn()
    }

    /** The call is over. */
    fun onSoundBack() {
        if (wait == Wait.SoundAway) goOn()
    }

    /** The app is out of sight, and nobody expects it to speak when the note is closed later. A call that hid it is no such decision. */
    fun onOutOfSight() {
        if (!player.isSoundAway) forget()
    }

    fun forget() {
        wait = Wait.None
    }

    private fun goOn() {
        wait = Wait.None
        player.play()
    }
}
