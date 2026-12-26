package app.lectrice.core.playback

import android.app.Application
import android.content.ComponentName
import android.media.AudioManager
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.PlaybackState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.CopyOnWriteArrayList

/** The controller with Android's own player. The books "a" and "b" play from their audiobooks, which needs no voice, until a test chooses otherwise. */
@RunWith(RobolectricTestRunner::class)
internal abstract class PlayerTest {
    private val context: Application = RuntimeEnvironment.getApplication().also {
        // The session's service isn't there; Robolectric would answer for it with nothing.
        shadowOf(it).declareComponentUnbindable(ComponentName(it, PlaybackService::class.java))
    }
    protected val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    protected val settings = FakeSettings().apply { sources += mapOf("a" to AudioSource.Audiobook, "b" to AudioSource.Audiobook) }
    protected val library = FakeLibrary()
    protected val audiobooks = FakeAudiobooks("a", "b")
    protected val voices = FakeVoices()
    protected val speech = FakeSpeech(context)

    /** One for each audiobook that was loaded, in that order. */
    protected val slicers = CopyOnWriteArrayList<FakeSlicer>()
    protected val engine = testEngine(scope, settings, speech)
    protected val controller = testController(context, scope, settings, library, audiobooks, voices, speech, engine) { FakeSlicer().also(slicers::add) }

    /** What the lock screen, a headset and a car talk to. */
    protected val session by lazy { SentencePlayer(controller.player, controller::prepareToPlay, controller::onPausePressed, controller::previous) }
    protected val player: Player get() = controller.player
    protected val state: PlaybackState get() = controller.state.value
    protected val sentence get() = state.currentSentenceId
    protected val itemsInPlayer: List<MediaItem> get() = (0 until player.mediaItemCount).map(player::getMediaItemAt)

    @After
    fun end() {
        controller.player.release()
        scope.cancel()
    }

    protected fun until(what: String, isDone: () -> Boolean) {
        val deadline = System.nanoTime() + WAIT_NS
        while (!isDone()) {
            check(System.nanoTime() < deadline) { "no $what" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    protected fun settle() = repeat(SETTLE_TURNS) {
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(5)
    }

    /** For what takes time: it goes on when this is completed. */
    protected fun gate() = CompletableDeferred<Unit>()

    /** The speech of these books is made, by a voice that is installed. */
    protected fun useVoice(vararg ids: String) {
        speech.install()
        ids.forEach { settings.sources[it] = AudioSource.Generated }
    }

    protected fun open(id: String, sentenceId: Int) {
        controller.open(book(id), sentenceId, play = false)
        until("book $id") { state.documentId == id }
    }

    /** The state, the player and the session's titles say the same. */
    protected fun assertHeard(id: String, sentenceId: Int) {
        assertEquals(id to sentenceId, state.documentId to sentence)
        assertEquals("$id:$sentenceId", player.currentMediaItem?.mediaId)
        assertEquals(setOf<CharSequence?>("Invented $id"), itemsInPlayer.map { it.mediaMetadata.albumTitle }.toSet())
    }

    /** Every change of the player's wish to play from now on, as Android's player tells it. */
    protected fun recordPlays() = mutableListOf<Boolean>().also { plays ->
        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                plays += playWhenReady
            }
        })
    }

    /** A call begins while a book plays; what is given back ends it. Asked for the sound meanwhile, Android answers "later", which the player takes for a yes. */
    protected fun beginCall(): () -> Unit {
        val sound = shadowOf(context.getSystemService(AudioManager::class.java))
        until("sound") { sound.lastAudioFocusRequest != null }
        val request = sound.lastAudioFocusRequest
        fun tell(change: Int) {
            request.listener.onAudioFocusChange(change)
            settle()
        }
        tell(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        sound.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_DELAYED)
        return { tell(AudioManager.AUDIOFOCUS_GAIN) }
    }

    private companion object {
        const val WAIT_NS = 5_000_000_000L
        const val SETTLE_TURNS = 60
    }
}
