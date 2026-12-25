package app.lectrice.feature.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.BlockKind
import app.lectrice.core.model.BookSearch
import app.lectrice.core.model.BookmarkRepository
import app.lectrice.core.model.Document
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.PageLoader
import app.lectrice.core.model.PageLookActions
import app.lectrice.core.model.PageRepository
import app.lectrice.core.model.Pages
import app.lectrice.core.model.PlaceLabels
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.ComputerHelperRepository
import app.lectrice.core.model.HelperNotice
import app.lectrice.core.model.PrepareScope
import app.lectrice.core.model.PlaybackOrder
import app.lectrice.core.model.PlaybackSpeed
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.Progress
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.SettingsStore
import app.lectrice.core.model.StoredPageLook
import app.lectrice.core.model.SleepRules
import app.lectrice.core.model.SleepTimer
import app.lectrice.core.model.SpeechPace
import app.lectrice.core.model.Toc
import app.lectrice.core.model.UnsavedNotes
import app.lectrice.core.model.VoiceAvailability
import app.lectrice.core.model.VoiceModelRepository
import app.lectrice.core.model.VoiceRepository
import app.lectrice.core.model.VoiceSamplePlayer
import app.lectrice.core.model.VoiceState
import app.lectrice.core.model.suspendRunCatching
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

interface ReaderNavigation {
    fun backToLibrary(message: ReaderMessage? = null)
    fun openModelSetup()
    fun openComputerHelper()
}

/** Opened book + what the player shows about it (files 04, 05, 06, 07, 13). */
class ReaderViewModel(
    private val documentId: String,
    playOnOpen: Boolean,
    private val library: LibraryRepository,
    private val playback: PlaybackController,
    private val settings: SettingsStore,
    private val voices: VoiceRepository,
    private val voiceSamples: VoiceSamplePlayer,
    private val voice: VoiceAvailability,
    private val models: VoiceModelRepository,
    private val navigation: ReaderNavigation,
    private val preparing: PreparePresenter,
    private val audiobook: AudiobookSourcePresenter,
    private val helper: ComputerHelperRepository,
    private val bookmarkRepository: BookmarkRepository,
    bookSearch: BookSearch,
    pageRepository: PageRepository,
    private val unsavedNotes: UnsavedNotes,
    /** On the main thread, and longer than any screen: what was asked for is still done when the reader is left. */
    appScope: CoroutineScope,
    /** Why places can't be saved; null while they can. */
    private val placeProblem: StateFlow<ErrorName?>,
    private val clockMs: () -> Long = System::currentTimeMillis,
    /** Where the book's lookups are built (off the main thread). */
    private val computation: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel(), ReaderActions, PageLookActions by StoredPageLook(settings) {
    private val state = MutableStateFlow(ReaderUiState(playsWhenLoaded = playOnOpen))
    val uiState: StateFlow<ReaderUiState> = state.asStateFlow()

    private var document: Document? = null
    private var order: PlaybackOrder? = null
    private var pageLabels: Map<Int, String> = emptyMap()
    private var chapterStarts: List<Int> = emptyList()
    private val backOffer = BackOffer(playback.state.value.jumps, viewModelScope, onChange = ::publishBack)
    private val bookmarks = BookmarkKeeper(
        documentId,
        bookmarkRepository,
        unsavedNotes,
        appScope,
        onNotice = { notice -> state.update { it.copy(notice = notice) } },
        onProblem = { problem -> state.update { it.copy(message = problem) } },
    )
    private val notes = NoteWriter(
        bookmarks,
        viewModelScope,
        onNotice = { notice -> state.update { it.copy(notice = notice) } },
        onProblem = { problem -> state.update { it.copy(message = problem) } },
        onClosed = playback::goOnAfterNote,
    )
    /** The player holds the book before until this one is loaded: until then nothing that is pressed here may reach it. */
    private val isInPlayer: Boolean get() = playback.state.value.documentId == documentId
    private val finder = BookFinder(documentId, bookSearch, viewModelScope)
    private val pages = PageLoader(pageRepository, documentId, viewModelScope)

    init {
        viewModelScope.launch { open() }
        viewModelScope.launch { voiceSamples.state.collect { sample -> state.update { it.copy(voiceSample = sample) } } }
        viewModelScope.launch {
            settings.settings.collect { s -> state.update { it.copy(textSize = s.textSize, look = s.look, isScreenKeptOn = s.keepScreenOn, pillHintSeen = s.pillHintSeen, listenHintSeen = s.listenHintSeen) } }
        }
        viewModelScope.launch {
            voice.state.collect { v -> state.update { it.copy(voiceMissing = v == VoiceState.NotInstalled || v is VoiceState.Downloading) } }
        }
        viewModelScope.launch {
            models.statuses.collect { statuses -> state.update { it.copy(voiceModel = statuses.firstOrNull { status -> status.inUse }?.model?.title) } }
        }
    }

    private suspend fun open() {
        try {
            if (library.overview(documentId).isOutdated) state.update { it.copy(content = ReaderContent.Recleaning) }
            val opened = library.getDocument(documentId, markOpened = true)
            val readAloud = settings.settings.value.readAloud
            val ids = library.playbackOrder(documentId, readAloud)
            val prepared = withContext(computation) {
                val labels = Pages.labelLookup(opened.pages)
                Prepared(PlaybackOrder(ids, opened), labels, ReaderModel.blocks(opened, labels), Toc.chapterNodeIndexes(opened.toc).map { opened.toc[it].sentenceId })
            }
            document = opened
            order = prepared.order
            pageLabels = prepared.labels
            chapterStarts = prepared.chapterStarts
            val start = prepared.order.startingSentenceId(opened.lastSentenceId)
            state.update { it.copy(content = ReaderContent.Ready(opened.title, prepared.blocks, ReaderModel.outline(opened, prepared.labels, start), opened.pageCount, prepared.labels)) }
            // It plays, if that is still wanted, as soon as the player says that it has the book ([onPlayback]).
            if (!isInPlayer) playback.open(opened, start, play = false)
            loadVoices()
            observePlayback()
            viewModelScope.launch { bookmarks.kept.collect(::publishBookmarks) }
            viewModelScope.launch { combine(notes.shown, bookmarks.kept) { shown, kept -> shown to kept }.collect { (shown, kept) -> publishNote(shown, kept) } }
            viewModelScope.launch { bookmarks.changes.drop(1).collect { finder.refresh() } }
            notes.saveEarlier()
            viewModelScope.launch { finder.found.collectLatest(::publishFound) }
            viewModelScope.launch { pages.view.collect { page -> state.update { it.copy(page = page) } } }
            publishPrepare()
        } catch (error: LectriceError) {
            when (error.name) {
                ErrorName.DocumentNotFound -> navigation.backToLibrary(ReaderMessage.BookGone)
                // The library is where its PDF is added again.
                ErrorName.DocumentDamaged -> navigation.backToLibrary(ReaderMessage.BookDamaged)
                else -> state.update { it.copy(content = ReaderContent.Failed(error.name), playsWhenLoaded = false) }
            }
        }
    }

    private class Prepared(val order: PlaybackOrder, val labels: Map<Int, String>, val blocks: List<ReaderBlock>, val chapterStarts: List<Int>)

    private suspend fun loadVoices() {
        val list = suspendRunCatching { voices.listVoices() }.getOrDefault(emptyList())
        state.update { it.copy(voices = list) }
    }

    private fun observePlayback() {
        viewModelScope.launch {
            combine(playback.state, voice.state) { playing, voiceState -> playing to voiceState }
                .distinctUntilChanged()
                .collect { (playing, voiceState) -> onPlayback(playing, voiceState) }
        }
        viewModelScope.launch {
            preparing.states.collect { publishPrepare() }
        }
        viewModelScope.launch {
            placeProblem.collect { problem -> if (problem != null) state.update { it.copy(message = ReaderMessage.PlaceNotSaved(problem)) } }
        }
        viewModelScope.launch {
            combine(helper.state, playback.state) { h, p -> h to p }.distinctUntilChanged().collect { (h, p) ->
                state.update { it.copy(helper = HelperLines.of(h, p)) }
            }
        }
        viewModelScope.launch { helper.state.map { it.link.makesAudio to it.active?.shownName }.distinctUntilChanged().collect { publishPrepare() } }
        viewModelScope.launch { helper.notices.collect { if (it == HelperNotice.ComputerLost) state.update { s -> s.copy(message = ReaderMessage.ComputerLost) } } }
        viewModelScope.launch {
            audiobook.links.map { it[documentId] }.distinctUntilChanged().collect { onPlayback(playback.state.value, voice.state.value) }
        }
        viewModelScope.launch {
            playback.state.map { it.source }.distinctUntilChanged().collect { publishPrepare() }
        }
        viewModelScope.launch {
            playback.state.map { it.readAloud }.distinctUntilChanged().collect { readAloud ->
                val opened = document ?: return@collect
                val ids = suspendRunCatching { library.playbackOrder(documentId, readAloud) }.getOrNull() ?: return@collect
                order = withContext(computation) { PlaybackOrder(ids, opened) }
                onPlayback(playback.state.value, voice.state.value)
            }
        }
    }

    private fun onPlayback(playing: PlaybackState, voiceState: VoiceState) {
        val opened = document ?: return
        val currentOrder = order ?: return
        if (playing.documentId != documentId) return
        if (state.value.playsWhenLoaded) {
            state.update { it.copy(playsWhenLoaded = false) }
            orSayAudiobookMissing(playback::play)
        }
        val sentenceId = playing.currentSentenceId ?: return
        val rate = playing.speed.rate
        val labels = PlaceLabels.of(opened, currentOrder, sentenceId, rate, pageLabels)
        val blockIndex = currentOrder.blockIndexOf(sentenceId)
        val bookPercent = Progress.percentRead(sentenceId, opened.sentenceIdEnd) ?: 0
        val hasToc = opened.toc.isNotEmpty()
        val sleepShort = sleepShort(playing.sleep)
        val skipped = playing.skippedCount > lastSkipped
        lastSkipped = playing.skippedCount
        val player = PlayerInfo(
            status = playing.status,
            error = playing.error,
            isPlaying = playing.isPlaying,
            isInterrupted = playing.isInterrupted,
            location = labels.pillLocation(hasToc),
            locationSpoken = spokenLocation(labels, hasToc),
            speed = playing.speed,
            sleep = playing.sleep,
            sleepShort = sleepShort,
            sleepSummary = sleepSummary(playing.sleep),
            bookPercent = bookPercent,
            bookTimeLeft = Progress.formatTimeLeft(currentOrder.secondsLeft(sentenceId, rate)),
            bookFraction = fraction(sentenceId, opened),
            bufferedFraction = bufferedFraction(playing, opened, currentOrder),
            chapterTicks = chapterStarts.takeIf { it.size <= MAX_TICKS }.orEmpty().map { fraction(it, opened) },
            sliderCaption = listOfNotNull(labels.chapter?.number?.let { "Ch. $it" }, "$bookPercent %").joinToString(" · "),
            chapterLineTitle = labels.chapterLineTitle(),
            chapterLineDetail = labels.chapterLineDetail(),
            hasToc = hasToc,
            canPreviousSection = hasToc && Toc.previousSectionStart(opened.toc, sentenceId, currentOrder::resolvePlayable) != null,
            canNextSection = hasToc && Toc.nextSectionStart(opened.toc, sentenceId) != null,
            voice = state.value.voices.firstOrNull { it.id == playing.voiceId },
            readAloud = playing.readAloud,
            audiobook = audiobook.ui(playing, state.value.voices),
        )
        backOffer.onJumps(playing.jumps)
        publishBack()
        state.update {
            it.copy(
                currentSentenceId = sentenceId,
                currentBlockIndex = blockIndex,
                currentPage = currentOrder.sentence(sentenceId)?.pageIndex,
                player = player,
                listen = listenInfo(opened, currentOrder, sentenceId, labels, bookPercent, rate),
                banner = banner(it.banner, playing, voiceState),
                message = if (skipped) ReaderMessage.SentenceSkipped(ErrorName.SpeechSynthesisFailed) else it.message,
                content = (it.content as? ReaderContent.Ready)?.let { ready -> ready.copy(outline = ReaderModel.outline(opened, pageLabels, sentenceId)) } ?: it.content,
            )
        }
    }

    private fun publishBack() {
        val target = playback.state.value.jumps.backTo?.let { order?.resolvePlayable(it) }
        val page = target?.let { order?.sentence(it)?.pageIndex }
        state.update { it.copy(back = page?.let { index -> BackUi(Pages.printedLabel(pageLabels, index), backOffer.isOpen) }) }
    }

    private fun publishBookmarks(kept: BookmarkKeeper.Kept) {
        val opened = document ?: return
        val currentOrder = order ?: return
        state.update { it.copy(bookmarks = ReaderModel.bookmarks(opened, currentOrder, pageLabels, kept), marks = ReaderModel.marks(currentOrder, kept.items)) }
    }

    private fun publishNote(shown: NoteWriter.Shown, kept: BookmarkKeeper.Kept) {
        val opened = document ?: return
        val currentOrder = order ?: return
        state.update { it.copy(note = shown.sheet?.let { sheet -> ReaderModel.note(opened, currentOrder, pageLabels, sheet, kept, bookmarkRepository.maxNoteChars) }, bookmarkMessage = shown.message) }
    }

    /** The chapters the words in the field are in, with those words. */
    private var foundChapters: Pair<String, List<FoundRow>> = "" to emptyList()

    /** A book can have tens of thousands of titles, so they are looked through off the main thread, and once for each query. */
    private suspend fun publishFound(found: BookFinder.Found) {
        val opened = document ?: return
        if (foundChapters.first != found.foldedQuery) {
            foundChapters = found.foldedQuery to withContext(computation) { ReaderModel.chapters(opened, pageLabels, found.foldedQuery) }
        }
        val find = FindUi(
            query = found.query,
            foldedQuery = found.foldedQuery,
            chapters = foundChapters.second,
            notes = found.page?.notes.orEmpty().map { ReaderModel.place(it, pageLabels) },
            places = found.page?.items.orEmpty().map { ReaderModel.place(it, pageLabels) },
            total = found.page?.total,
            isCountCut = found.page?.isCountCut == true,
            isSearching = found.isSearching,
            isFailed = found.isFailed,
        )
        state.update { it.copy(find = find) }
    }

    private var lastSkipped = 0

    private fun banner(current: ReaderBanner?, playing: PlaybackState, voiceState: VoiceState): ReaderBanner? {
        if (playing.isAudiobookMissing()) return ReaderBanner.AudiobookMissing
        if (voiceState is VoiceState.Failed) return ReaderBanner.VoiceFailed(voiceState.lowMemory)
        if (playing.status == PlaybackStatus.VoiceFailed) return ReaderBanner.VoiceFailed()
        if (helper.state.value.link.makesAudio) return null
        if (current is ReaderBanner.SlowPhone) return current
        val rtf = playing.rtf ?: return null
        val slow = playing.status == PlaybackStatus.CatchingUp && !SpeechPace.keepsUp(rtf, playing.speed) && !settings.isSlowTipShown(documentId)
        if (!slow) return null
        val best = PlaybackSpeed.ALL.lastOrNull { rtf * it.rate <= SMOOTH_LIMIT }
        return ReaderBanner.SlowPhone(playing.speed, best, canPrepare = true)
    }

    private fun publishPrepare() {
        state.update { it.copy(prepare = preparing.info(playback.state.value.source)) }
    }

    override fun prepare(scope: PrepareScope) {
        val opened = document ?: return
        val currentOrder = order ?: return
        if (preparing.prepare(opened, currentOrder, playback.state.value, scope)) state.update { it.copy(message = ReaderMessage.PrepareQueued) }
    }

    override fun cancelPrepare() = preparing.cancel()

    override fun setAudioSource(source: AudioSource) {
        audiobook.setSource(source)?.let { message -> state.update { it.copy(message = message) } }
    }

    override fun linkAudiobook(uri: String) {
        viewModelScope.launch { audiobook.link(uri)?.let { message -> state.update { it.copy(message = message) } } }
    }

    override fun removeAudiobookLink() {
        viewModelScope.launch { audiobook.unlink() }
    }

    private fun listenInfo(opened: Document, currentOrder: PlaybackOrder, sentenceId: Int, labels: PlaceLabels, bookPercent: Int, rate: Float): ListenInfo {
        val blockIndex = currentOrder.blockIndexOf(sentenceId)
        val block = blockIndex?.let(opened.blocks::get)
        val location = Toc.location(opened.toc, sentenceId)
        val chapterStart = location?.let { opened.toc[it.chapterIndex].sentenceId }
        val chapterEnd = location?.let { Toc.entryEndSentenceId(opened.toc, it.chapterIndex) } ?: opened.sentenceIdEnd
        val sectionTicks = if (chapterStart != null) {
            opened.toc.filter { it.sentenceId in (chapterStart + 1) until chapterEnd }.map { (it.sentenceId - chapterStart).toFloat() / (chapterEnd - chapterStart).coerceAtLeast(1) }
        } else {
            emptyList()
        }
        val left = if (location != null) currentOrder.secondsBetween(sentenceId, Toc.entryEndSentenceId(opened.toc, location.chapterIndex), rate) else currentOrder.secondsLeft(sentenceId, rate)
        return ListenInfo(
            bookTitle = opened.title,
            title = labels.listenTitle(),
            previous = currentOrder.stepFrom(sentenceId, -1)?.let { currentOrder.sentence(it)?.text },
            current = currentOrder.sentence(sentenceId)?.text.orEmpty(),
            next = currentOrder.stepFrom(sentenceId, 1)?.let { currentOrder.sentence(it)?.text },
            currentBlockKind = block?.kind ?: BlockKind.Paragraph,
            currentBoxText = block?.takeIf { it.kind == BlockKind.Code || it.kind == BlockKind.Table }?.let { it.text ?: it.sentences.joinToString(" ") { s -> s.text } },
            progress = labels.listenProgress(bookPercent),
            timeLeft = Progress.formatTimeLeft(left),
            chapterFraction = (labels.chapterPercent ?: bookPercent) / PERCENT,
            sectionTicks = sectionTicks,
        )
    }

    private fun fraction(sentenceId: Int, opened: Document): Float = sentenceId.toFloat() / (opened.sentenceIdEnd - 1).coerceAtLeast(1)

    private fun bufferedFraction(playing: PlaybackState, opened: Document, currentOrder: PlaybackOrder): Float {
        val sentenceId = playing.currentSentenceId ?: return 0f
        if (playing.readyAheadMs <= 0) return 0f
        var seconds = playing.readyAheadMs / MS_PER_SECOND.toDouble()
        var cursor = sentenceId
        while (seconds > 0) {
            val next = currentOrder.stepFrom(cursor, 1) ?: break
            seconds -= (currentOrder.sentence(next)?.text?.length ?: 0) / Progress.CHARS_PER_SECOND
            cursor = next
        }
        return fraction(cursor, opened) - fraction(sentenceId, opened)
    }

    private fun spokenLocation(labels: PlaceLabels, hasToc: Boolean): String {
        val chapter = labels.chapter
        val place = when {
            chapter?.number != null -> "Chapter ${chapter.number}, page ${labels.pageLabel}"
            chapter != null -> "${chapter.name}, page ${labels.pageLabel}"
            hasToc -> "Page ${labels.pageLabel}"
            else -> "Page ${labels.pageLabel} of ${labels.pageCount}"
        }
        return "$place. Open the Listen view"
    }

    private fun sleepShort(timer: SleepTimer): String? = when (timer) {
        SleepTimer.Off -> null
        SleepTimer.EndOfChapter -> "End of chapter"
        is SleepTimer.Minutes -> "${SleepRules.minutesLeft(timer)} min"
    }

    private fun sleepSummary(timer: SleepTimer): String = when (timer) {
        SleepTimer.Off -> "Off"
        SleepTimer.EndOfChapter -> "End of chapter"
        is SleepTimer.Minutes -> "Stops at " + TIME.format(Instant.ofEpochMilli(clockMs() + timer.remainingMs).atZone(ZoneId.systemDefault()))
    }

    override fun playPause() {
        val waits = state.value.playsWhenLoaded
        if (isInPlayer && !waits) return orSayAudiobookMissing(playback::togglePlayPause)
        state.update { it.copy(playsWhenLoaded = !waits && it.content !is ReaderContent.Failed) }
    }

    override fun next() {
        if (isInPlayer) playback.next()
    }

    override fun previous() {
        if (isInPlayer) playback.previous()
    }

    override fun nextSection() {
        val opened = document ?: return
        val current = playback.state.value.currentSentenceId ?: return
        val start = Toc.nextSectionStart(opened.toc, current) ?: return
        jump(order?.resolvePlayable(start) ?: start)
    }

    override fun previousSection() {
        val opened = document ?: return
        val currentOrder = order ?: return
        val current = playback.state.value.currentSentenceId ?: return
        Toc.previousSectionStart(opened.toc, current, currentOrder::resolvePlayable)?.let(::jump)
    }

    override fun jumpToSentence(sentenceId: Int) = jump(order?.resolvePlayable(sentenceId) ?: sentenceId)

    override fun playFrom(sentenceId: Int) {
        if (!isInPlayer) return
        jumpToSentence(sentenceId)
        orSayAudiobookMissing(playback::play)
    }

    private fun orSayAudiobookMissing(play: () -> Unit) {
        if (playback.state.value.isAudiobookMissing()) state.update { it.copy(message = ReaderMessage.AudiobookMissing) } else play()
    }

    private fun PlaybackState.isAudiobookMissing(): Boolean = documentId == this@ReaderViewModel.documentId && source == AudioSource.Audiobook && audiobookMissing

    override fun pressBookmark(sentenceId: Int?) {
        (sentenceId ?: state.value.currentSentenceId)?.let(notes::press)
    }

    override fun removeBookmark(sentenceId: Int) = notes.remove(sentenceId)

    override fun deleteBookmark(sentenceId: Int) = bookmarks.removeInList(sentenceId)

    override fun undoDeleteBookmark() = notes.undoInList()

    override fun noticeSpoken() = state.update { it.copy(notice = null) }

    override fun addNote() = notes.addNote()

    override fun undoBookmark() = notes.undo()

    override fun holdBookmarkMessage(isHeld: Boolean) = notes.holdMessage(isHeld)

    override fun openNote(sentenceId: Int) = notes.open(sentenceId)

    override fun editNote() = notes.edit()

    override fun writingNote() = playback.waitForNote()

    override fun writeNote(text: String) = notes.write(text)

    override fun closeNote() = notes.close()

    override fun removeNotedBookmark() = notes.removeOpen()

    override fun noteOutOfSight() {
        if (!notes.isOpen) return
        notes.saveNow()
        playback.noteOutOfSight()
    }

    override fun noteInSight() = playback.noteInSight()

    override fun keptNote(): NoteDraft? = notes.kept()

    override fun restoreNote(kept: NoteDraft) = notes.restore(kept)

    override fun onCleared() {
        if (notes.isOpen) playback.forgetNote()
        notes.leave()?.let(unsavedNotes::watch)
        bookmarks.close()
    }

    override fun find(query: String) = finder.find(query)

    override fun retryFind() = finder.retry()

    override fun loadMoreFound() = finder.loadMore()

    override fun goToPlace(sentenceId: Int) {
        val currentOrder = order ?: return
        if (!isInPlayer) return
        val blockIndex = currentOrder.blockIndexOf(sentenceId)
        if (currentOrder.contains(sentenceId) || blockIndex == null) return jumpToSentence(sentenceId)
        currentOrder.resolvePlayable(sentenceId)?.let(playback::jumpTo)
        state.update { it.copy(lookAt = LookAt(blockIndex, sentenceId)) }
    }

    override fun showPage(pageIndex: Int) = pages.show(pageIndex)

    override fun sharpenPage() = pages.sharpen()

    override fun closePage() = pages.close()

    override fun looked() = state.update { it.copy(lookAt = null) }

    override fun goBack() {
        if (!isInPlayer) return
        playback.goBack()
        follow()
    }

    override fun holdBackOffer(isHeld: Boolean) = backOffer.hold(isHeld)

    override suspend fun figureBytes(imageId: String): ByteArray? = suspendRunCatching { library.figureImage(documentId, imageId) }.getOrNull()

    override fun tapBlock(blockIndex: Int) {
        val currentOrder = order ?: return
        currentOrder.firstPlayableFromBlock(blockIndex)?.let(::jump)
    }

    private fun jump(sentenceId: Int) {
        if (!isInPlayer) return
        playback.jumpTo(sentenceId)
        follow()
    }

    private fun follow() = state.update { it.copy(followRequest = it.followRequest + 1) }

    override fun seekTo(fraction: Float) {
        val target = seekTarget(fraction) ?: return
        jump(target)
    }

    override fun seekLabel(fraction: Float): String {
        val opened = document ?: return ""
        val target = seekTarget(fraction) ?: return ""
        val labels = PlaceLabels.of(opened, order, target, 1f, pageLabels)
        return listOfNotNull("p. ${labels.pageLabel}", labels.chapter?.number?.let { "Ch. $it" }).joinToString(" · ")
    }

    private fun seekTarget(fraction: Float): Int? {
        val opened = document ?: return null
        val id = (fraction.coerceIn(0f, 1f) * (opened.sentenceIdEnd - 1)).roundToInt()
        return order?.resolvePlayable(id)
    }

    override fun setSpeed(speed: PlaybackSpeed) = playback.setSpeed(speed)

    override fun setVoice(voiceId: String) = playback.setVoice(voiceId)

    override fun playVoiceSample(voiceId: String) = voiceSamples.play(voiceId)

    override fun stopVoiceSample() = voiceSamples.stop()

    override fun setReadSkipped(readSkipped: Boolean) = setReadAloud { it.copy(skippedBlocks = readSkipped) }

    override fun setReadFootnotes(readFootnotes: Boolean) = setReadAloud { it.copy(footnotes = readFootnotes) }

    private fun setReadAloud(change: (ReadAloud) -> ReadAloud) {
        val readAloud = change(settings.settings.value.readAloud)
        settings.update { it.copy(readAloud = readAloud) }
        playback.setReadAloud(readAloud)
        follow()
    }

    override fun setSleep(timer: SleepTimer) = playback.setSleepTimer(timer)

    override fun pillHintDone() = settings.update { it.copy(pillHintSeen = true) }

    override fun listenHintDone() = settings.update { it.copy(listenHintSeen = true) }

    override fun bannerAction() {
        when (val banner = state.value.banner) {
            is ReaderBanner.VoiceFailed -> voice.retry()
            ReaderBanner.AudiobookMissing -> setAudioSource(AudioSource.Generated)
            is ReaderBanner.SlowPhone -> {
                banner.best?.let(playback::setSpeed)
                settings.setSlowTipShown(documentId)
                state.update { it.copy(banner = null) }
            }
            null -> Unit
        }
    }

    override fun dismissBanner() {
        if (state.value.banner is ReaderBanner.SlowPhone) settings.setSlowTipShown(documentId)
        state.update { it.copy(banner = null) }
    }

    override fun messageShown() = state.update { it.copy(message = null) }

    override fun openLibrary() = navigation.backToLibrary()

    override fun openModelSetup() = navigation.openModelSetup()

    override fun openComputerHelper() = navigation.openComputerHelper()

    private companion object {
        const val MAX_TICKS = 60
        const val SMOOTH_LIMIT = 0.9f
        const val PERCENT = 100f
        const val MS_PER_SECOND = 1000L
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    }
}
