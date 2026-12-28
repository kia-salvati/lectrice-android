package app.lectrice.core.playback

import app.lectrice.core.data.EngineHost
import app.lectrice.core.data.Log
import app.lectrice.core.data.RustCore
import app.lectrice.core.data.toRecord
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.PauseStyle
import app.lectrice.core.model.VoiceSamplePlayer
import app.lectrice.core.model.VoiceSampleState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** A sample ([VoiceSamplePlayer.play]) as a clip. */
fun interface SampleClips {
    /** Null when it can't be made. Whoever is cancelled ends the making, too. */
    suspend fun clip(voiceId: String, pauses: PauseStyle?): ByteArray?
}

/** Made on demand and kept on disk by the core. */
class CoreSampleClips(private val core: RustCore, private val engine: EngineHost) : SampleClips {
    override suspend fun clip(voiceId: String, pauses: PauseStyle?): ByteArray? = try {
        core.cancellableCall("speak_voice_sample") { core, cancel -> engine.speak { core.speakVoiceSample(voiceId, pauses?.toRecord(), cancel) } }?.wav
    } catch (error: LectriceError) {
        Log.w(SCOPE, "sample failed", error)
        null
    }

    private companion object {
        const val SCOPE = "VoiceSample"
    }
}

/** Makes a sound of the clip. Main thread. */
interface SampleSound {
    /** [onEnd] is called once, when the clip is over or can't be played; never after [stop]. */
    fun play(wav: ByteArray, onEnd: () -> Unit)

    fun stop()
}

/** The book that is read, as a sample sees it. */
interface WaitingBook {
    /** Pauses it if it plays. */
    fun waitForSample()

    /** It plays again, unless it was paused before the sample, or somebody pressed play or pause or moved in it meanwhile. */
    fun goOnAfterSample()

    /** Returns when somebody starts it. */
    suspend fun awaitPlay()
}

/**
 * "Hear a sample" (file 16): one voice at a time, so the book waits while a sample plays. It gets its turn back however the sample ends:
 * played, failed, left ([stop]) or replaced by one that fails. Main thread.
 */
class VoiceSamples(
    private val clips: SampleClips,
    private val sound: SampleSound,
    private val book: WaitingBook,
    private val scope: CoroutineScope,
    private val main: CoroutineDispatcher = Dispatchers.Main,
) : VoiceSamplePlayer {
    private var job: Job? = null
    private val sampleState = MutableStateFlow(VoiceSampleState())
    override val state: StateFlow<VoiceSampleState> = sampleState.asStateFlow()

    override fun play(voiceId: String, pauses: PauseStyle?) {
        job?.cancel()
        sound.stop()
        sampleState.value = VoiceSampleState(voiceId, VoiceSampleState.Phase.Loading, pauses)
        job = scope.launch(main) {
            val wav = clips.clip(voiceId, pauses)
            // It can have been made just when another sample was asked for, or none any more.
            ensureActive()
            if (wav == null) return@launch end()
            book.waitForSample()
            sampleState.value = VoiceSampleState(voiceId, VoiceSampleState.Phase.Playing, pauses)
            sound.play(wav, ::stop)
            // The lock screen's play button, for instance.
            book.awaitPlay()
            sound.stop()
            end()
        }
    }

    override fun stop() {
        job?.cancel()
        sound.stop()
        end()
    }

    private fun end() {
        sampleState.value = VoiceSampleState()
        book.goOnAfterSample()
    }
}
