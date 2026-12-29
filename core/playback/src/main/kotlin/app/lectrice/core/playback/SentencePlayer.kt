package app.lectrice.core.playback

import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

/**
 * The player as the session sees it (lock screen, notification, headsets, cars). Seeking inside one sentence means nothing,
 * so it is never offered; a play from there follows the same rules as the app's own button.
 */
@UnstableApi
internal class SentencePlayer(
    player: Player,
    private val prepareToPlay: () -> Boolean,
    private val onPause: () -> Unit,
    private val onPrevious: () -> Unit,
    private val onStop: () -> Unit,
) : ForwardingPlayer(player) {
    override fun play() {
        if (prepareToPlay()) super.play()
    }

    override fun pause() {
        onPause()
        super.pause()
    }

    /** The card was swiped away, or a stop key was pressed. The player's own way leaves the wish to play: silent, it would count as reading for ever. */
    override fun stop() = onStop()

    override fun setPlayWhenReady(playWhenReady: Boolean) = if (playWhenReady) play() else pause()

    /**
     * The player's own way starts the sentence again once some of it was heard, and knows only the part of the book it holds. The first
     * sentence of the book starts again.
     */
    override fun seekToPrevious() = onPrevious()

    override fun seekToPreviousMediaItem() = onPrevious()

    override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon().remove(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM).build()

    override fun isCommandAvailable(command: Int): Boolean = command != Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM && super.isCommandAvailable(command)
}
