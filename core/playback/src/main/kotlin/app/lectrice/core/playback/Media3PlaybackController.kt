package app.lectrice.core.playback

import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.lectrice.core.data.EngineHost
import app.lectrice.core.data.Log
import app.lectrice.core.data.RustCore
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.AudiobookMode
import app.lectrice.core.model.AudiobookRepository
import app.lectrice.core.model.Document
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.NotePause
import app.lectrice.core.model.Pages
import app.lectrice.core.model.PausingPlayer
import app.lectrice.core.model.PlaceChange
import app.lectrice.core.model.PlaceLabels
import app.lectrice.core.model.PlaceMemory
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.PlaybackOrder
import app.lectrice.core.model.PlaybackSpeed
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.PositionSaver
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.SettingsStore
import app.lectrice.core.model.SleepTimer
import app.lectrice.core.model.Toc
import app.lectrice.core.model.Voice
import app.lectrice.core.model.VoiceRepository
import app.lectrice.core.model.Voices
import app.lectrice.core.model.suspendRunCatching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext

/**
 * Real playback (files 05, 08, 09, 15, 16): one ExoPlayer whose playlist is a window of sentences; each item's audio
 * comes from [SentenceDataSource]. Lives for the process; [PlaybackService] wraps [player] in a MediaSession for the
 * lock screen, notification and Bluetooth. Every public method may be called from any thread; work runs on the main
 * looper, where ExoPlayer lives.
 */
@UnstableApi
class Media3PlaybackController(
    private val context: Context,
    private val core: RustCore,
    private val engine: EngineHost,
    private val library: LibraryRepository,
    private val voices: VoiceRepository,
    private val settings: SettingsStore,
    private val positions: PositionSaver,
    private val scope: CoroutineScope,
    private val serviceClass: Class<*>,
    private val audiobooks: AudiobookRepository,
    /** A new one for each audiobook that is played. */
    private val slicers: () -> SliceReader = { AudiobookSlicer(context) },
) : PlaybackController, WaitingBook {
    private val main = Handler(Looper.getMainLooper())
    private val params = SpeechParams()
    val readAhead = ReadAheadController(CoreReadAhead(core), settings, engine.assembled, scope, SystemClock::elapsedRealtime, ::planAgain)
    private val generated = GeneratedSpeech(core, engine, params, readAhead)
    /** Read on ExoPlayer's loader thread. */
    @Volatile private var sentenceAudio: SentenceAudioSource = generated
    /** Still open: the player may ask them for a sentence until its list is made for [sentenceAudio]. */
    private val replacedAudio = mutableListOf<SentenceAudioSource>()
    private var loadJob: Job? = null
    private val mutable = MutableStateFlow(PlaybackState())
    override val state: StateFlow<PlaybackState> = mutable.asStateFlow()

    private var document: Document? = null
    private var order: PlaybackOrder? = null
    private var pageLabels: Map<Int, String> = emptyMap()
    private var window = PlaylistWindow(0)
    private val memory = PlaceMemory(wallMs = System::currentTimeMillis, elapsedMs = SystemClock::elapsedRealtime)
    private var settleJob: Job? = null

    /** Set by play() and jumps: the next BUFFERING is "Preparing audio…", later ones mid-play are "Catching up…". */
    private var startingUp = false
    private var finished = false
    private var voiceMissing = false
    private var voiceFailed = false
    private var failuresInARow = 0
    private var retriedSentence: Int? = null
    private var engineHeld = false
    /** The book is set to its audiobook but the file can't be read (file 23 §3.7): nothing plays until it's found. */
    private var audiobookMissing = false
    private var fileSpeedPercent = PERCENT
    private val sleep = SleepWatch(SentenceAtPlayer(), scope + Dispatchers.Main, SystemClock::elapsedRealtime) { timer -> mutable.update { it.copy(sleep = timer) } }
    private val notePause = NotePause(ReadingPlayer(), SystemClock::elapsedRealtime)
    /** The same rule for a voice sample. */
    private val samplePause = NotePause(ReadingPlayer(), SystemClock::elapsedRealtime)
    private val waits = listOf(notePause, samplePause)
    private var statsJob: Job? = null
    private var controllerFuture: com.google.common.util.concurrent.ListenableFuture<MediaController>? = null

    val player: ExoPlayer by lazy { buildPlayer() }

    init {
        scope.launch(Dispatchers.Main) {
            settings.settings.map { it.sentenceOnLockScreen }.distinctUntilChanged().drop(1).collect { refreshMetadata() }
        }
        scope.launch(Dispatchers.Main) {
            settings.settings.map { it.readAhead }.distinctUntilChanged().drop(1).collect { readAhead.onSettingChanged() }
        }
        // Picked in the reader or in Settings: the open book goes on in it, too.
        scope.launch(Dispatchers.Main) {
            settings.settings.map { it.voiceId }.distinctUntilChanged().drop(1).collect { useVoice(usableVoice(availableVoices())) }
        }
        scope.launch(Dispatchers.Main) {
            settings.settings.map { it.speed }.distinctUntilChanged().drop(1).collect(::useSpeed)
        }
    }

    private fun buildPlayer(): ExoPlayer {
        val loadControl = DefaultLoadControl.Builder()
            // Small: the player only preloads the next few sentences; the core's read-ahead makes the rest in order.
            .setBufferDurationsMs(MIN_BUFFER_MS, MAX_BUFFER_MS, BUFFER_FOR_PLAYBACK_MS, BUFFER_AFTER_REBUFFER_MS)
            .build()
        val attributes = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build()
        return ExoPlayer.Builder(context)
            .setMediaSourceFactory(ProgressiveMediaSource.Factory(SentenceDataSource.Factory { sentenceAudio }))
            .setAudioAttributes(attributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setLoadControl(loadControl)
            .build()
            .also {
                it.addListener(listener)
                it.addListener(ReadingWatch(it, ::onReading))
            }
    }

    // ---- PlaybackController -------------------------------------------------------------------------------------

    override fun open(document: Document, sentenceId: Int?, play: Boolean) = onMain {
        val previous = this.document
        if (previous != null && previous.id != document.id) {
            forgetWaits()
            saveNow()
            player.pause()
            player.clearMediaItems()
            sleep.set(SleepTimer.Off)
        }
        startLoading { load(document, sentenceId, play) }
    }

    /** What was asked for last counts: an audiobook in another app can take a minute to look up, and must not come after it. Main thread. */
    private fun startLoading(load: suspend () -> Unit): Job {
        loadJob?.cancel()
        return scope.launch(Dispatchers.Main) { load() }.also { loadJob = it }
    }

    private suspend fun load(opened: Document, sentenceId: Int?, play: Boolean) {
        loadBook(opened, sentenceId, play)
        endReplacedAudio()
    }

    private fun useAudio(source: SentenceAudioSource) {
        if (source !== sentenceAudio) replacedAudio += sentenceAudio
        sentenceAudio = source
    }

    /**
     * An audiobook that isn't played any more lets go of its file and the phone's decoder. Not on this thread: it can be in the middle of a
     * sentence.
     */
    private fun endReplacedAudio() {
        val replaced = replacedAudio.toList()
        replacedAudio.clear()
        scope.launch(Dispatchers.IO) { replaced.forEach(SentenceAudioSource::end) }
    }

    private suspend fun loadBook(opened: Document, sentenceId: Int?, play: Boolean) {
        val available = availableVoices()
        val readAloud = settings.settings.value.readAloud
        val source = settings.audioSource(opened.id)
        val timeline = if (source == AudioSource.Audiobook) audiobooks.timeline(opened.id)?.takeIf { it.mode == AudiobookMode.Sentences } else null
        audiobookMissing = source == AudioSource.Audiobook && timeline == null
        val slices = timeline?.let { found ->
            val uri = audiobooks.links.value[opened.id]?.uri ?: return@let null
            AudiobookSlices(AudiobookPlayback(opened.id, uri, found.sentences.associateBy { it.sentenceId }), slicers())
        }
        useAudio(slices ?: generated)
        fileSpeedPercent = timeline?.fileSpeedPercent ?: PERCENT
        val built = try {
            buildOrder(opened, readAloud)
        } catch (error: LectriceError) {
            Log.w(SCOPE, "playback order failed", error)
            return
        }
        val isAnotherBook = document?.id != opened.id
        document = opened
        order = built
        pageLabels = Pages.labelLookup(opened.pages)
        window = PlaylistWindow(built.sentenceIds.size)
        // Read only now: another voice or speed may have been picked while the book loaded.
        val voiceId = usableVoice(available)
        val speed = settings.settings.value.speed
        params.voiceId = voiceId
        params.rate = speed.rate
        params.readAloud = readAloud
        player.playbackParameters = PlaybackParameters(playerRate(speed))
        finished = false
        val start = built.startingSentenceId(sentenceId)
        if (isAnotherBook) {
            memory.openBook(opened.listenedAtMs)
            if (start != null) positions.opened(opened.id, start, opened.listenedAtMs)
        }
        mutable.value = PlaybackState(
            documentId = opened.id,
            currentSentenceId = start,
            status = PlaybackStatus.Paused,
            speed = speed,
            voiceId = voiceId,
            readAloud = readAloud,
            // The same book from another source: the timer runs on. Another book has cancelled it.
            sleep = mutable.value.sleep,
            source = source,
            audiobookMissing = audiobookMissing,
            jumps = memory.jumps,
        )
        readAhead.onBook(if (fromFile()) null else opened.id)
        Log.i(SCOPE, "book loaded source=$source fromFile=${fromFile()} sentences=${built.sentenceIds.size} fileSpeed=$fileSpeedPercent")
        if (start != null) setWindowAround(start, prepare = false)
        if (play) play() else publish()
    }

    /** The audiobook's sentences (file 23 §3.4), else the core's playback order. */
    private suspend fun buildOrder(opened: Document, readAloud: ReadAloud): PlaybackOrder {
        val fromFile = (sentenceAudio as? AudiobookSlices)?.playback?.takeIf { it.documentId == opened.id }
        val ids = fromFile?.slices?.values?.sortedBy { it.startMs }?.map { it.sentenceId } ?: library.playbackOrder(opened.id, readAloud)
        return withContext(Dispatchers.Default) { PlaybackOrder(ids, opened) }
    }

    private fun fromFile(): Boolean = sentenceAudio is AudiobookSlices

    /** A file made at 1.5× plays at 1.0 for "1.5×" (file 23 §3.4). */
    private fun playerRate(speed: PlaybackSpeed): Float = if (fromFile()) speed.rate * PERCENT / fileSpeedPercent else speed.rate

    /** File 23: listen from the book's audiobook file or from speech made on the phone; keeps the place and play state. */
    override fun setAudioSource(source: AudioSource) = onMain {
        val opened = document ?: return@onMain
        settings.setAudioSource(opened.id, source)
        val wasPlaying = player.playWhenReady
        val current = mutable.value.currentSentenceId
        saveNow()
        player.pause()
        player.clearMediaItems()
        startLoading {
            if (source == AudioSource.Audiobook) suspendRunCatching { core.call("stop_read_ahead") { it.stopReadAhead(opened.id) } }
            load(opened, current, wasPlaying)
        }
    }

    override fun play() = onMain {
        if (!prepareToPlay()) return@onMain
        startService()
        player.playWhenReady = true
        publish()
    }

    /**
     * Every play button asks this first: the app's own and, through [SentencePlayer], the lock screen, the notification, a
     * headset and a car. False: there is nothing to play with, and the state says why. Main thread.
     */
    internal fun prepareToPlay(): Boolean {
        val built = order ?: return false
        forgetWaits()
        if (audiobookMissing) {
            publish()
            return false
        }
        if (!fromFile() && engine.activeModel() == null) {
            voiceMissing = true
            publish()
            return false
        }
        voiceMissing = false
        voiceFailed = false
        failuresInARow = 0
        if (finished) built.sentenceIds.firstOrNull()?.let(::goTo) else stepBackAfterPause()
        startingUp = true
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        settings.update { it.copy(lastPlayedDocumentId = document?.id) }
        return true
    }

    /** After a long pause the listener gets a sentence or two again to find the way back in. */
    private fun stepBackAfterPause() {
        val built = order ?: return
        val opened = document ?: return
        val current = mutable.value.currentSentenceId ?: return
        if (!settings.settings.value.stepBack) return
        val steps = memory.stepsBackAt(current, built, opened.toc)
        if (steps == 0) return
        Log.i(SCOPE, "step back after a pause steps=$steps")
        built.stepFrom(current, -steps)?.let(::goTo)
    }

    override fun pause() = onMain {
        forgetWaits()
        pauseNow()
    }

    private fun pauseNow() {
        player.playWhenReady = false
        saveNow()
        publish()
    }

    /** The pause button of the lock screen, the notification, a headset or a car, also while nothing plays ([SentencePlayer]). Main thread. */
    internal fun onPausePressed() = forgetWaits()

    /** Somebody decided about play and pause, or moved: nothing that made the book wait starts it again. */
    private fun forgetWaits() = waits.forEach(NotePause::forget)

    override fun waitForNote() = onMain { notePause.onWriting() }

    override fun goOnAfterNote() = onMain { notePause.onWritten() }

    override fun noteOutOfSight() = onMain { notePause.onOutOfSight() }

    override fun noteInSight() = onMain { notePause.onInSight() }

    override fun forgetNote() = onMain { notePause.forget() }

    /** Waiting for a note is an ordinary pause: the sleep timer stands still, and a long one steps back. */
    private inner class ReadingPlayer : PausingPlayer {
        override val isPlaying: Boolean get() = player.playWhenReady
        override val isSoundAway: Boolean get() = player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS
        override fun pause() = pauseNow()
        override fun play() = this@Media3PlaybackController.play()
    }

    override fun next() = onMain { step(1) }

    override fun previous() = onMain { step(-1) }

    private fun step(offset: Int) {
        val built = order ?: return
        val current = mutable.value.currentSentenceId ?: return
        val target = built.stepFrom(current, offset) ?: if (offset < 0) current else return
        moveTo(target, PlaceChange.Step)
    }

    override fun jumpTo(sentenceId: Int) = onMain { moveTo(sentenceId, PlaceChange.Jump) }

    override fun goBack() = onMain { memory.jumps.backTo?.let { moveTo(it, PlaceChange.Back) } }

    /** Everything the reader does to be somewhere else in the open book. */
    private fun moveTo(sentenceId: Int, change: PlaceChange) {
        val from = mutable.value.currentSentenceId ?: return
        val target = order?.resolvePlayable(sentenceId) ?: return
        goTo(target)
        onMoved(change, from, target)
    }

    /**
     * Moves the player, and nothing else. The state names the new sentence before the player does, so a transition to
     * another one was somebody else's move ([listener]).
     */
    private fun goTo(target: Int) {
        val position = order?.positionOf(target) ?: return
        finished = false
        mutable.update { it.copy(currentSentenceId = target) }
        if (window.contains(position) && player.mediaItemCount > 0) {
            player.seekTo(position - window.start, 0)
        } else {
            setWindowAround(target, prepare = player.playbackState != Player.STATE_IDLE)
        }
        if (player.playWhenReady) startingUp = true
    }

    private fun onMoved(change: PlaceChange, from: Int, to: Int) {
        forgetWaits()
        remember(change, from, to)
        if (!player.playWhenReady) saveNow()
        publish()
    }

    private fun remember(change: PlaceChange, from: Int, to: Int) {
        memory.onMove(change, from, to, order ?: return, keepsPlaying = player.playWhenReady)
        publishJumps()
    }

    private fun publishJumps() {
        mutable.update { it.copy(jumps = memory.jumps) }
        settleJob?.cancel()
        val wait = memory.settlesInMs() ?: return
        settleJob = scope.launch(Dispatchers.Main) {
            delay(wait)
            memory.settle()
            mutable.update { it.copy(jumps = memory.jumps) }
        }
    }

    /** The open book follows through the settings, as it does for a speed set there. */
    override fun setSpeed(speed: PlaybackSpeed) = settings.update { it.copy(speed = speed) }

    /** The pitch stays; the core plans its read-ahead with the new rate from the next sentence it is asked for. */
    private fun useSpeed(speed: PlaybackSpeed) {
        if (document == null) return
        memory.onSoundChanged()
        params.rate = speed.rate
        player.playbackParameters = PlaybackParameters(playerRate(speed))
        mutable.update { it.copy(speed = speed) }
        sleep.decide()
    }

    /** The voice for every book from now on; the open one follows through the settings. */
    override fun setVoice(voiceId: String) = onMain {
        if (!fromFile()) settings.update { it.copy(voiceId = voiceId) }
    }

    /** The voice picked last, or the default one while the model in use doesn't have it. */
    private fun usableVoice(available: List<Voice>): String = Voices.usable(settings.settings.value.voiceId, available)

    private suspend fun availableVoices(): List<Voice> = suspendRunCatching { voices.listVoices() }.getOrDefault(emptyList())

    /** Goes on in [voiceId] without remembering it: that is the user's to change ([setVoice]). */
    private fun useVoice(voiceId: String) {
        if (voiceId == params.voiceId) return
        memory.onSoundChanged()
        params.voiceId = voiceId
        mutable.update { it.copy(voiceId = voiceId) }
        val id = document?.id ?: return
        if (fromFile()) return
        scope.launch { suspendRunCatching { core.call("stop_read_ahead") { it.stopReadAhead(id) } } }
        mutable.value.currentSentenceId?.let { keepPlayingAt(it) }
    }

    override fun setReadAloud(readAloud: ReadAloud) = onMain {
        val opened = document ?: return@onMain
        if (fromFile()) return@onMain
        memory.onSoundChanged()
        params.readAloud = readAloud
        scope.launch(Dispatchers.Main) {
            val built = suspendRunCatching { buildOrder(opened, readAloud) }.getOrNull() ?: return@launch
            suspendRunCatching { core.call("stop_read_ahead") { it.stopReadAhead(opened.id) } }
            order = built
            window = PlaylistWindow(built.sentenceIds.size)
            mutable.update { it.copy(readAloud = readAloud) }
            val playing = mutable.value.currentSentenceId
            val current = playing?.let(built::resolvePlayable) ?: built.sentenceIds.firstOrNull() ?: return@launch
            if (current == playing) {
                keepPlayingAt(current)
                return@launch
            }
            mutable.update { it.copy(currentSentenceId = current) }
            setWindowAround(current, prepare = player.playbackState != Player.STATE_IDLE)
            publish()
        }
    }

    override fun waitForSample() = onMain {
        samplePause.onWriting()
        // Play after it goes on where the book was.
        memory.onSoundChanged()
    }

    override fun goOnAfterSample() = onMain { samplePause.onWritten() }

    override suspend fun awaitPlay() {
        state.first { it.isPlaying }
    }

    override fun setSleepTimer(timer: SleepTimer) = onMain { sleep.set(timer) }

    override fun retitle(documentId: String, title: String) = onMain {
        val opened = document?.takeIf { it.id == documentId } ?: return@onMain
        document = opened.copy(title = title)
        refreshMetadata()
    }

    override fun stop() = onMain {
        forgetWaits()
        saveNow()
        // Before the player's own stop, which leaves the wish to play: the next book would look as if it was playing.
        player.playWhenReady = false
        player.stop()
        player.clearMediaItems()
        sleep.set(SleepTimer.Off)
        settleJob?.cancel()
        loadJob?.cancel()
        document = null
        order = null
        useAudio(generated)
        endReplacedAudio()
        audiobookMissing = false
        readAhead.onBook(null)
        mutable.value = PlaybackState()
        releaseEngine()
    }

    /**
     * The app was swiped away while nothing is read: the player lets go of everything at once. What the user started (an export, a download, a
     * chapter that is prepared) holds the engine itself and goes on. Main thread.
     */
    internal fun onSwipedAway() {
        forgetWaits()
        pauseNow()
        player.stop()
        sentenceAudio.rest()
        controllerFuture?.let(MediaController::releaseFuture)
        controllerFuture = null
        engine.unloadSoon()
    }

    /** The model changed (file 11 "Use this"): reload, keep the place, play again if it was playing. */
    fun modelChanged() = onMain {
        val wasPlaying = player.playWhenReady
        val current = mutable.value.currentSentenceId
        player.pause()
        scope.launch(Dispatchers.Main) {
            suspendRunCatching { core.call("stop_all_read_ahead") { it.stopAllReadAhead() } }
            engine.modelChanged()
            useVoice(usableVoice(availableVoices()))
            if (current != null) restartAt(current)
            if (wasPlaying) play()
        }
    }

    // ---- Window and items ---------------------------------------------------------------------------------------

    /** Rebuilds the player's items around the sentence, which starts again (a new model). */
    private fun restartAt(sentenceId: Int) {
        setWindowAround(sentenceId, prepare = player.playbackState != Player.STATE_IDLE)
        if (player.playWhenReady) startingUp = true
        publish()
    }

    /**
     * A voice or read-aloud change (R3.2, R3.3): the playing item stays, so its sentence goes on without starting again;
     * every other item is new, so the next sentence is made with the new settings.
     */
    private fun keepPlayingAt(sentenceId: Int) {
        val built = order ?: return
        val position = built.positionOf(sentenceId) ?: return
        if (player.mediaItemCount == 0 || sentenceIdOf(player.currentMediaItem) != sentenceId) return restartAt(sentenceId)
        val index = player.currentMediaItemIndex
        val kept = window.rebuildKeeping(position)
        player.removeMediaItems(index + 1, player.mediaItemCount)
        player.removeMediaItems(0, index)
        player.addMediaItems(0, items(kept.before))
        player.addMediaItems(items(kept.after))
        sleep.decide()
        publish()
    }

    private fun setWindowAround(sentenceId: Int, prepare: Boolean) {
        val built = order ?: return
        val position = built.positionOf(sentenceId) ?: return
        val index = window.rebuildAround(position)
        player.setMediaItems(items(window.start, window.end), index, 0)
        if (prepare) player.prepare()
    }

    private fun items(positions: IntRange): List<MediaItem> = items(positions.first, positions.last + 1)

    private fun items(from: Int, to: Int): List<MediaItem> {
        val built = order ?: return emptyList()
        val opened = document ?: return emptyList()
        return (from until to).map { item(opened, built, built.sentenceIds[it]) }
    }

    /** File 09 §3.3: title = the sentence (or the section title with the setting off), artist = "Ch. 7 · Book". */
    private fun item(opened: Document, built: PlaybackOrder, sentenceId: Int): MediaItem {
        val labels = PlaceLabels.of(opened, built, sentenceId, params.rate, pageLabels)
        val sentenceOnLock = settings.settings.value.sentenceOnLockScreen
        val title = if (sentenceOnLock) shorten(built.sentence(sentenceId)?.text.orEmpty()) else labels.listenTitle()
        val artist = if (sentenceOnLock) labels.mediaArtist(opened.title) else opened.title
        val metadata = MediaMetadata.Builder().setTitle(title).setDisplayTitle(title).setArtist(artist).setAlbumTitle(opened.title).build()
        return MediaItem.Builder().setMediaId("${opened.id}:$sentenceId").setUri(SentenceUri.of(opened.id, sentenceId)).setMediaMetadata(metadata).build()
    }

    /** Every item in one change: 200 of them one by one keep the main thread busy for seconds. The sound goes on. */
    private fun refreshMetadata() {
        val built = order ?: return
        val opened = document ?: return
        if (player.mediaItemCount == 0) return
        val renewed = (0 until player.mediaItemCount).map { index ->
            val kept = player.getMediaItemAt(index)
            sentenceIdOf(kept)?.let { item(opened, built, it) } ?: kept
        }
        player.replaceMediaItems(0, player.mediaItemCount, renewed)
    }

    private fun sentenceIdOf(item: MediaItem?): Int? = item?.mediaId?.substringAfterLast(':')?.toIntOrNull()

    // ---- Player events ------------------------------------------------------------------------------------------

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val id = sentenceIdOf(mediaItem) ?: return
            val built = order ?: return
            val from = mutable.value.currentSentenceId
            mutable.update { it.copy(currentSentenceId = id, readyAheadMs = params.readyAheadMs) }
            retriedSentence = null
            if (from != null && from != id) when (reason) {
                Player.MEDIA_ITEM_TRANSITION_REASON_AUTO -> remember(PlaceChange.Heard, from, id)
                // The lock screen's, a headset's or a car's next and previous go straight to the player.
                Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> {
                    finished = false
                    onMoved(PlaceChange.Step, from, id)
                }
            }
            if (player.playWhenReady) document?.id?.let { positions.playingAt(it, id, memory.heardAtMs) }
            built.positionOf(id)?.let { position ->
                val change = window.advance(position)
                if (!change.isEmpty) {
                    player.addMediaItems(items(change.appendFrom, change.appendFrom + change.appendCount))
                    if (change.dropFromFront > 0) player.removeMediaItems(0, change.dropFromFront)
                }
            }
            sleep.decide()
            publish()
        }

        /** Also when the length of the sentence that plays gets known. */
        override fun onTimelineChanged(timeline: Timeline, reason: Int) = sleep.look()

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_READY -> {
                    startingUp = false
                    failuresInARow = 0
                }
                Player.STATE_ENDED -> {
                    val built = order
                    if (built != null && mutable.value.currentSentenceId == built.lastSentenceId) {
                        finished = true
                        player.playWhenReady = false
                        saveNow()
                    }
                }
            }
            publish()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady) {
                memory.onSound(false)
                saveNow()
                when (reason) {
                    Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM -> sleepStopped()
                    // Another app has the sound now, or the headset was pulled out. It is told in a pause, too.
                    Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> forgetWaits()
                }
            }
            publish()
        }

        /** A phone call begins, or it is over and the player goes on by itself. */
        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
            if (playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS) waits.forEach(NotePause::onSoundAway)
            if (playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) return
            if (player.playWhenReady) stepBackAfterPause() else waits.forEach(NotePause::onSoundBack)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            memory.onSound(isPlaying)
            publishJumps()
            // A phone call can outlast the app: the place is kept with the moment the sound stopped.
            if (player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) saveNow()
            sleep.onSound(isPlaying)
            publish()
        }

        override fun onPlayerError(error: PlaybackException) = handleError(error)
    }

    private fun onReading(reading: Reading) {
        readAhead.onReading(reading)
        if (reading == Reading.UnderWay) holdEngine() else releaseEngine()
    }

    private fun planAgain() {
        val id = document?.id ?: return
        val current = mutable.value.currentSentenceId ?: return
        scope.launch(Dispatchers.IO) { suspendRunCatching { generated.audio(id, current) } }
    }

    /** File 09 §3.5. */
    private fun handleError(error: PlaybackException) {
        val name = (error.cause as? SpeechIOException)?.error?.name ?: ErrorName.Internal
        val current = mutable.value.currentSentenceId
        Log.w(SCOPE, "player error ${name.name} sentence=$current fromFile=${fromFile()}")
        val action = PlaybackErrorPolicy.decide(name, fromFile(), retried = retriedSentence == current, failuresInARow)
        when (action) {
            PlaybackErrorPolicy.Action.AudiobookMissing -> {
                audiobookMissing = true
                player.playWhenReady = false
                mutable.update { it.copy(audiobookMissing = true) }
            }
            PlaybackErrorPolicy.Action.VoiceMissing -> {
                voiceMissing = true
                player.playWhenReady = false
            }
            PlaybackErrorPolicy.Action.VoiceFailed -> {
                if (name != ErrorName.SpeechEngineUnavailable) countSkip()
                voiceFailed = true
                player.playWhenReady = false
            }
            PlaybackErrorPolicy.Action.ReloadOrder -> scope.launch(Dispatchers.Main) { reloadOrder() }
            PlaybackErrorPolicy.Action.DefaultVoice -> {
                useVoice(Voices.DEFAULT_VOICE_ID)
                player.prepare()
                return
            }
            PlaybackErrorPolicy.Action.Retry -> {
                retriedSentence = current
                player.prepare()
                return
            }
            PlaybackErrorPolicy.Action.Skip -> {
                countSkip()
                step(1)
                player.prepare()
            }
        }
        publish()
    }

    private fun countSkip() {
        failuresInARow++
        mutable.update { it.copy(skippedCount = it.skippedCount + 1) }
    }

    private suspend fun reloadOrder() {
        val opened = document ?: return
        val built = suspendRunCatching { buildOrder(opened, params.readAloud) }.getOrNull() ?: return pauseNow()
        order = built
        window = PlaylistWindow(built.sentenceIds.size)
        val current = mutable.value.currentSentenceId?.let(built::resolvePlayable) ?: return pauseNow()
        setWindowAround(current, prepare = true)
    }

    private fun publish() {
        val status = when {
            document == null -> PlaybackStatus.Idle
            voiceMissing -> PlaybackStatus.VoiceMissing
            voiceFailed -> PlaybackStatus.VoiceFailed
            finished -> PlaybackStatus.Finished
            !player.playWhenReady -> PlaybackStatus.Paused
            player.playbackState == Player.STATE_READY -> PlaybackStatus.Playing
            startingUp -> PlaybackStatus.Preparing
            else -> PlaybackStatus.CatchingUp
        }
        val isInterrupted = player.playWhenReady && player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE
        mutable.update { it.copy(status = status, readyAheadMs = params.readyAheadMs, error = if (voiceFailed) ErrorName.SpeechEngineUnavailable else null, isInterrupted = isInterrupted) }
    }

    // ---- Engine, stats, service ---------------------------------------------------------------------------------

    private fun holdEngine() {
        if (engineHeld || fromFile()) return
        engineHeld = true
        engine.acquire()
        statsJob?.cancel()
        statsJob = scope.launch {
            while (true) {
                delay(STATS_INTERVAL_MS)
                val stats = suspendRunCatching { core.call("speech_stats") { it.speechStats() } }.getOrNull()
                mutable.update { it.copy(rtf = stats?.rtfMedian) }
            }
        }
    }

    private fun releaseEngine() {
        if (!engineHeld) return
        engineHeld = false
        statsJob?.cancel()
        engine.release()
    }

    /** Binds a MediaController so Media3 starts the session service and promotes it to the foreground while playing. */
    private fun startService() {
        if (controllerFuture != null) return
        controllerFuture = MediaController.Builder(context, SessionToken(context, ComponentName(context, serviceClass))).buildAsync()
    }

    // ---- Sleep timer (file 15) ----------------------------------------------------------------------------------

    private inner class SentenceAtPlayer : SleepingPlayer {
        override val sentenceLeftMs: Long?
            get() = if (player.duration == C.TIME_UNSET) null else ((player.duration - player.currentPosition) / player.playbackParameters.speed).toLong().coerceAtLeast(0)

        override val nextSentenceId: Int? get() = mutable.value.currentSentenceId?.let { order?.stepFrom(it, 1) }

        /** The chapter's end is the next chapter-level entry. */
        override val chapterEndSentenceId: Int?
            get() {
                val toc = document?.toc ?: return null
                val location = Toc.location(toc, mutable.value.currentSentenceId) ?: return null
                return Toc.entryEndSentenceId(toc, location.chapterIndex)
            }

        override var volume: Float
            get() = player.volume
            set(value) {
                player.volume = value
            }

        override var pausesAfterSentence: Boolean
            get() = player.pauseAtEndOfMediaItems
            set(value) {
                player.pauseAtEndOfMediaItems = value
            }
    }

    private fun sleepStopped() {
        if (!sleep.hasStopped()) return
        readAhead.onSleepTimerFired()
        // Paused at the end of a sentence that was heard: a later play starts at the next one.
        val current = mutable.value.currentSentenceId ?: return
        val next = order?.stepFrom(current, 1) ?: return
        goTo(next)
        onMoved(PlaceChange.Heard, current, next)
    }

    // ---- Helpers ------------------------------------------------------------------------------------------------

    private fun saveNow() {
        val current = mutable.value
        val id = current.documentId ?: return
        current.currentSentenceId?.let { positions.saveNow(id, it, memory.heardAtMs) }
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    /** Media resumption after process death (file 09 §3.9): the last played book at its saved place. */
    suspend fun resumeLastBook(): Boolean {
        val id = settings.settings.value.lastPlayedDocumentId ?: return false
        val opened = suspendRunCatching { library.getDocument(id, markOpened = false) }.getOrNull() ?: return false
        withContext(Dispatchers.Main) {
            // A book that somebody opens meanwhile goes first.
            val opening = loadJob?.takeIf { it.isActive } ?: startLoading { load(opened, opened.lastSentenceId, play = false) }
            opening.join()
        }
        return true
    }

    /** Whitespace collapsed, at most 120 characters (the system shows about 35–40 anyway). */
    private fun shorten(text: String): String {
        val single = text.replace(WHITESPACE, " ").trim()
        return if (single.length <= TITLE_MAX) single else single.take(TITLE_MAX - 1).trimEnd() + "…"
    }

    private companion object {
        const val SCOPE = "Playback"
        const val PERCENT = 100
        const val MIN_BUFFER_MS = 5_000
        const val MAX_BUFFER_MS = 15_000
        const val BUFFER_FOR_PLAYBACK_MS = 250
        const val BUFFER_AFTER_REBUFFER_MS = 500
        const val STATS_INTERVAL_MS = 30_000L
        const val TITLE_MAX = 120
        val WHITESPACE = Regex("\\s+")
    }
}
