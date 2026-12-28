package app.lectrice.core.playback

import android.app.Application
import android.content.Intent
import android.media.AudioManager
import org.robolectric.Shadows.shadowOf

/** What else happens to the sound of a phone. The player hears of it when the main thread has time. */
internal class PhoneSound(private val context: Application) {
    private val sound = shadowOf(context.getSystemService(AudioManager::class.java))

    /** The player has asked for the sound. */
    val isWanted: Boolean get() = sound.lastAudioFocusRequest != null

    /** What is given back ends the call. Asked for the sound meanwhile, Android answers "later", which the player takes for a yes. */
    fun beginCall(): () -> Unit {
        sound.lastAudioFocusRequest.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        sound.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_DELAYED)
        return {
            sound.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
            sound.lastAudioFocusRequest.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        }
    }

    /** Another app has it for good. */
    fun lose() = sound.lastAudioFocusRequest.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)

    fun pullOutHeadset() = context.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
}
