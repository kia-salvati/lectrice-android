package app.lectrice.core.playback

import android.content.Context
import app.lectrice.core.data.CoreEngine
import app.lectrice.core.data.EngineFactory
import app.lectrice.core.data.EngineHost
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
import app.lectrice.core.model.Document
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.PositionSaver
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.Sentence
import app.lectrice.core.model.SettingsStore
import app.lectrice.core.model.TimedSentence
import app.lectrice.core.model.Voice
import app.lectrice.core.model.VoiceRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.lang.reflect.Proxy

/** For the members a test never reaches. */
internal inline fun <reified T : Any> notUsed(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> error("${method.name} is not used here") } as T

internal const val SENTENCES = 200
internal const val SENTENCE_MS = 2_000L

internal fun book(id: String) = Document(
    id = id,
    title = "Invented $id",
    pageCount = 1,
    cleanerVersion = 1,
    pages = emptyList(),
    toc = emptyList(),
    blocks = listOf(Block(0, BlockKind.Paragraph, null, 0, spoken = true, text = null, sentences = List(SENTENCES) { Sentence(it, "Sentence $it.", 0) }, cue = null)),
    lastSentenceId = null,
)

internal class FakeSettings : SettingsStore {
    val sources = mutableMapOf<String, AudioSource>()
    override val settings = MutableStateFlow(AppSettings())
    override fun update(change: (AppSettings) -> AppSettings) {
        settings.value = change(settings.value)
    }
    override fun audioSource(documentId: String) = sources[documentId] ?: AudioSource.Generated
    override fun setAudioSource(documentId: String, source: AudioSource) {
        sources[documentId] = source
    }
    override fun isSlowTipShown(documentId: String) = true
    override fun setSlowTipShown(documentId: String) = Unit
    override fun forgetBook(documentId: String) = Unit
}

private object FakeLibrary : LibraryRepository by notUsed() {
    override suspend fun playbackOrder(documentId: String, readAloud: ReadAloud) = (0 until SENTENCES).toList()
    override suspend fun savePosition(documentId: String, sentenceId: Int, listened: Boolean) = Unit
}

private object NoVoices : VoiceRepository {
    override suspend fun listVoices() = emptyList<Voice>()
}

/** Every book has an audiobook of [SENTENCES] sentences. */
internal class FakeAudiobooks(vararg documentIds: String) : AudiobookRepository by notUsed() {
    /** The books whose audiobook takes time to look up, until it is completed. */
    val slow = mutableMapOf<String, CompletableDeferred<Unit>>()

    override val links = MutableStateFlow(documentIds.associateWith { AudiobookLink(it, "file:///$it.m4b", AudiobookKind.OwnExport, AudiobookMode.Sentences, false, 100, 100, SENTENCES * SENTENCE_MS, null, "$it.m4b", 1, 0, 0) })
    override suspend fun timeline(documentId: String): AudiobookTimeline {
        slow[documentId]?.await()
        return AudiobookTimeline(AudiobookMode.Sentences, 100, SENTENCES * SENTENCE_MS, List(SENTENCES) { TimedSentence(it, it * SENTENCE_MS, (it + 1) * SENTENCE_MS) })
    }
}

/** Remembers which file is open. */
internal class FakeSlicer : SliceReader {
    @Volatile var openUri: String? = null
        private set
    @Volatile var isEnded = false
        private set

    override fun slice(uri: String, startMs: Long, endMs: Long): ByteArray {
        openUri = uri
        return ByteArray(0)
    }

    override fun close() {
        openUri = null
    }

    override fun end() {
        isEnded = true
        close()
    }
}

/** The real player and controller, with nothing of the core: [settings] says which of the books of [audiobooks] play from them. */
internal fun testController(context: Context, scope: CoroutineScope, settings: FakeSettings, audiobooks: FakeAudiobooks, slicers: () -> SliceReader): Media3PlaybackController {
    val models = ModelStore(File(context.filesDir, "models"))
    val core = RustCore(context, debug = false)
    val engine = EngineHost(notUsed<CoreEngine>(), models, EngineFactory(models), settings, scope) { null }
    return Media3PlaybackController(context, core, engine, FakeLibrary, NoVoices, settings, PositionSaver(FakeLibrary, scope), scope, PlaybackService::class.java, audiobooks, slicers)
}
