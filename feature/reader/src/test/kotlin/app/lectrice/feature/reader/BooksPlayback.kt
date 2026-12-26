package app.lectrice.feature.reader

import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.Document
import app.lectrice.core.model.HeardBook
import app.lectrice.core.model.HeardBookRules
import app.lectrice.core.model.JumpHistory
import app.lectrice.core.model.OnItsWay
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.suspendRunCatching
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The player as a reader sees it: one book is heard, and another one takes its place only as [HeardBookRules] says. It also counts what it
 * is asked for. [scope]: where a book is loaded, longer than any reader.
 */
internal class BooksPlayback(private val scope: CoroutineScope, private val settings: FakeSettings = FakeSettings()) : PlaybackController by FakePlayback(settings) {
    override val state = MutableStateFlow(PlaybackState())

    /** The book that came in last, and its first sentence. */
    var opened: Pair<String, Int?>? = null

    /** No book comes in until this is completed. If it fails, the book can't be loaded. */
    var slow: CompletableDeferred<Unit>? = null
    val looks = mutableListOf<String>()
    val listened = mutableListOf<Pair<String, Int?>>()

    /** The books whose text it was told to read again. */
    val readAgain = mutableListOf<String>()
    var jumpedTo: Int? = null

    /** What was chosen last, for any book. */
    var source: AudioSource? = null
    var backs = 0
    var plays = 0
    var pauses = 0
    var toggles = 0
    var steps = 0

    /** What it was told about a note. */
    val noted = mutableListOf<String>()

    private class Way(val documentId: String, val isLook: Boolean, var plays: Boolean, var sentenceId: Int? = null) {
        lateinit var job: Job
    }

    private var way: Way? = null

    /** What is asked of the heard book. */
    val asked: Int get() = listOfNotNull(jumpedTo).size + backs + plays + pauses + toggles + steps

    override suspend fun look(documentId: String, document: suspend () -> Document): Boolean {
        looks += documentId
        if (way?.plays != true && !HeardBookRules.staysHeard(heard(), documentId)) {
            val look = Way(documentId, isLook = true, plays = false)
            start(look, document)
            try {
                look.job.join()
            } finally {
                if (way === look && !look.plays) withdraw()
            }
        }
        return state.value.documentId == documentId
    }

    override fun listenTo(documentId: String, sentenceId: Int?, document: suspend () -> Document) {
        listened += documentId to sentenceId
        val next = way
        if (next?.documentId == documentId) {
            next.plays = true
            if (sentenceId != null) next.sentenceId = sentenceId
            tell()
        } else if (state.value.documentId == documentId) {
            withdraw()
            if (sentenceId != null) jumpTo(sentenceId)
            play()
        } else {
            start(Way(documentId, isLook = false, plays = true, sentenceId), document)
        }
    }

    private fun heard() = state.value.run { documentId?.let { HeardBook(it, isListenedTo, wasPlayed) } }

    private fun start(next: Way, document: suspend () -> Document) {
        withdraw()
        way = next
        next.job = scope.launch {
            try {
                val text = suspendRunCatching { document().also { slow?.await() } }.getOrNull() ?: return@launch
                if (next.isLook && !next.plays && HeardBookRules.staysHeard(heard(), next.documentId)) return@launch
                way = null
                putIn(text, next)
            } finally {
                if (way === next) {
                    way = null
                    tell()
                }
            }
        }
        tell()
    }

    private fun putIn(text: Document, next: Way) {
        val own = text.lastSentenceId ?: 0
        val start = next.sentenceId ?: own
        val arrival = state.value.jumps.arrival
        opened = text.id to start
        state.value = PlaybackState(
            documentId = text.id,
            currentSentenceId = start,
            status = PlaybackStatus.Paused,
            title = text.title,
            readAloud = settings.settings.value.readAloud,
            source = settings.audioSource(text.id),
            jumps = if (start == own) JumpHistory(arrival = arrival) else JumpHistory(backTo = own, arrival = arrival + 1),
        )
        if (next.plays) play()
    }

    private fun withdraw() {
        val next = way ?: return
        way = null
        next.job.cancel()
        tell()
    }

    private fun tell() = state.update { it.copy(onItsWay = way?.run { OnItsWay(documentId, plays) }) }

    override fun play() {
        plays++
        if (way?.run { isLook && !plays } == true) withdraw()
        state.update { it.copy(status = PlaybackStatus.Playing, wasPlayed = true) }
    }

    override fun pause() {
        pauses++
        way?.let { if (it.isLook) it.plays = false else withdraw() }
        state.update { it.copy(status = if (it.documentId == null) PlaybackStatus.Idle else PlaybackStatus.Paused) }
        tell()
    }

    override fun togglePlayPause() {
        toggles++
        if (state.value.isPlaying) pause() else play()
    }

    override suspend fun readAgain(documentId: String) {
        readAgain += documentId
        slow?.await()
    }

    override fun jumpTo(sentenceId: Int) {
        jumpedTo = sentenceId
    }

    override fun next() {
        steps++
    }

    override fun previous() {
        steps++
    }

    override fun goBack() {
        backs++
    }

    override fun setAudioSource(documentId: String, source: AudioSource) {
        this.source = source
        settings.setAudioSource(documentId, source)
        state.update { if (it.documentId == documentId) it.copy(source = source) else it }
    }

    override fun waitForNote() {
        noted += "wait"
    }

    override fun goOnAfterNote() {
        noted += "go on"
    }

    override fun forgetNote() {
        noted += "forget"
    }

    override fun noteOutOfSight() {
        noted += "out of sight"
    }

    override fun noteInSight() {
        noted += "in sight"
    }
}
