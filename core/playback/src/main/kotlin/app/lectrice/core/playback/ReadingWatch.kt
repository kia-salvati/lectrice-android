package app.lectrice.core.playback

import androidx.media3.common.Player

/** [UnderWay]: it plays, or will as soon as the speech is there. [Interrupted]: a call has the sound, and it goes on by itself after that. */
enum class Reading { UnderWay, Interrupted, Stopped }

/**
 * Tells each change of [Reading]: the read-ahead, the voice and the screens go by it. `isPlaying` alone doesn't: a pause while the player waits for
 * speech, and one during a call, leave it as it was. It looks at the wish to play alone, so whoever makes the player silent for good takes that back.
 * Main thread, like the player's listeners.
 */
internal class ReadingWatch(private val player: Player, private val onChange: (Reading) -> Unit) : Player.Listener {
    private var last = Reading.Stopped

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = look()

    override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) = look()

    private fun look() {
        val now = when {
            !player.playWhenReady -> Reading.Stopped
            player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE -> Reading.Interrupted
            else -> Reading.UnderWay
        }
        if (now == last) return
        last = now
        onChange(now)
    }
}
