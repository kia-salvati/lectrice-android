package app.lectrice.core.playback

import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import app.lectrice.core.data.CoreEngine
import app.lectrice.core.data.EngineFactory
import app.lectrice.core.data.EngineHost
import app.lectrice.core.data.ModelSpec
import app.lectrice.core.data.ModelStore
import app.lectrice.core.data.RustCore
import app.lectrice.core.model.AppSettings
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.AudiobookKind
import app.lectrice.core.model.AudiobookLink
import app.lectrice.core.model.AudiobookMode
import app.lectrice.core.model.AudiobookRepository
import app.lectrice.core.model.AudiobookTimeline
import app.lectrice.core.model.Block
import app.lectrice.core.model.BlockKind
import app.lectrice.core.model.BookPlace
import app.lectrice.core.model.Document
import app.lectrice.core.model.DocumentOverview
import app.lectrice.core.model.DocumentSummary
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.PageLabel
import app.lectrice.core.model.PositionSaver
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.Sentence
import app.lectrice.core.model.SettingsStore
import app.lectrice.core.model.TimedSentence
import app.lectrice.core.model.TocEntry
import app.lectrice.core.model.Voice
import app.lectrice.core.model.VoiceRepository
import app.lectrice.core.model.Voices
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import uniffi.lectrice_ffi.CoreErrorInfo
import uniffi.lectrice_ffi.EngineConfig
import uniffi.lectrice_ffi.EngineStatus
import uniffi.lectrice_ffi.SpeakArgs
import uniffi.lectrice_ffi.SpokenAudio
import java.io.File
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** For the members a test never reaches. */
internal inline fun <reified T : Any> notUsed(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> error("${method.name} is not used here") } as T

internal const val SENTENCES = 200
internal const val SENTENCE_MS = 2_000L

/** Every sentence is a paragraph of its own, and there are ten on a page: sentence 25 is on the page with the number 102. */
internal fun book(id: String, vararg chaptersAt: Int) = Document(
    id = id,
    title = "Invented $id",
    pageCount = SENTENCES / 10,
    cleanerVersion = 1,
    pages = List(SENTENCES / 10) { PageLabel(it, "${it + 100}") },
    toc = chaptersAt.mapIndexed { index, sentenceId -> TocEntry(index, "Chapter ${index + 1}", 1, sentenceId, sentenceId / 10) },
    blocks = List(SENTENCES) { Block(it, BlockKind.Paragraph, null, it / 10, spoken = true, text = null, sentences = listOf(Sentence(it, "Sentence $it.", it / 10)), cue = null) },
    lastSentenceId = null,
)

/** The text of [book], made anew: [added] new sentences stand before the one that was number [from], so from there on the numbers are higher. */
internal fun madeAnew(id: String, from: Int, added: Int = 5): Document {
    val before = book(id)
    val texts = before.blocks.take(from).map { it.sentences.single() } +
        List(added) { Sentence(0, "New sentence $it.", from / 10) } +
        before.blocks.drop(from).map { it.sentences.single() }
    return before.copy(blocks = texts.mapIndexed { number, sentence -> before.blocks.first().copy(id = number, pageIndex = sentence.pageIndex, sentences = listOf(sentence.copy(id = number))) })
}

internal class FakeSettings : SettingsStore {
    val sources = mutableMapOf<String, AudioSource>()
    override val settings = MutableStateFlow(AppSettings())

    /** The engine and the player change them on threads of their own. */
    override fun update(change: (AppSettings) -> AppSettings) = settings.update(change)
    override fun audioSource(documentId: String) = sources[documentId] ?: AudioSource.Generated
    override fun setAudioSource(documentId: String, source: AudioSource) {
        sources[documentId] = source
    }
    override fun isSlowTipShown(documentId: String) = true
    override fun setSlowTipShown(documentId: String) = Unit
    override fun forgetBook(documentId: String) = Unit
}

internal class FakeLibrary : LibraryRepository by notUsed() {
    /** The books whose order takes time, until it is completed. */
    val slow = mutableMapOf<String, CompletableDeferred<Unit>>()

    /** Read aloud only with the footnotes. */
    val footnotes = mutableMapOf<String, Set<Int>>()

    /** The places that were written, in that order. */
    val saved = CopyOnWriteArrayList<Pair<String, Int>>()

    /** Where the books were left. */
    val places = ConcurrentHashMap<String, BookPlace>()

    /** The books whose text isn't [book] any more. */
    val texts = ConcurrentHashMap<String, Document>()

    /** The core doesn't tell anything about them. */
    val removed: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Writing a place takes time, until it is completed. */
    @Volatile var slowSave: CompletableDeferred<Unit>? = null

    /** How often a text was read. */
    val textsRead = AtomicInteger()

    override suspend fun getDocument(documentId: String, markOpened: Boolean): Document {
        textsRead.incrementAndGet()
        find(documentId)
        val place = places[documentId]
        return (texts[documentId] ?: book(documentId)).copy(lastSentenceId = place?.sentenceId, listenedAtMs = place?.heardAtMs)
    }

    override suspend fun playbackOrder(documentId: String, readAloud: ReadAloud): List<Int> {
        slow[documentId]?.await()
        find(documentId)
        val numbers = texts[documentId]?.blocks?.map(Block::id) ?: (0 until SENTENCES)
        return numbers.filter { readAloud.footnotes || it !in footnotes[documentId].orEmpty() }
    }

    override suspend fun savePosition(documentId: String, sentenceId: Int, listened: Boolean) {
        slowSave?.await()
        saved += documentId to sentenceId
        find(documentId)
        places[documentId] = BookPlace(sentenceId, if (listened) System.currentTimeMillis() else null)
    }

    private fun find(documentId: String) {
        if (documentId in removed) throw LectriceError(ErrorName.DocumentNotFound)
    }

    override suspend fun overview(documentId: String): DocumentOverview {
        find(documentId)
        val place = places[documentId]
        return DocumentOverview(DocumentSummary(documentId, "Invented $documentId", "$documentId.pdf", 1, SENTENCES, 0, 0, place?.sentenceId, listenedAtMs = place?.heardAtMs), isOutdated = false)
    }
}

/** No voice is known. */
internal class FakeVoices : VoiceRepository {
    /** What happens while somebody asks, on the thread that asks. */
    @Volatile var onList: () -> Unit = {}

    override suspend fun listVoices(): List<Voice> {
        onList()
        return emptyList()
    }
}

/** Every book has an audiobook of [SENTENCES] sentences. */
internal class FakeAudiobooks(vararg documentIds: String) : AudiobookRepository by notUsed() {
    /** The books whose audiobook takes time to look up, until it is completed. */
    val slow = mutableMapOf<String, CompletableDeferred<Unit>>()

    /** The books whose audiobook can't be read. */
    val missing = mutableSetOf<String>()

    override val links = MutableStateFlow(documentIds.associateWith { AudiobookLink(it, "file:///$it.m4b", AudiobookKind.OwnExport, AudiobookMode.Sentences, false, 100, 100, SENTENCES * SENTENCE_MS, null, "$it.m4b", 1, 0, 0) })
    /** The books, and the rules that had made their texts. */
    val askedFor = CopyOnWriteArrayList<Pair<String, Int>>()

    override suspend fun timeline(documentId: String, cleanerVersion: Int): AudiobookTimeline? {
        askedFor += documentId to cleanerVersion
        slow[documentId]?.await()
        if (documentId in missing) return null
        return AudiobookTimeline(AudiobookMode.Sentences, 100, SENTENCES * SENTENCE_MS, List(SENTENCES) { TimedSentence(it, it * SENTENCE_MS, (it + 1) * SENTENCE_MS) })
    }
}

internal const val SAMPLE_RATE = 8_000

/** So much silence as a WAV clip. */
private fun silence(ms: Long) = wav(ShortArray((SAMPLE_RATE * ms / 1_000).toInt()))

internal fun wav(samples: ShortArray): ByteArray {
    val dataBytes = samples.size * 2
    val clip = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
    clip.put("RIFF".toByteArray()).putInt(36 + dataBytes).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
    clip.putInt(SAMPLE_RATE).putInt(SAMPLE_RATE * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(dataBytes)
    samples.forEach(clip::putShort)
    return clip.array()
}

private val cutOut = silence(SENTENCE_MS)

/** Remembers which file is open. */
internal class FakeSlicer : SliceReader {
    @Volatile var openUri: String? = null
        private set
    @Volatile var isEnded = false
        private set

    /** What happens while a sentence is cut out. */
    @Volatile var onSlice: () -> Unit = {}

    @Synchronized
    override fun slice(uri: String, startMs: Long, endMs: Long): ByteArray {
        if (isEnded) throw LectriceError(ErrorName.FileUnreadable)
        openUri = uri
        onSlice()
        return cutOut
    }

    @Synchronized
    override fun close() {
        openUri = null
    }

    @Synchronized
    override fun end() {
        isEnded = true
        close()
    }
}

/** Each model has its own pace, so the length of a sentence tells who has said it. */
internal val ModelSpec.sentenceMs: Long get() = SENTENCE_MS + ordinal * 200

/** A sentence as a voice has said it. */
internal data class Spoken(val sentenceId: Int, val model: ModelSpec, val voiceId: String = Voices.DEFAULT_VOICE_ID)

/**
 * A voice that can be installed and loads at once. Everything it is asked to say fails, unless it [speaks]: there is no core. Like the core, it
 * can't be stopped in the middle of a sentence, and keeps the engine that makes it in memory until the end of it.
 */
internal class FakeSpeech(context: Context) : CoreEngine, SentenceSpeech {
    private class Engine(val model: ModelSpec)

    val models = ModelStore(File(context.filesDir, "models"))

    /** What the core answers to everything. */
    @Volatile var error = ErrorName.Internal

    /** What happens while the core is asked something, on the thread that asks. */
    @Volatile var onCall: () -> Unit = {}

    /** Asked for each sentence: the clip that comes instead of its own, with its pause, or an error of the core. */
    @Volatile var instead: (SpeakArgs) -> ByteArray? = { null }

    /** Each sentence is silence, as long as its model takes for it ([sentenceMs]). */
    @Volatile var speaks = false

    /** The silence at the end of each clip, before the next sentence. */
    @Volatile var pauseMs: (SpeakArgs) -> Int = { 0 }

    /** Everything that was asked for, in that order. */
    val asked = CopyOnWriteArrayList<SpeakArgs>()

    /** The sentences that were made, in that order. */
    val spoken = CopyOnWriteArrayList<Spoken>()

    /** Making these sentences takes time, until it is completed. */
    val slow = ConcurrentHashMap<Spoken, CompletableDeferred<Unit>>()

    /** How long making a sentence takes, in ms of the phone's clock. */
    @Volatile var takes: (SpeakArgs) -> Long = { 0 }

    /** Loading a model takes time, until it is completed. */
    @Volatile var slowLoad: CompletableDeferred<Unit>? = null

    /** What was loaded or tried, in that order. */
    val loads = CopyOnWriteArrayList<ModelSpec>()

    /** What Android says is free; null when unknown. */
    @Volatile var freeMemory: Long? = null

    /** These models have only the default voice. */
    val oneVoiced: MutableSet<ModelSpec> = ConcurrentHashMap.newKeySet()

    /** These models can't be loaded. */
    val broken: MutableSet<ModelSpec> = ConcurrentHashMap.newKeySet()

    /** The most engines that were in memory at the same time. */
    @Volatile var mostInMemory = 0
        private set

    /** How often the core was told something else than to say a sentence, for instance to make nothing more ahead. */
    val otherCalls = AtomicInteger()

    private var loaded: Engine? = null
    private val making = mutableListOf<Engine>()

    /** Without a folder for its data it fails before it looks for its library. */
    val core = RustCore(
        object : ContextWrapper(context) {
            override fun getFilesDir(): File {
                otherCalls.incrementAndGet()
                onCall()
                throw LectriceError(error)
            }
        },
        debug = false,
    )

    fun install(vararg specs: ModelSpec = arrayOf(ModelSpec.Fast)) = specs.forEach { spec ->
        models.dir(spec).mkdirs()
        models.markInstalled(spec)
    }

    override fun reload(config: EngineConfig): EngineStatus {
        val model = ModelSpec.entries.single { models.dir(it).path == (config as EngineConfig.Kokoro).modelDir }
        synchronized(making) { loaded = null }
        loads += model
        val next = Engine(model)
        synchronized(making) { mostInMemory = maxOf(mostInMemory, (making + next).distinct().size) }
        slowLoad.await()
        if (model in broken) return EngineStatus.Failed(CoreErrorInfo(ErrorName.SpeechEngineUnavailable.name, code = 2002u, operational = true, message = ""))
        synchronized(making) { loaded = next }
        return EngineStatus.Ready("fake", loadMs = 1uL)
    }

    /** How often it was given up. */
    val unloads = AtomicInteger()

    override fun unload() {
        unloads.incrementAndGet()
        synchronized(making) { loaded = null }
    }

    /** What the core has measured. */
    @Volatile var pace: Float? = null

    override suspend fun pace(): Float? = pace

    override fun speak(args: SpeakArgs): SpokenAudio {
        onCall()
        asked += args
        val instead = instead(args)
        if (!speaks) throw LectriceError(error)
        val engine = synchronized(making) { loaded?.also(making::add) } ?: throw LectriceError(ErrorName.SpeechEngineUnavailable)
        try {
            if (engine.model in oneVoiced && args.voiceId != Voices.DEFAULT_VOICE_ID) throw LectriceError(ErrorName.VoiceUnknown)
            val sentence = Spoken(args.sentenceId.toInt(), engine.model, args.voiceId)
            slow[sentence].await()
            work(takes(args))
            spoken += sentence
        } finally {
            synchronized(making) { making -= engine }
        }
        val pauseMs = pauseMs(args)
        val durationMs = engine.model.sentenceMs + pauseMs
        return SpokenAudio(instead ?: silence(durationMs), durationMs.toUInt(), readyAheadMs = 0u, pauseMs.toUInt())
    }

    private fun CompletableDeferred<Unit>?.await() = waitWhile { this?.isCompleted == false }

    private fun work(ms: Long) {
        val end = SystemClock.elapsedRealtime() + ms
        waitWhile { SystemClock.elapsedRealtime() < end }
    }

    /** Nobody can interrupt it, like a call of the core. */
    private fun waitWhile(isSo: () -> Boolean) {
        var isInterrupted = false
        while (isSo()) {
            try {
                Thread.sleep(1)
            } catch (_: InterruptedException) {
                isInterrupted = true
            }
        }
        if (isInterrupted) Thread.currentThread().interrupt()
    }
}

internal fun testEngine(scope: CoroutineScope, settings: SettingsStore, speech: FakeSpeech) =
    EngineHost(speech, speech.models, EngineFactory(speech.models), settings, scope) { speech.freeMemory }

/** The real player and controller, with nothing of the core: [settings] says which of the books of [audiobooks] play from them. */
internal fun testController(
    context: Context,
    scope: CoroutineScope,
    settings: SettingsStore,
    library: LibraryRepository,
    audiobooks: AudiobookRepository,
    voices: VoiceRepository,
    speech: FakeSpeech,
    engine: EngineHost,
    wordChanges: StateFlow<Long> = MutableStateFlow(0L),
    positions: PositionSaver = PositionSaver(library, scope),
    slicers: () -> SliceReader,
) = Media3PlaybackController(context, speech.core, engine, library, voices, settings, positions, scope, PlaybackService::class.java, audiobooks, wordChanges, slicers, speech)
