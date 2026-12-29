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
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.lectrice.core.data.EngineHost
import app.lectrice.core.data.Log
import app.lectrice.core.data.RustCore
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.AudiobookRepository
import app.lectrice.core.model.BookPlace
import app.lectrice.core.model.BookThatWaits
import app.lectrice.core.model.Document
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.HeardBook
import app.lectrice.core.model.HeardBookRules
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.OnItsWay
import app.lectrice.core.model.Pages
import app.lectrice.core.model.PauseStyle
import app.lectrice.core.model.PausingPlayer
import app.lectrice.core.model.PlaceChange
import app.lectrice.core.model.PlaceLabels
import app.lectrice.core.model.PlaceMemory
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.PlaybackNotice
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
import app.lectrice.core.model.VoiceStop
import app.lectrice.core.model.Voices
import app.lectrice.core.model.suspendRunCatching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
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
    library: LibraryRepository,
    voices: VoiceRepository,
    private val settings: SettingsStore,
    private val positions: PositionSaver,
    private val scope: CoroutineScope,
    private val serviceClass: Class<*>,
    audiobooks: AudiobookRepository,
    /** Another number each time that sentences may be read with other words from now on. */
    wordChanges: StateFlow<Long>,
    /** A new one for each audiobook that is played. */
    slicers: () -> SliceReader = { AudiobookSlicer(context) },
    private val speech: SentenceSpeech = CoreSentenceSpeech(core),
) : PlaybackController, WaitingBook {
    private val main = Handler(Looper.getMainLooper())
    private val loader = BookLoader(library, voices, settings, audiobooks, slicers)
    private val params = SpeechParams()
    val readAhead = ReadAheadController(CoreReadAhead(core), settings, engine.assembled, scope, SystemClock::elapsedRealtime, ::planAgain)
    private val generated = GeneratedSpeech(speech, engine, params, readAhead)
    /** Read on ExoPlayer's loader thread. */
    @Volatile private var sentenceAudio: SentenceAudioSource = generated
    /** The book that is on its way into the player. The next one replaces it. */
    private var opening: Opening? = null
    /** Beside [opening]. The next one replaces it and does its work, too, and it ends with its book. */
    private var change: Change? = null
    /** The heard book's text may be another one by now. Stays until it was read again. */
    private var isTextOld = false
    private val gaveWay = GaveWay()
    override val waiting: StateFlow<BookThatWaits?> = gaveWay.book
    private val mutable = MutableStateFlow(PlaybackState())
    override val state: StateFlow<PlaybackState> = mutable.asStateFlow()
    private val mutableNotices = MutableSharedFlow<PlaybackNotice>(extraBufferCapacity = NOTICES_KEPT)
    override val notices: SharedFlow<PlaybackNotice> = mutableNotices.asSharedFlow()

    private var document: Document? = null
    private var order: PlaybackOrder? = null
    private var pageLabels: Map<Int, String> = emptyMap()
    private var window = PlaylistWindow(0)
    /** Its clip was in the player before what is chosen now. Started again, it needs a new one. */
    private var olderSentence: Int? = null
    private val memory = PlaceMemory(wallMs = System::currentTimeMillis, elapsedMs = SystemClock::elapsedRealtime)
    private var settleJob: Job? = null

    /** Set by play() and jumps: the next BUFFERING is "Preparing audio…", later ones mid-play are "Catching up…". */
    private var startingUp = false
    private var wasPlayed = false
    private var finished = false
    private var voiceMissing = false
    private var voiceStop: VoiceStop? = null
    private val failures = FailuresSoFar()
    private var reading = Reading.Stopped
    private var isAppInFront = false

    /** [PlaybackService], without which there is no card. Main thread. */
    internal var isServiceThere = false
    private var engineHeld = false
    /** The book is set to its audiobook but the file can't be read (file 23 §3.7): nothing plays until it's found. */
    private var audiobookMissing = false
    private var fileSpeedPercent = PERCENT
    private val sleep = SleepWatch(SentenceAtPlayer(), scope + Dispatchers.Main, SystemClock::elapsedRealtime) { timer -> mutable.update { it.copy(sleep = timer) } }
    private val waits = Waits(ReadingPlayer(), SystemClock::elapsedRealtime)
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
            settings.settings.map { it.voiceId }.distinctUntilChanged().drop(1).collect { useVoice(usableVoice(loader.availableVoices())) }
        }
        scope.launch(Dispatchers.Main) {
            settings.settings.map { it.speed }.distinctUntilChanged().drop(1).collect(::useSpeed)
        }
        scope.launch(Dispatchers.Main) {
            settings.settings.map { it.pauses }.distinctUntilChanged().drop(1).collect(::usePauses)
        }
        scope.launch(Dispatchers.Main) {
            settings.settings.map { it.readAloud }.distinctUntilChanged().drop(1).collect(::useReadAloud)
        }
        scope.launch(Dispatchers.Main) {
            wordChanges.drop(1).collect { useNewSpeech() }
        }
        scope.launch {
            engine.givenUp.collect { mutableNotices.tryEmit(PlaybackNotice.ModelNotLoaded(it.wanted.info.name, it.used.info.name, it.lowMemory)) }
        }
    }

    private fun buildPlayer(): ExoPlayer {
        val loadControl = DefaultLoadControl.Builder()
            // Small: the player only preloads the next few sentences; the core's read-ahead makes the rest in order.
            .setBufferDurationsMs(MIN_BUFFER_MS, MAX_BUFFER_MS, BUFFER_FOR_PLAYBACK_MS, BUFFER_AFTER_REBUFFER_MS)
            .build()
        val attributes = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build()
        return ExoPlayer.Builder(context)
            .setMediaSourceFactory(ProgressiveMediaSource.Factory(SentenceDataSource.Factory { sentenceAudio }).setLoadErrorHandlingPolicy(LoaderAttempts()))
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

    /**
     * Whether speech that wasn't made is asked for again is up to [PlaybackErrorPolicy]. Left alone, the loader would ask three more times before
     * each of its answers, seconds apart. A file is tried again, as it costs next to nothing.
     */
    private inner class LoaderAttempts : DefaultLoadErrorHandlingPolicy() {
        override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long = if (fromFile()) super.getRetryDelayMsFor(loadErrorInfo) else C.TIME_UNSET
    }

    // ---- PlaybackController -------------------------------------------------------------------------------------

    override suspend fun look(documentId: String, document: suspend () -> Document): Boolean = withContext(Dispatchers.Main.immediate) {
        val before = opening
        when {
            // Nobody looks at that one any more.
            before?.plays == true || HeardBookRules.staysHeard(heard(), documentId) -> if (before?.isOnlyLook == true) withdraw()
            // It comes as the book that was played, and only once.
            before?.isBroughtBack == true && before.documentId == documentId -> awaitOpening()
            else -> {
                val look = Opening(documentId, Opening.Wish.Look, plays = false)
                startOpening(look, document)
                try {
                    look.job.join()
                } finally {
                    onLeft(look)
                }
            }
        }
        mutable.value.documentId == documentId
    }

    private fun onLeft(look: Opening) {
        if (opening !== look) return
        if (look.plays) look.isLeft = true else withdraw()
    }

    override fun listenTo(documentId: String, sentenceId: Int?, document: suspend () -> Document) = onMain {
        val next = opening
        val heard = this.document?.takeIf { it.id == documentId }
        when {
            next?.documentId == documentId -> {
                next.plays = true
                next.isNoteOpen = false
                if (sentenceId != null) next.sentenceId = sentenceId
                hearAboutHeadset()
                publish()
            }
            heard == null -> startOpening(Opening(documentId, Opening.Wish.Listen, plays = true, sentenceId), document)
            // It is to be heard with what was just chosen for it. As it is, it may not even be able to play.
            change != null && !isTextOld && !player.playWhenReady -> startOpening(Opening(documentId, Opening.Wish.Listen, plays = true, sentenceId)) { heard }
            else -> {
                withdraw()
                if (sentenceId != null) moveTo(sentenceId, PlaceChange.Jump)
                play()
            }
        }
    }

    override fun goBackToWaiting() = onMain {
        val left = gaveWay.take() ?: return@onMain
        val id = left.document.id
        startOpening(Opening(id, Opening.Wish.GoBack, left.playsAgain, isFinished = left.isFinished)) { if (left.isTextOld) loader.text(id) else left.document }
    }

    override fun forgetWaiting() = onMain(gaveWay::forget)

    /** The app came to the screen or left it. Main thread. */
    fun onAppInFront(isInFront: Boolean) {
        isAppInFront = isInFront
        if (isInFront && !isServiceThere) MediaCard.clearOld(context)
        tellEngine()
        readAhead.onAppInFront(isInFront)
    }

    override fun closed() = onMain { if (!mutable.value.isPlaying) withdraw() }

    override fun swipedAway() = onMain { if (!isGoingOn()) onSwipedAway() }

    /** Main thread. */
    internal fun isGoingOn(): Boolean = player.playWhenReady && player.mediaItemCount > 0

    override suspend fun bringBack(): Boolean = withContext(Dispatchers.Main.immediate) {
        awaitOpening()
        val playedLast = settings.settings.value.lastPlayedDocumentId
        if (document == null && playedLast != null) {
            startOpening(Opening(playedLast, Opening.Wish.BringBack, plays = false)) { loader.text(playedLast) }
            awaitOpening()
        }
        document != null
    }

    /** Also for the one that takes the place of the one that is on its way now. */
    private suspend fun awaitOpening() {
        while (true) (opening ?: return).job.join()
    }

    private fun heard(): HeardBook? = mutable.value.run { documentId?.let { HeardBook(it, isListenedTo, wasPlayed) } }

    /** The heard book stays in the player until this one is ready, also if it never gets ready. */
    private fun startOpening(next: Opening, document: suspend () -> Document) {
        withdraw()
        opening = next
        if (next.plays) hearAboutHeadset()
        next.job = scope.launch(Dispatchers.Main) {
            try {
                bringIn(next, document)
            } finally {
                if (opening === next) {
                    opening = null
                    publish()
                }
            }
        }
        publish()
    }

    private suspend fun bringIn(next: Opening, document: suspend () -> Document) {
        val text = textOrNull(document) ?: return
        val place = positions.newest(text)
        val loaded = load(text)
        if (next.isTextOld) {
            next.isTextOld = false
            return bringIn(next) { loader.text(next.documentId) }
        }
        val opened = text.copy(title = next.title ?: text.title)
        if (loaded == null) {
            if (next.plays || next.isGoingBack) mutableNotices.tryEmit(PlaybackNotice.NotOpened(opened.title))
            return
        }
        // Asked again: somebody can have begun to listen since.
        if (next.isOnlyLook && HeardBookRules.staysHeard(heard(), next.documentId)) return
        opening = null
        keepBefore(next)
        // Not every place of the heard book is written.
        val start = if (this.document?.id == next.documentId) here() else place
        putIn(opened, loaded, start, next.plays, next)
        if (next.isGoingBack) settings.update { it.copy(lastPlayedDocumentId = next.documentId) }
        if (next.isNoteOpen) waitForNote()
    }

    /** The heard book gives way to [next]. */
    private fun keepBefore(next: Opening) {
        val before = document?.takeIf { it.id != next.documentId }
        val left = if (next.takesOver) HeardBookRules.leftBehind(heard()) else null
        if (before != null && left != null) {
            gaveWay.keep(GaveWay.Book(before, left.playsAgain, finished, isTextOld), mutable.value.pageLabel.orEmpty())
        } else if (gaveWay.book.value?.documentId == next.documentId) {
            gaveWay.forget()
        }
    }

    /** What is on its way doesn't come. */
    private fun withdraw() {
        val next = opening ?: return
        opening = null
        next.job.cancel()
        publish()
    }

    /** Silence is wanted, so what is on its way doesn't break it. A book that somebody looks at or wants back comes without its voice. */
    private fun silenceOpening() {
        val next = opening ?: return
        if (next.isOnlyHeard) withdraw() else next.plays = false
    }

    /** The player tells the same reason for a pause only once: without this, a headset that is pulled out for the second time wouldn't be heard of. */
    private fun hearAboutHeadset() {
        if (!player.playWhenReady) player.playWhenReady = false
    }

    override suspend fun readAgain(documentId: String) = withContext(Dispatchers.Main.immediate) {
        opening?.takeIf { it.documentId == documentId }?.isTextOld = true
        gaveWay.onTextOld(documentId)
        if (document?.id == documentId) {
            isTextOld = true
            startChange(isChosen = false)
            while (true) (change ?: break).job.join()
        }
    }

    /** The heard book is loaded anew, with what is chosen for it now. */
    private fun startChange(isChosen: Boolean = true) {
        val next = Change(isChosen || change?.isChosen == true)
        dropChange()
        change = next
        next.job = scope.launch(Dispatchers.Main) {
            try {
                bringIn(next)
            } finally {
                if (change === next) change = null
            }
        }
    }

    private fun dropChange() {
        change?.job?.cancel()
        change = null
    }

    private suspend fun bringIn(next: Change) {
        val heard = document ?: return
        val text = if (isTextOld) textOrNull { loader.textAgain(heard) } else heard
        // What could be read of a damaged book isn't always its name.
        if (text != null && text.title != heard.title) retitle(heard.id, text.title)
        if (text?.blocks === heard.blocks) {
            isTextOld = false
            if (!next.isChosen) return
        }
        val loaded = text?.let { load(it) }
        if (loaded != null) suspendRunCatching { core.call("stop_read_ahead") { it.stopReadAhead(heard.id) } }
        if (loaded == null) {
            // After an error the player has stopped. What is there may be readable after this sentence, and else the reading stops with a word about it.
            if (player.playWhenReady) player.prepare()
            return
        }
        // It can have another name by now.
        putIn(text.copy(title = document?.title ?: text.title), loaded, placeIn(text, loaded.order), plays = player.playWhenReady)
    }

    /** The heard book goes on at its sentence. If the number of it means another one in the new [text], the core has moved the place that it knows. */
    private fun placeIn(text: Document, now: PlaybackOrder): BookPlace? {
        val here = here() ?: return null
        val isSame = now.sentence(here.sentenceId) == order?.sentence(here.sentenceId)
        val sentenceId = if (isSame) here.sentenceId else text.lastSentenceId ?: here.sentenceId
        return here.copy(sentenceId = sentenceId)
    }

    private fun here(): BookPlace? = mutable.value.currentSentenceId?.let { BookPlace(it, memory.heardAtMs) }

    /** Null: it can't be read. */
    private suspend fun textOrNull(read: suspend () -> Document): Document? = suspendRunCatching { read() }.getOrElse { error ->
        Log.w(SCOPE, "text not loaded", error)
        null
    }

    /** Null: the book can't be played. */
    private suspend fun load(opened: Document): LoadedBook? {
        while (true) {
            val loaded = suspendRunCatching { loader.load(opened) }.getOrElse { error ->
                Log.w(SCOPE, "book not loaded", error)
                return null
            }
            if (loader.isAsChosen(opened.id, loaded)) return loaded
        }
    }

    /**
     * The only way into the player, for another book and for what was chosen anew. Nothing in here suspends: document, order, place, sound and the
     * session's titles are always of one book, and a load that was replaced or withdrawn can't come in late. With [plays], a book that plays
     * isn't paused in between: started again during a call, it would read into the call. [next]: how it came here; null for a change. Main thread.
     */
    private fun putIn(opened: Document, loaded: LoadedBook, place: BookPlace?, plays: Boolean, next: Opening? = null) {
        val isAnotherBook = document?.id != opened.id
        val isNewText = next == null && document?.blocks !== opened.blocks
        // An opening of the heard book has done the work of what was chosen for it.
        if (isAnotherBook || (next != null && !isTextOld)) dropChange()
        if (isAnotherBook || isNewText) isTextOld = false
        if (isAnotherBook) {
            waits.forget()
            // Back to a book that was paused.
            if (!plays) player.playWhenReady = false
            saveNow()
        }
        val replaced = sentenceAudio
        val audio = loaded.slices ?: generated
        // The same voice reads on in its sentence, and only what comes after it is new.
        val readsOn = !isAnotherBook && loaded.source == mutable.value.source && audio === replaced && player.playbackState != Player.STATE_IDLE
        val own = loaded.order.startingSentenceId(place?.sentenceId)
        val pressed = next?.sentenceId?.let(loaded.order::resolvePlayable)
        val start = pressed ?: own
        // At its last sentence a book from the library was read to its end, as the library says, too. One that is heard can be paused in it.
        val wasReadToEnd = if (isAnotherBook) next?.isFinished ?: (place != null) else finished
        // In notes that aren't read any more. Who is listening there hears the last sentence before them once more, and not the book from its start.
        val isBehindEnd = !plays && place != null && loaded.order.lastSentenceId.let { it != null && place.sentenceId > it }

        document = opened
        order = loaded.order
        pageLabels = loaded.pageLabels
        window = PlaylistWindow(loaded.order.sentenceIds.size)
        sentenceAudio = audio
        audiobookMissing = loaded.isAudiobookMissing
        fileSpeedPercent = loaded.fileSpeedPercent
        if (isAnotherBook || loaded.source != mutable.value.source) {
            voiceMissing = false
            voiceStop = null
        }
        if (next != null) failures.forget()
        if (isAnotherBook) {
            wasPlayed = next?.isGoingBack == true || next?.isBroughtBack == true
            memory.openBook(place?.heardAtMs)
            if (own != null) positions.opened(opened.id, own, place?.heardAtMs)
        }
        // The number of the way back after a jump means another sentence now.
        if (isNewText) memory.settle()
        if (own != null && pressed != null) memory.onMove(PlaceChange.Jump, own, pressed, loaded.order, keepsPlaying = false)
        // Read only now: another voice or speed may have been picked while the book loaded.
        val speed = settings.settings.value.speed
        params.rate = speed.rate
        params.readAloud = loaded.readAloud
        params.pauses = settings.settings.value.pauses
        player.playbackParameters = PlaybackParameters(playerRate(speed))
        finished = pressed == null && (isBehindEnd || (wasReadToEnd && loaded.order.isFinishedAt(place?.sentenceId)))
        if (!readsOn) {
            params.voiceId = usableVoice(loaded.voices)
            startingUp = plays
        }
        val before = if (readsOn) mutable.value else PlaybackState(sleep = mutable.value.sleep)
        mutable.value = asPlayed(
            before.copy(
                documentId = opened.id,
                currentSentenceId = start,
                speed = speed,
                voiceId = params.voiceId,
                readAloud = loaded.readAloud,
                pauses = params.pauses,
                source = loaded.source,
                fileTimes = loaded.fileTimes,
                audiobookMissing = audiobookMissing,
                jumps = memory.jumps,
            ),
        )
        if (!readsOn) {
            readAhead.onBook(if (fromFile()) null else opened.id)
            // The reading can go on from one to the other, and then nobody tells ([onReading]).
            holdEngineWhileNeeded()
        }
        Log.i(SCOPE, "book loaded source=${loaded.source} fromFile=${fromFile()} sentences=${loaded.order.sentenceIds.size} fileSpeed=$fileSpeedPercent")
        when {
            start == null -> player.clearMediaItems()
            readsOn -> keepPlayingAt(start)
            else -> setWindowAround(start, prepare = false)
        }
        if (replaced !== audio) end(replaced)
        if (isAnotherBook || isNewText) keepSleepTimer(opened)
        if (plays && !(readsOn && player.playWhenReady)) startReading() else publish()
    }

    /** The timer goes on with the next book or text, and the end of the chapter is the one of its chapter. */
    private fun keepSleepTimer(opened: Document) {
        if (mutable.value.sleep != SleepTimer.EndOfChapter || opened.toc.isNotEmpty()) return
        sleep.set(SleepTimer.Off)
        mutableNotices.tryEmit(PlaybackNotice.NoChapters)
    }

    /**
     * An audiobook that isn't played any more lets go of its file and the phone's decoder, once the player has no list of it any more. Not on
     * this thread: it can be in the middle of a sentence.
     */
    private fun end(audio: SentenceAudioSource) {
        scope.launch(Dispatchers.IO) { audio.end() }
    }

    private fun fromFile(): Boolean = sentenceAudio is AudiobookSlices

    /** A file made at 1.5× plays at 1.0 for "1.5×" (file 23 §3.4). */
    private fun playerRate(speed: PlaybackSpeed): Float = if (fromFile()) speed.rate * PERCENT / fileSpeedPercent else speed.rate

    /** File 23: listen from the book's audiobook file or from speech made on the phone; keeps the place and play state. */
    override fun setAudioSource(documentId: String, source: AudioSource) = onMain {
        settings.setAudioSource(documentId, source)
        if (document?.id == documentId) startChange()
    }

    override fun play() = onMain {
        failures.forget()
        startReading()
    }

    private fun startReading() {
        if (!getReady()) {
            player.playWhenReady = false
            return
        }
        holdService()
        // Told again, the player asks Android for the sound again. During a call the answer is "later", which it takes for a yes.
        if (!player.playWhenReady) player.playWhenReady = true
        publish()
    }

    /**
     * Every play button asks this first: the app's own and, through [SentencePlayer], the lock screen, the notification, a
     * headset and a car. False: there is nothing to play with, and the state says why. Main thread.
     */
    internal fun prepareToPlay(): Boolean {
        failures.forget()
        return getReady().also { if (it) holdService() }
    }

    private fun getReady(): Boolean {
        // Without a sentence the player is at its end at once, and would keep the wish to play.
        val built = order?.takeIf { it.sentenceIds.isNotEmpty() } ?: return false
        waits.forget()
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
        voiceStop = null
        if (finished) built.sentenceIds.firstOrNull()?.let(::goTo) else stepBackAfterPause()
        startingUp = true
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        settings.update { it.copy(lastPlayedDocumentId = document?.id) }
        wasPlayed = true
        // Who looks at another book listens to this one from now on. Who goes back to a paused one wants to hear it.
        opening?.let { if (it.isOnlyLook) withdraw() else it.plays = true }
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
        onPausePressed()
        pauseNow()
    }

    private fun pauseNow() {
        player.playWhenReady = false
        saveNow()
        publish()
    }

    /** The pause button of the lock screen, the notification, a headset or a car, also while nothing plays ([SentencePlayer]). Main thread. */
    internal fun onPausePressed() = onWait {
        waits.forget()
        silenceOpening()
    }

    /** Whether the reading goes on by itself is part of the state, also when nothing else changes. */
    private fun onWait(happens: () -> Unit) = onMain {
        happens()
        publish()
    }

    override fun waitForNote() = onWait {
        opening?.isNoteOpen = true
        waits.forNote()
    }

    override fun goOnAfterNote() = onWait {
        opening?.isNoteOpen = false
        waits.noteWritten()
    }

    override fun noteOutOfSight() = onMain(waits::noteOutOfSight)

    override fun noteInSight() = onWait(waits::noteInSight)

    override fun forgetNote() = onWait {
        opening?.isNoteOpen = false
        waits.forgetNote()
    }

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
        if (window.contains(position) && player.mediaItemCount > 0 && target != olderSentence) {
            player.seekTo(position - window.start, 0)
        } else {
            setWindowAround(target, prepare = player.playbackState != Player.STATE_IDLE)
        }
        if (player.playWhenReady) startingUp = true
    }

    private fun onMoved(change: PlaceChange, from: Int, to: Int) {
        waits.forget()
        if (change != PlaceChange.Heard) failures.forget()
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

    private fun usePauses(pauses: PauseStyle) {
        if (document == null) return
        params.pauses = pauses
        mutable.update { it.copy(pauses = pauses) }
        useNewSpeech()
    }

    /** Other pauses or other words. */
    private fun useNewSpeech() {
        if (document == null || fromFile()) return
        memory.onSoundChanged()
        makeAnew()
    }

    private fun useReadAloud(readAloud: ReadAloud) {
        val opened = document ?: return
        // It came in with it already. What is on its way can have been read with another choice.
        if (readAloud == mutable.value.readAloud && change == null) return
        // An audiobook reads what it was made with.
        if (fromFile() && settings.audioSource(opened.id) == AudioSource.Audiobook) return
        memory.onSoundChanged()
        startChange()
    }

    override fun waitForSample() = onWait {
        waits.forSample()
        // Play after it goes on where the book was.
        memory.onSoundChanged()
    }

    override fun goOnAfterSample() = onWait(waits::sampleEnded)

    override suspend fun awaitPlay() {
        state.first { it.isPlaying }
    }

    override fun setSleepTimer(timer: SleepTimer) = onMain { sleep.set(timer) }

    override fun retitle(documentId: String, title: String) = onMain {
        gaveWay.retitle(documentId, title)
        opening?.takeIf { it.documentId == documentId }?.title = title
        val opened = document?.takeIf { it.id == documentId } ?: return@onMain
        document = opened.copy(title = title)
        refreshMetadata()
        publish()
    }

    override suspend fun stopFor(documentId: String) {
        withContext(Dispatchers.Main.immediate) {
            if (opening?.documentId == documentId) withdraw()
            gaveWay.forget(documentId)
            if (document?.id == documentId) letGo()
        }
        positions.leave(documentId)
    }

    /** No book is heard any more, until the next one comes in. */
    private fun letGo() {
        dropChange()
        waits.forget()
        saveNow()
        // Before the player's own stop, which leaves the wish to play: the next book would look as if it was playing.
        player.playWhenReady = false
        player.stop()
        player.clearMediaItems()
        // It goes on for a book that is about to take over: that one would read all night.
        if (opening?.plays != true) sleep.set(SleepTimer.Off)
        settleJob?.cancel()
        document = null
        order = null
        end(sentenceAudio)
        sentenceAudio = generated
        audiobookMissing = false
        voiceMissing = false
        voiceStop = null
        wasPlayed = false
        readAhead.onBook(null)
        mutable.value = asPlayed(PlaybackState(sleep = mutable.value.sleep))
        releaseEngine()
    }

    /**
     * The app was swiped away while nothing is read: the player lets go of everything at once. What the user started (an export, a download, a
     * chapter that is prepared) holds the engine itself and goes on. Main thread.
     */
    internal fun onSwipedAway() {
        withdraw()
        gaveWay.forget()
        wasPlayed = false
        endSession()
        engine.unloadSoon()
    }

    /** A pause after which only the app itself waits for a Play: the player's sentences and the connection that holds the service go, too. Main thread. */
    internal fun endSession() {
        onPausePressed()
        pauseNow()
        player.stop()
        sentenceAudio.rest()
        controllerFuture?.let(MediaController::releaseFuture)
        controllerFuture = null
    }

    /**
     * The model changed (file 11 "Use this"). Nothing is paused for it: the sentence that is heard ends in the old voice, which needs no engine
     * any more, and the next one is made in the new voice. In between it is silent while the model loads.
     */
    fun modelChanged() = onMain {
        scope.launch(Dispatchers.Main) {
            // Not waited for: a sentence that was asked for just now can be having the new model loaded, which takes seconds. Meanwhile the next ones
            // would come in the old voice.
            launch(start = CoroutineStart.UNDISPATCHED) { engine.modelChosen() }
            // It was measured with the old one.
            mutable.update { it.copy(rtf = null) }
            suspendRunCatching { core.call("stop_all_read_ahead") { it.stopAllReadAhead() } }
            useVoice(usableVoice(loader.availableVoices()))
            makeAnew()
        }
    }

    /**
     * What is chosen now counts from the next sentence on, for whichever book is heard and wherever the reading is. A file stays as it is. Who
     * waits for a sentence that is just being made hears it, too: another model can't be loaded before its end, and without it the silence would
     * be longer.
     */
    private fun makeAnew() {
        val current = mutable.value.currentSentenceId ?: return
        if (fromFile()) return
        if (player.playWhenReady || isBegun()) keepPlayingAt(current) else restartAt(current)
    }

    /** Something of the sentence was heard. Without its speech the player doesn't know its length, and makes its position up. */
    private fun isBegun(): Boolean = player.duration != C.TIME_UNSET && player.currentPosition > 0

    // ---- Window and items ---------------------------------------------------------------------------------------

    /** Rebuilds the player's items around the sentence, which starts again. */
    private fun restartAt(sentenceId: Int) {
        setWindowAround(sentenceId, prepare = player.playbackState != Player.STATE_IDLE)
        if (player.playWhenReady) startingUp = true
        publish()
    }

    /**
     * Another voice, another model or another choice of what is read aloud (R3.2, R3.3): the playing item stays, so its sentence goes on without
     * starting again; every other item is new, so the next sentence is made with the new settings.
     */
    private fun keepPlayingAt(sentenceId: Int) {
        val built = order ?: return
        val position = built.positionOf(sentenceId) ?: return
        // Behind its last item the player stays where it is, whatever is added there.
        val goesOnAfterEnd = player.playbackState == Player.STATE_ENDED && !finished
        val isInPlayer = player.playbackState != Player.STATE_IDLE && !goesOnAfterEnd && sentenceIdOf(player.currentMediaItem) == sentenceId
        if (!isInPlayer) return restartAt(sentenceId)
        val index = player.currentMediaItemIndex
        val oldEnd = player.mediaItemCount
        val kept = window.rebuildKeeping(position)
        // The new ones first. The player reads on meanwhile, and at the end of a list it would stop for good.
        player.addMediaItems(items(kept.after))
        player.removeMediaItems(index + 1, oldEnd)
        player.removeMediaItems(0, index)
        player.addMediaItems(0, items(kept.before))
        olderSentence = sentenceId
        sleep.decide()
        publish()
    }

    private fun setWindowAround(sentenceId: Int, prepare: Boolean) {
        val built = order ?: return
        val position = built.positionOf(sentenceId) ?: return
        val index = window.rebuildAround(position)
        olderSentence = null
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
        val labels = PlaceLabels.of(opened, built, sentenceId, mutable.value.pace, pageLabels)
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

    /** Null for an item of another book, too: its numbers mean nothing in this one. */
    private fun sentenceIdOf(item: MediaItem?): Int? = item?.mediaId?.takeIf { it.substringBeforeLast(':') == document?.id }?.substringAfterLast(':')?.toIntOrNull()

    // ---- Player events ------------------------------------------------------------------------------------------

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val id = sentenceIdOf(mediaItem) ?: return
            val built = order ?: return
            val from = mutable.value.currentSentenceId
            mutable.update { it.copy(currentSentenceId = id, readyAheadMs = readyAheadMs()) }
            if (from != null && from != id) when (reason) {
                Player.MEDIA_ITEM_TRANSITION_REASON_AUTO -> {
                    failures.endRow()
                    remember(PlaceChange.Heard, from, id)
                }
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
                Player.STATE_READY -> startingUp = false
                Player.STATE_ENDED -> {
                    val built = order
                    if (built != null && mutable.value.currentSentenceId == built.lastSentenceId) finish()
                }
            }
            publish()
        }

        /** Another app has the sound for good, up to the next Play. The player tells it again after every pause, and only the first time is news. */
        private var isSoundLost = false

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady) isSoundLost = false
            if (!playWhenReady) {
                memory.onSound(false)
                saveNow()
                when (reason) {
                    Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM -> sleepStopped(isSentenceOver = isAtItsEnd())
                    // Both are told in a pause, too.
                    Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> if (!isSoundLost) {
                        isSoundLost = true
                        onPausePressed()
                    }
                    Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> onPausePressed()
                }
            }
            publish()
        }

        /** A phone call begins, or it is over and the player goes on by itself. */
        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
            when (playbackSuppressionReason) {
                Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS -> waits.onSoundAway()
                Player.PLAYBACK_SUPPRESSION_REASON_NONE -> if (player.playWhenReady) stepBackAfterPause() else waits.onSoundBack()
            }
            publish()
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

    /** The end of the book. */
    private fun finish() {
        finished = true
        player.playWhenReady = false
        saveNow()
    }

    private fun onReading(now: Reading) {
        reading = now
        // Before the computer is let go: a sentence that waits for it would ask for the phone's own voice then.
        holdEngineWhileNeeded()
        tellEngine()
        readAhead.onReading(now)
    }

    private fun tellEngine() = engine.onSomebodyThere(ReadAheadGovernor.isSomebodyThere(reading, isAppInFront))

    /** A file needs no voice. */
    private fun holdEngineWhileNeeded() = if (reading == Reading.UnderWay && !fromFile()) holdEngine() else releaseEngine()

    private fun planAgain() {
        val id = document?.id ?: return
        val current = mutable.value.currentSentenceId ?: return
        scope.launch(Dispatchers.IO) { suspendRunCatching { generated.planFrom(id, current) } }
    }

    /** File 09 §3.5. */
    private fun handleError(error: PlaybackException) {
        val failed = error.cause as? SpeechIOException
        if (failed != null && failed.documentId != document?.id) {
            // Of the book before. The player tells it late, and with the list of this one, which it has stopped for it.
            if (player.playWhenReady) player.prepare()
            return
        }
        val current = mutable.value.currentSentenceId
        Log.w(SCOPE, "player error ${error.errorCodeName} ${failed?.error?.name} sentence=$current fromFile=${fromFile()} plays=${player.playWhenReady}")
        val failure = failureOf(error)
        // Nothing of it was heard, but while the player waits for a sentence it makes a position up, and would begin there.
        if (failure != SentenceFailure.SoundOutputFailed) player.seekTo(player.currentMediaItemIndex, 0)
        // Nobody listens, and Play asks for the sentence again.
        if (!player.playWhenReady) return publish()
        when (val answer = failures.answer(current, failure, fromFile())) {
            is PlaybackErrorPolicy.Answer.Try -> cure(answer.cure)
            PlaybackErrorPolicy.Answer.LeaveOut -> leaveOut()
            is PlaybackErrorPolicy.Answer.Stop -> {
                voiceStop = answer.why
                player.playWhenReady = false
            }
            PlaybackErrorPolicy.Answer.VoiceMissing -> {
                voiceMissing = true
                player.playWhenReady = false
            }
            PlaybackErrorPolicy.Answer.AudiobookMissing -> {
                audiobookMissing = true
                player.playWhenReady = false
                mutable.update { it.copy(audiobookMissing = true) }
            }
        }
        publish()
    }

    private fun failureOf(error: PlaybackException): SentenceFailure {
        val cause = error.cause
        return when {
            error.errorCode in SOUND_OUTPUT_ERRORS -> SentenceFailure.SoundOutputFailed
            cause is SpeechIOException -> SentenceFailure.OfCore(cause.error.name)
            else -> SentenceFailure.AudioPlaybackFailed
        }
    }

    private fun cure(cure: PlaybackErrorPolicy.Cure) {
        when (cure) {
            PlaybackErrorPolicy.Cure.TryAgain -> player.prepare()
            PlaybackErrorPolicy.Cure.ReadBookAgain -> {
                isTextOld = true
                startChange()
            }
            PlaybackErrorPolicy.Cure.DefaultVoice -> {
                useVoice(Voices.DEFAULT_VOICE_ID)
                player.prepare()
            }
        }
    }

    /** The reading goes on as if the sentence had been heard to its end. */
    private fun leaveOut() {
        val current = mutable.value.currentSentenceId ?: return
        mutableNotices.tryEmit(PlaybackNotice.SentenceLeftOut)
        val next = order?.stepFrom(current, 1)
        val isTimeToSleep = player.pauseAtEndOfMediaItems
        if (isTimeToSleep) {
            player.playWhenReady = false
            sleepStopped(isSentenceOver = true)
        }
        when {
            next == null -> finish()
            !isTimeToSleep -> {
                goTo(next)
                onMoved(PlaceChange.Heard, current, next)
                player.prepare()
            }
        }
    }

    private fun publish() = mutable.update(::asPlayed)

    /** [state] with what the player says about it. */
    private fun asPlayed(state: PlaybackState): PlaybackState {
        val status = when {
            document == null -> PlaybackStatus.Idle
            voiceMissing -> PlaybackStatus.VoiceMissing
            voiceStop != null -> PlaybackStatus.VoiceFailed
            finished -> PlaybackStatus.Finished
            !player.playWhenReady -> PlaybackStatus.Paused
            player.playbackState == Player.STATE_READY -> PlaybackStatus.Playing
            startingUp || isModelLoading() -> PlaybackStatus.Preparing
            else -> PlaybackStatus.CatchingUp
        }
        val isInterrupted = player.playWhenReady && player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE
        return state.copy(
            status = status,
            readyAheadMs = readyAheadMs(),
            error = if (voiceStop == VoiceStop.NoVoice) ErrorName.SpeechEngineUnavailable else null,
            voiceStop = voiceStop,
            isInterrupted = isInterrupted,
            title = document?.title,
            pageLabel = state.currentSentenceId?.let { order?.sentence(it) }?.let { Pages.printedLabel(pageLabels, it.pageIndex) },
            wasPlayed = wasPlayed,
            isWaiting = waits.isAny,
            onItsWay = opening?.let { OnItsWay(it.documentId, it.plays, it.isBroughtBack) },
        )
    }

    /** Between two sentences, for another model for instance. */
    private fun isModelLoading(): Boolean = !fromFile() && engine.loadedModel() == null

    private fun readyAheadMs(): Long = document?.let { params.readyAheadMs(it.id) } ?: 0

    // ---- Engine, stats, service ---------------------------------------------------------------------------------

    private fun holdEngine() {
        if (engineHeld) return
        engineHeld = true
        engine.acquire()
        statsJob?.cancel()
        statsJob = scope.launch(Dispatchers.Main) {
            while (true) {
                delay(STATS_INTERVAL_MS)
                val pace = speech.pace()
                // Up to its last sentence the core still has the model that was chosen before.
                mutable.update { it.copy(rtf = pace.takeIf { engine.loadedModel() == engine.activeModel() }) }
            }
        }
    }

    private fun releaseEngine() {
        if (!engineHeld) return
        engineHeld = false
        statsJob?.cancel()
        engine.release()
    }

    /**
     * Binds a MediaController, so that the session's service is there while a book is heard: Media3 brings it to the foreground while it plays, and minutes
     * after a pause, when Android has taken its start away, this alone keeps it and its card. Being bound needs no permission from the background.
     */
    private fun holdService() {
        if (controllerFuture != null) return
        controllerFuture = MediaController.Builder(context, SessionToken(context, ComponentName(context, serviceClass))).buildAsync()
    }

    // ---- Sleep timer (file 15) ----------------------------------------------------------------------------------

    private inner class SentenceAtPlayer : SleepingPlayer {
        override val sentenceLeftMs: Long? get() = leftMs(withoutMs = 0)?.coerceAtLeast(0)

        override val wordsLeftMs: Long?
            get() = mutable.value.run { currentSentenceId?.let { leftMs(withoutMs = sentenceAudio.pauseMsAfter(checkNotNull(documentId), it)) } }

        private fun leftMs(withoutMs: Long): Long? =
            if (player.duration == C.TIME_UNSET) null else ((player.duration - withoutMs - player.currentPosition) / player.playbackParameters.speed).toLong()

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

    /** Not so if another sentence was put in when the player had stopped already. */
    private fun isAtItsEnd(): Boolean = player.duration != C.TIME_UNSET && player.currentPosition >= player.duration

    private fun sleepStopped(isSentenceOver: Boolean) {
        if (!sleep.hasStopped()) return
        // Without the timer it would read all night.
        silenceOpening()
        readAhead.onSleepTimerFired()
        if (!isSentenceOver) return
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
        const val NOTICES_KEPT = 8
        val SOUND_OUTPUT_ERRORS = setOf(
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED, PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_INIT_FAILED, PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_WRITE_FAILED,
        )
        val WHITESPACE = Regex("\\s+")
    }
}
