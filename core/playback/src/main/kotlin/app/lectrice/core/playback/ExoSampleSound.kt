package app.lectrice.core.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import app.lectrice.core.data.Log

/** A player of its own beside the book's: the book keeps its place and its list. */
@UnstableApi
class ExoSampleSound(private val context: Context) : SampleSound {
    private var player: ExoPlayer? = null
    private var onEnd: () -> Unit = {}

    override fun play(wav: ByteArray, onEnd: () -> Unit) {
        this.onEnd = onEnd
        val sample = player ?: build().also { player = it }
        val factory = DataSource.Factory { ByteArrayDataSource(wav) }
        sample.setMediaSource(ProgressiveMediaSource.Factory(factory).createMediaSource(MediaItem.fromUri(Uri.EMPTY)))
        sample.prepare()
        sample.play()
    }

    override fun stop() {
        onEnd = {}
        player?.stop()
    }

    private fun build(): ExoPlayer {
        val attributes = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build()
        return ExoPlayer.Builder(context).setAudioAttributes(attributes, false).build().also {
            it.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) onEnd()
                }

                override fun onPlayerError(error: PlaybackException) {
                    Log.w(SCOPE, "sample couldn't be played ${error.errorCodeName}")
                    onEnd()
                }
            })
        }
    }

    private companion object {
        const val SCOPE = "VoiceSample"
    }
}
