package app.lectrice.core.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import app.lectrice.core.data.EngineHost
import app.lectrice.core.data.RustCore
import app.lectrice.core.data.toRecord
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.PauseStyle
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.TimedSentence
import app.lectrice.core.model.suspendRunCatching
import uniffi.lectrice_ffi.SpeakArgs
import uniffi.lectrice_ffi.SpokenAudio
import java.io.IOException
import java.io.InterruptedIOException

/** What the next `speak_sentence` calls use; written by the controller (main thread), read on ExoPlayer's loader thread. */
class SpeechParams {
    @Volatile var voiceId: String = ""
    @Volatile var rate: Float = 1f
    @Volatile var readAloud: ReadAloud = ReadAloud()
    @Volatile var pauses: PauseStyle = PauseStyle.DEFAULT

    /** Of the clip that came last, which can still be one of the book before. */
    @Volatile private var ready: ReadyAhead? = null

    private class ReadyAhead(val documentId: String, val ms: Long)

    fun onClip(documentId: String, readyAheadMs: Long) {
        ready = ReadyAhead(documentId, readyAheadMs)
    }

    /** Estimated 1× audio already made after the newest clip (core C25). */
    fun readyAheadMs(documentId: String): Long = ready?.takeIf { it.documentId == documentId }?.ms ?: 0
}

/** The silence at the end of the clips that the player has, as they came: what is chosen can be something else by now. Any thread. */
class ClipPauses {
    private val newest = object : LinkedHashMap<Pair<String, Int>, Long>() {
        override fun removeEldestEntry(eldest: Map.Entry<Pair<String, Int>, Long>) = size > MOST
    }

    @Synchronized
    fun onClip(documentId: String, sentenceId: Int, pauseMs: Long) {
        newest.remove(documentId to sentenceId)
        newest[documentId to sentenceId] = pauseMs
    }

    @Synchronized
    fun msAfter(documentId: String, sentenceId: Int): Long = newest[documentId to sentenceId] ?: 0

    private companion object {
        /** More than the player ever holds. */
        const val MOST = 500
    }
}

/** The current book's audiobook file and where each sentence is in it. */
class AudiobookPlayback(val documentId: String, val uri: String, val slices: Map<Int, TimedSentence>)

/** `lectrice://sentence/<docId>/<sentenceId>` */
object SentenceUri {
    private const val SCHEME = "lectrice"
    private const val HOST = "sentence"

    fun of(documentId: String, sentenceId: Int): Uri = Uri.Builder().scheme(SCHEME).authority(HOST).appendPath(documentId).appendPath(sentenceId.toString()).build()

    fun parse(uri: Uri): Pair<String, Int>? {
        if (uri.scheme != SCHEME || uri.authority != HOST) return null
        val segments = uri.pathSegments
        if (segments.size != 2) return null
        return segments[0] to (segments[1].toIntOrNull() ?: return null)
    }
}

/** The core's error about a sentence of this book, carried through ExoPlayer's `IOException` path to the controller's `onPlayerError`. */
class SpeechIOException(val documentId: String, val error: LectriceError) : IOException(error.name.name)

/** Where a sentence's audio comes from, chosen when a book loads. [audio] blocks on ExoPlayer's loader thread. */
sealed interface SentenceAudioSource {
    /** The sentence's WAV; throws [SpeechIOException]. */
    fun audio(documentId: String, sentenceId: Int): ByteArray

    /** How much of the end of that audio is silence before the next sentence, at 1×. */
    fun pauseMsAfter(documentId: String, sentenceId: Int): Long = 0

    /** Lets go of what is open until the next [audio]. */
    fun rest() = Unit

    /** Another source has taken over: lets go of what is open for good, also when a sentence is still asked for. */
    fun end() = Unit
}

interface SentenceSpeech {
    /** One sentence as speech: made on the phone or by the computer helper, now or before. Blocks; throws [LectriceError]. */
    fun speak(args: SpeakArgs): SpokenAudio

    /** Seconds of work for a second of speech, with the engine that is loaded; null until enough of it was made. */
    suspend fun pace(): Float?
}

class CoreSentenceSpeech(private val core: RustCore) : SentenceSpeech {
    override fun speak(args: SpeakArgs): SpokenAudio = core.blocking("speak_sentence") { it.speakSentence(args) }

    override suspend fun pace(): Float? = suspendRunCatching { core.call("speech_stats") { it.speechStats() } }.getOrNull()?.rtfMedian
}

/** The speech of the voice that is chosen now. */
class GeneratedSpeech(private val speech: SentenceSpeech, private val engine: EngineHost, private val params: SpeechParams, private val readAhead: ReadAheadController) : SentenceAudioSource {
    private val pauses = ClipPauses()

    /** The player asks for the next sentence as soon as it has one, also in a pause, until it holds some seconds. */
    override fun audio(documentId: String, sentenceId: Int): ByteArray {
        awaitSomebody()
        val spoken = speak(documentId, sentenceId)
        pauses.onClip(documentId, sentenceId, spoken.pauseMs.toLong())
        return spoken.wav
    }

    /** The player ends this wait with an interrupt, when it goes to another place or stops. */
    private fun awaitSomebody() = try {
        readAhead.awaitSomebody()
    } catch (_: InterruptedException) {
        throw InterruptedIOException()
    }

    override fun pauseMsAfter(documentId: String, sentenceId: Int): Long = pauses.msAfter(documentId, sentenceId)

    /** The core plans its read-ahead from this sentence on. Nobody plays the clip. */
    fun planFrom(documentId: String, sentenceId: Int) {
        speak(documentId, sentenceId)
    }

    private fun speak(documentId: String, sentenceId: Int): SpokenAudio {
        val spoken = try {
            engine.speak {
                readAhead.speak(documentId) { planAhead ->
                    speech.speak(SpeakArgs(documentId, sentenceId.toUInt(), params.voiceId, params.rate, params.readAloud.toRecord(), params.pauses.toRecord(), planAhead))
                }
            }
        } catch (error: LectriceError) {
            if (error.name == ErrorName.SpeechEngineUnavailable) engine.ownVoiceFailed()
            throw SpeechIOException(documentId, error)
        } ?: throw SpeechIOException(documentId, LectriceError(if (engine.activeModel() == null) ErrorName.ModelMissing else ErrorName.SpeechEngineUnavailable))
        params.onClip(documentId, spoken.readyAheadMs.toLong())
        return spoken
    }
}

/** The book's audiobook file: each sentence is its slice of the file; no engine, nothing cached. */
class AudiobookSlices(val playback: AudiobookPlayback, private val slicer: SliceReader) : SentenceAudioSource {
    override fun audio(documentId: String, sentenceId: Int): ByteArray {
        val slice = playback.slices[sentenceId]?.takeIf { documentId == playback.documentId } ?: throw SpeechIOException(documentId, LectriceError(ErrorName.SentenceNotFound))
        return try {
            slicer.slice(playback.uri, slice.startMs, slice.endMs)
        } catch (error: LectriceError) {
            throw SpeechIOException(documentId, error)
        }
    }

    override fun rest() = slicer.close()

    override fun end() = slicer.end()
}

/**
 * Gets a sentence's WAV from the current [SentenceAudioSource]. `open` blocks on ExoPlayer's loader thread until the clip
 * is ready: for speech, the core's one speech queue is the only place it is made (playback and read-ahead share it).
 */
@UnstableApi
class SentenceDataSource(private val source: () -> SentenceAudioSource) : BaseDataSource(false) {
    private var uri: Uri? = null
    private var bytes: ByteArray = EMPTY
    private var position = 0
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        val (documentId, sentenceId) = SentenceUri.parse(dataSpec.uri) ?: throw IOException("not a sentence uri")
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        bytes = source().audio(documentId, sentenceId)
        position = dataSpec.position.toInt().coerceIn(0, bytes.size)
        opened = true
        transferStarted(dataSpec)
        val remaining = bytes.size - position
        return if (dataSpec.length != C.LENGTH_UNSET.toLong()) minOf(dataSpec.length, remaining.toLong()) else remaining.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val remaining = bytes.size - position
        if (remaining <= 0) return C.RESULT_END_OF_INPUT
        val count = minOf(length, remaining)
        System.arraycopy(bytes, position, buffer, offset, count)
        position += count
        bytesTransferred(count)
        return count
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        if (opened) {
            opened = false
            transferEnded()
        }
        uri = null
        bytes = EMPTY
    }

    class Factory(private val source: () -> SentenceAudioSource) : DataSource.Factory {
        override fun createDataSource(): DataSource = SentenceDataSource(source)
    }

    private companion object {
        val EMPTY = ByteArray(0)
    }
}
