package app.lectrice.core.playback

import app.lectrice.core.model.NotePause
import app.lectrice.core.model.PausingPlayer

/**
 * What the reading waits for: a note that is written, and a voice sample. Each follows the rule of [NotePause], and the reading goes on by itself
 * after the last of them. Main thread.
 */
internal class Waits(private val player: PausingPlayer, elapsedMs: () -> Long) {
    private val note = NotePause(ReadingPlayer(), elapsedMs)
    private val sample = NotePause(ReadingPlayer(), elapsedMs)
    private val all = listOf(note, sample)

    val isAny: Boolean get() = all.any(NotePause::isWaiting)

    /** For each of them the reading goes on while it waits only for another one. */
    private inner class ReadingPlayer : PausingPlayer {
        override val isPlaying: Boolean get() = player.isPlaying || isAny
        override val isSoundAway: Boolean get() = player.isSoundAway

        override fun pause() {
            if (player.isPlaying) player.pause()
        }

        override fun play() {
            if (!isAny) player.play()
        }
    }

    fun forNote() = note.onWriting()

    fun noteWritten() = note.onWritten()

    fun noteOutOfSight() = note.onOutOfSight()

    fun noteInSight() = orForgetAll(note::onInSight)

    fun forgetNote() = orForgetAll(note::forget)

    fun forSample() = sample.onWriting()

    fun sampleEnded() = sample.onWritten()

    fun onSoundAway() = orForgetAll(note::onSoundAway)

    fun onSoundBack() = all.forEach(NotePause::onSoundBack)

    /** Somebody decided about play and pause, or moved in the book: nothing that made it wait starts it again. */
    fun forget() = all.forEach(NotePause::forget)

    /** When nobody expects any more that the end of the note starts the reading, the end of something else doesn't start it either. */
    private fun orForgetAll(happens: () -> Unit) {
        val waited = note.isWaiting
        happens()
        if (waited && !note.isWaiting) forget()
    }
}
