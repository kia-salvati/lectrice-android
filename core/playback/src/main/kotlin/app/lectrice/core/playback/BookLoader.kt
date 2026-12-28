package app.lectrice.core.playback

import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.AudiobookMode
import app.lectrice.core.model.AudiobookRepository
import app.lectrice.core.model.Document
import app.lectrice.core.model.FileTimes
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.Pages
import app.lectrice.core.model.PlaybackOrder
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.SettingsStore
import app.lectrice.core.model.Voice
import app.lectrice.core.model.VoiceRepository
import app.lectrice.core.model.suspendRunCatching
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** All that the player needs of a book besides its text. Complete before it goes in, so the player takes the whole of it or nothing. */
internal class LoadedBook(
    val order: PlaybackOrder,
    val pageLabels: Map<Int, String>,
    val voices: List<Voice>,
    val readAloud: ReadAloud,
    val source: AudioSource,
    /** Null: its speech is made. */
    val slices: AudiobookSlices?,
    /** Those of [slices]. */
    val fileTimes: FileTimes?,
    val fileSpeedPercent: Int,
) {
    /** It is set to its audiobook, and the file can't be read. */
    val isAudiobookMissing: Boolean get() = source == AudioSource.Audiobook && slices == null
}

/** Reads a book for the player, as the settings want it. Changes nothing, so a load can be dropped at any time. */
internal class BookLoader(
    private val library: LibraryRepository,
    private val voices: VoiceRepository,
    private val settings: SettingsStore,
    private val audiobooks: AudiobookRepository,
    private val slicers: () -> SliceReader,
) {
    /** Throws [LectriceError]. An audiobook that lies in another app can take a minute to look up. */
    suspend fun load(document: Document): LoadedBook = withContext(Dispatchers.Default) {
        val readAloud = settings.settings.value.readAloud
        val source = settings.audioSource(document.id)
        val timeline = if (source == AudioSource.Audiobook) audiobooks.timeline(document.id, document.cleanerVersion)?.takeIf { it.mode == AudiobookMode.Sentences } else null
        val slices = timeline?.let { found ->
            val uri = audiobooks.links.value[document.id]?.uri ?: return@let null
            AudiobookSlices(AudiobookPlayback(document.id, uri, found.sentences.associateBy { it.sentenceId }), slicers())
        }
        LoadedBook(
            order = PlaybackOrder(slices?.inOrder() ?: library.playbackOrder(document.id, readAloud), document),
            pageLabels = Pages.labelLookup(document.pages),
            voices = availableVoices(),
            readAloud = readAloud,
            source = source,
            slices = slices,
            fileTimes = timeline?.takeIf { slices != null }?.let(::FileTimes),
            fileSpeedPercent = timeline?.fileSpeedPercent ?: NORMAL_SPEED_PERCENT,
        )
    }

    /** The book's text as it is now, with its place. Nobody opens the book for that. Throws [LectriceError]. */
    suspend fun text(documentId: String): Document = library.getDocument(documentId, markOpened = false)

    /** The same; when nothing about the text has changed, its blocks are still those of [before], so that who asks for them can tell. */
    suspend fun textAgain(before: Document): Document = withContext(Dispatchers.Default) {
        val now = text(before.id)
        val isSame = now == before.copy(title = now.title, lastSentenceId = now.lastSentenceId, listenedAtMs = now.listenedAtMs)
        if (isSame) before.copy(title = now.title) else now
    }

    /** Nothing was chosen differently for the book since [loaded] was read. */
    fun isAsChosen(documentId: String, loaded: LoadedBook): Boolean =
        loaded.readAloud == settings.settings.value.readAloud && loaded.source == settings.audioSource(documentId)

    suspend fun availableVoices(): List<Voice> = suspendRunCatching { voices.listVoices() }.getOrDefault(emptyList())

    /** The audiobook's own sentences (file 23 §3.4). */
    private fun AudiobookSlices.inOrder(): List<Int> = playback.slices.values.sortedBy { it.startMs }.map { it.sentenceId }

    private companion object {
        const val NORMAL_SPEED_PERCENT = 100
    }
}
