package app.lectrice.core.playback

import android.app.Application
import android.content.ComponentName
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import app.lectrice.core.data.ModelSpec
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.BookPlace
import app.lectrice.core.model.Document
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The controller with Android's own player, and the app open. The books "a", "b" and "c" play from their audiobooks, which needs no voice, until a
 * test chooses otherwise. [hasService]: the test has the session's service itself.
 */
@RunWith(RobolectricTestRunner::class)
internal abstract class PlayerTest(hasService: Boolean = false) {
    protected val context: Application = RuntimeEnvironment.getApplication().also {
        // The session's service isn't there; Robolectric would answer for it with nothing.
        if (!hasService) shadowOf(it).declareComponentUnbindable(ComponentName(it, PlaybackService::class.java))
    }
    protected val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    protected val settings = FakeSettings().apply { sources += listOf("a", "b", "c").associateWith { AudioSource.Audiobook } }
    protected val library = FakeLibrary()
    protected val audiobooks = FakeAudiobooks("a", "b", "c")
    protected val voices = FakeVoices()
    protected val speech = FakeSpeech(context)

    /** One for each audiobook that was loaded, in that order. */
    protected val slicers = CopyOnWriteArrayList<FakeSlicer>()

    /** Somebody switches how words are read: another number. */
    protected val wordChanges = MutableStateFlow(0L)
    /** How long it keeps an unused voice goes by the phone's clock. */
    protected val engine = testEngine(scope + Dispatchers.Main, settings, speech)
    protected val controller = testController(context, scope, settings, library, audiobooks, voices, speech, engine, wordChanges) { FakeSlicer().also(slicers::add) }.also { it.onAppInFront(true) }

    /** What the lock screen, a headset and a car talk to. */
    protected val session by lazy { SentencePlayer(controller.player, controller::prepareToPlay, controller::onPausePressed, controller::previous, controller::endSession) }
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

    /** Whatever was asked for has had its time. Each turn waits for those who work elsewhere, so it takes longer on a busy computer. */
    protected fun settle() = repeat(SETTLE_TURNS) {
        shadowOf(controller.player.playbackLooper).idle()
        runBlocking { for (elsewhere in listOf(Dispatchers.Default, Dispatchers.IO)) withContext(elsewhere) {} }
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(5)
    }

    /** For what takes time: it goes on when this is completed. */
    protected fun gate() = CompletableDeferred<Unit>()

    /** The book isn't loaded before the gate opens. */
    protected fun slow(id: String) = gate().also {
        library.slow[id] = it
        audiobooks.slow[id] = it
    }

    protected fun failToLoad(id: String) = slow(id).completeExceptionally(LectriceError(ErrorName.StorageFailed))

    /** The speech of these books is made, by a voice that is installed. */
    protected fun useVoice(vararg ids: String) {
        speech.install()
        speech.speaks = true
        ids.forEach { settings.sources[it] = AudioSource.Generated }
    }

    /** "Use this" at a voice model. */
    protected fun useModel(model: ModelSpec) {
        settings.update { it.copy(activeModelId = model.info.id) }
        controller.modelChanged()
    }

    /** Somebody opens the book that was left there. It is the heard one then, as nobody listens to another. */
    protected fun open(id: String, sentenceId: Int) {
        library.places[id] = BookPlace(sentenceId, null)
        look(id)
        until("book $id") { state.documentId == id }
    }

    /** The heard book goes, as when it is removed. */
    protected fun stop() {
        state.documentId?.let { id -> scope.launch(Dispatchers.Main) { controller.stopFor(id) } }
        until("no book") { state.documentId == null }
    }

    /** The state, the player and the session's titles say the same. */
    protected fun assertHeard(id: String, sentenceId: Int) {
        assertEquals(id to sentenceId, state.documentId to sentence)
        assertEquals("$id:$sentenceId", player.currentMediaItem?.mediaId)
        assertEquals(setOf<CharSequence?>("Invented $id"), itemsInPlayer.map { it.mediaMetadata.albumTitle }.toSet())
    }

    /** Every change of the player's wish to play from now on, as Android's player tells it. Another reason for the same wish is no change. */
    protected fun recordPlays() = mutableListOf<Boolean>().also { plays ->
        var last = player.playWhenReady
        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (playWhenReady != last) plays += playWhenReady
                last = playWhenReady
            }
        })
    }

    private val sound = PhoneSound(context)

    private fun <T> withSound(change: () -> T): T {
        until("sound") { sound.isWanted }
        return change().also { settle() }
    }

    /** A call begins while a book plays; what is given back ends it. */
    protected fun beginCall(): () -> Unit {
        val end = withSound(sound::beginCall)
        return { withSound(end) }
    }

    protected fun loseSound() = withSound(sound::lose)

    protected fun pullOutHeadset() {
        sound.pullOutHeadset()
        settle()
    }

    /** The clock goes on for everybody, so that the player really reads. */
    protected fun passTime(ms: Long) = repeat((ms / TICK_MS).toInt()) {
        letPlayerReadOn()
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** The player reads on its own thread. What it tells waits until the main thread has time for it. */
    protected fun letPlayerReadOn() {
        ShadowSystemClock.advanceBy(Duration.ofMillis(TICK_MS))
        Thread.sleep(1)
    }

    /** The clock goes on until then. How long that is differs with how busy the computer is. */
    protected fun passTimeUntil(status: PlaybackStatus) = until("$status") {
        passTime(TICK_MS)
        state.status == status
    }

    /** The same with hardly any time, so that the player is still where it was. */
    protected fun creepUntil(status: PlaybackStatus) = until("$status") {
        ShadowSystemClock.advanceBy(Duration.ofMillis(1))
        state.status == status
    }

    /** As a reader does it, who has a scope of its own. */
    protected fun look(id: String, document: suspend () -> Document = { book(id) }): Deferred<Boolean> = scope.async(Dispatchers.Main) { controller.look(id, document) }

    protected fun listenTo(id: String, sentenceId: Int? = null, document: suspend () -> Document = { book(id) }) = controller.listenTo(id, sentenceId, document)

    /** Nothing is on its way any more. */
    protected fun arrive() = until("arrival") { state.onItsWay == null }

    /** [id] is heard and plays, from [sentenceId] on. */
    protected fun play(id: String, sentenceId: Int) {
        listenTo(id, sentenceId)
        playsAt(id, sentenceId)
    }

    protected fun playsAt(id: String, sentenceId: Int) {
        arrive()
        settle()
        assertHeard(id, sentenceId)
        assertTrue(player.playWhenReady)
    }

    private companion object {
        const val WAIT_NS = 15_000_000_000L
        const val SETTLE_TURNS = 60
        const val TICK_MS = 20L
    }
}
