package app.lectrice.feature.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.BlockKind
import app.lectrice.core.model.BookProgress
import app.lectrice.core.model.BookSearch
import app.lectrice.core.model.BookmarkRepository
import app.lectrice.core.model.Document
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.ListeningPace
import app.lectrice.core.model.PageLoader
import app.lectrice.core.model.PageLookActions
import app.lectrice.core.model.PageRepository
import app.lectrice.core.model.Pages
import app.lectrice.core.model.PlaceLabels
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.ComputerHelperRepository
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
import app.lectrice.core.model.VoiceStop
import app.lectrice.core.model.suspendRunCatching
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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

/** Opened book + what the player shows about it while it is the heard one (files 04, 05, 06, 07, 13). */
class ReaderViewModel(
    private val documentId: String,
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
    private val clockMs: () -> Long = System::currentTimeMillis,
    /** Where the book's lookups are built (off the main thread). */
    private val computation: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel(), ReaderActions, PageLookActions by StoredPageLook(settings) {
    private val state = MutableStateFlow(ReaderUiState())
    val uiState: StateFlow<ReaderUiState> = state.asStateFlow()

    private var document: Document? = null
    private var order: PlaybackOrder? = null
    private var pageLabels: Map<Int, String> = emptyMap()
    private var chapterStarts: List<Int> = emptyList()

    /** The player has said which book is heard ([Stand.Undecided] is over). */
    private var isDecided = false
    private val stand: Stand get() = standIn(playback.state.value)

    /** The view can be anywhere: the voice was in another book. */
    private var isViewElsewhere = false

    /** How often [refresh] was called. */
    private val refreshes = MutableStateFlow(0)

    private val backOffer = BackOffer(playback.state.value.jumps, viewModelScope, onChange = { state.update { it.copy(back = back()) } })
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
    private val finder = BookFinder(documentId, bookSearch, viewModelScope)

    /** The chapters the words in the field are in, with those words. */
    private var foundChapters: Pair<String, List<FoundRow>> = "" to emptyList()
    private val pages = PageLoader(pageRepository, documentId, viewModelScope)

    /** The player waits for it, too, and gives the book up if it doesn't come: it can't be read, or its reader was left. */
    private var text: Deferred<OpenedText> = viewModelScope.async { readText() }

    /** The player is given a new text, and the page still shows the old one: where the reading is means nothing to it. */
    private var isTextChanging = false

    /** Ends when the text stands there, or can't. */
    private var opening: Job = viewModelScope.launch { openBook() }

    init {
        // What is told is only the sign to look again: by now it can be another book that is heard.
        viewModelScope.launch { combine(playback.state, voice.state, helper.state, refreshes) { _, _, _, _ -> }.collect { showPlayback() } }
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

    /**
     * Somebody came to this book. It isn't called for a screen that is only back after the app's process was ended: the book that was heard
     * before that would give way to it.
     */
    fun open(wish: ReaderWish) {
        // At once, so that the player knows of the wish while the text still loads.
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            playback.look(documentId, ::awaitText)
            isDecided = true
            refresh()
        }
        if (wish == ReaderWish.Listen) listen()
        if (stand == Stand.Heard) {
            follow()
            state.update { it.copy(bannerRequest = it.bannerRequest + 1) }
        }
        // Before anything is drawn.
        refresh()
    }

    /** [isNew]: it was made anew just now, so sentences can have other numbers than they had. */
    private class OpenedText(val document: Document, val isNew: Boolean)

    private suspend fun readText(): OpenedText {
        val isOutdated = library.overview(documentId).isOutdated
        if (isOutdated) state.update { it.copy(content = ReaderContent.Recleaning) }
        return OpenedText(library.getDocument(documentId, markOpened = true), isNew = isOutdated)
    }

    private suspend fun awaitText(): Document = text.await().document

    private suspend fun openBook() {
        try {
            val read = text.await()
            // Before anything can be pressed here: the page and the player have to mean the same sentence by a number.
            if (read.isNew) playback.readAgain(documentId)
            show(prepareText(read.document))
            loadVoices()
            observeBook()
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
                else -> state.update { it.copy(content = ReaderContent.Failed(error.name)) }
            }
        }
    }

    private class Prepared(val document: Document, val readAloud: ReadAloud, val order: PlaybackOrder, val labels: Map<Int, String>, val blocks: List<ReaderBlock>, val chapterStarts: List<Int>)

    private suspend fun prepareText(opened: Document): Prepared {
        val readAloud = readAloudWhile(playback.state.value, settings.settings.value.readAloud)
        val ids = library.playbackOrder(documentId, readAloud)
        return withContext(computation) {
            val labels = Pages.labelLookup(opened.pages)
            Prepared(opened, readAloud, PlaybackOrder(ids, opened), labels, ReaderModel.blocks(opened, labels), Toc.chapterNodeIndexes(opened.toc).map { opened.toc[it].sentenceId })
        }
    }

    private fun show(prepared: Prepared) {
        val opened = prepared.document
        document = opened
        order = prepared.order
        pageLabels = prepared.labels
        chapterStarts = prepared.chapterStarts
        val start = prepared.order.startingSentenceId(opened.lastSentenceId)
        state.update {
            it.copy(
                content = ReaderContent.Ready(opened.title, prepared.blocks, ReaderModel.outline(opened, prepared.labels, start), opened.pageCount, prepared.labels),
                startAt = start?.let { sentenceId -> prepared.order.viewOf(sentenceId) },
                lookAt = null,
                readAloud = prepared.readAloud,
            )
        }
        // The heard book comes with its sentence.
        refresh()
    }

    /**
     * Its PDF was added again, which can repair the book or clean it anew. A new text is shown at the place that the core has moved, together with the
     * player's. The bookmarks and an open note go along to their sentences.
     */
    suspend fun readTextAgain() {
        opening.join()
        val shown = document
        if (shown == null) {
            playback.readAgain(documentId)
            // Unless "Try again" was pressed meanwhile.
            if (state.value.content is ReaderContent.Failed) openAgain()
            return
        }
        val now = suspendRunCatching { library.getDocument(documentId, markOpened = false) }.getOrDefault(shown)
        val isSame = withContext(computation) { now.copy(lastSentenceId = shown.lastSentenceId, listenedAtMs = shown.listenedAtMs) == shown }
        if (isSame) {
            playback.readAgain(documentId)
            bookmarks.readAgain()
            return
        }
        text = CompletableDeferred(OpenedText(now, isNew = false))
        isTextChanging = true
        // Both at once: until the player has the new text, it writes the place with numbers of the old one.
        val prepared = coroutineScope {
            val page = async { suspendRunCatching { prepareText(now) }.getOrNull() }
            playback.readAgain(documentId)
            page.await()
        }
        isTextChanging = false
        show(prepared ?: return refresh())
        // What was chosen meanwhile.
        orderAgain(readAloudWhile(playback.state.value, settings.settings.value.readAloud))
        notes.followText { sentenceId -> ReaderModel.sameSentence(shown, now, sentenceId) }
        publishBookmarks(bookmarks.kept.value)
        publishNote(notes.shown.value, bookmarks.kept.value)
        foundChapters = "" to emptyList()
        finder.refresh()
        publishFound(finder.found.value)
    }

    /** A restored backup can have given the book another name. The player is told as well: it can have got the old one with the text. */
    fun readNameAgain() {
        viewModelScope.launch {
            opening.join()
            val title = suspendRunCatching { library.overview(documentId) }.getOrNull()?.summary?.title
            val shown = document
            if (title == null || shown == null || title == shown.title) return@launch
            document = shown.copy(title = title)
            val read = text.await()
            text = CompletableDeferred(OpenedText(read.document.copy(title = title), read.isNew))
            state.update { it.copy(content = (it.content as? ReaderContent.Ready)?.copy(title = title) ?: it.content) }
            playback.retitle(documentId, title)
            refresh()
        }
    }

    /** The player gave the book up when its text didn't come, so it is asked again, too. No voice starts by that. */
    override fun tryAgain() {
        if (state.value.content !is ReaderContent.Failed) return
        openAgain()
        open(ReaderWish.Look)
    }

    /** It couldn't be read until now. */
    private fun openAgain() {
        state.update { it.copy(content = ReaderContent.Loading) }
        text = viewModelScope.async { readText() }
        opening = viewModelScope.launch { openBook() }
    }

    private fun standIn(playing: PlaybackState): Stand = playing.standOf(documentId, isDecided)

    private suspend fun loadVoices() {
        val list = suspendRunCatching { voices.listVoices() }.getOrDefault(emptyList())
        state.update { it.copy(voices = list) }
    }

    private fun observeBook() {
        viewModelScope.launch {
            preparing.states.collect { publishPrepare() }
        }
        viewModelScope.launch { helper.state.map { it.link.makesAudio to it.active?.shownName }.distinctUntilChanged().collect { publishPrepare() } }
        viewModelScope.launch {
            audiobook.links.map { it[documentId] }.distinctUntilChanged().collect { refresh() }
        }
        viewModelScope.launch {
            playback.state.map { standIn(it) to it.source }.distinctUntilChanged().collect { publishPrepare() }
        }
        viewModelScope.launch {
            combine(playback.state, settings.settings) { playing, chosen -> readAloudWhile(playing, chosen.readAloud) }.distinctUntilChanged().collect(::orderAgain)
        }
    }

    /** The heard book is in the order that the player has, which can be an audiobook's. */
    private fun readAloudWhile(playing: PlaybackState, chosen: ReadAloud): ReadAloud = if (standIn(playing) == Stand.Heard) playing.readAloud else chosen

    private suspend fun orderAgain(readAloud: ReadAloud) {
        val opened = document ?: return
        if (readAloud == state.value.readAloud) return
        val ids = suspendRunCatching { library.playbackOrder(documentId, readAloud) }.getOrNull() ?: return
        val inOrder = withContext(computation) { PlaybackOrder(ids, opened) }
        // Another text came meanwhile. Another name doesn't matter here.
        if (document?.blocks !== opened.blocks) return
        order = inOrder
        state.update { it.copy(readAloud = readAloud) }
        refresh()
    }

    /** At once, and again in a moment: by then the player can be back at the state that it told last, and it doesn't tell that twice. */
    private fun refresh() {
        showPlayback()
        refreshes.update { it + 1 }
    }

    private fun showPlayback() {
        if (isTextChanging) return
        val playing = playback.state.value
        if (playing.documentId != null) isDecided = true
        val now = stand
        val playsWhenLoaded = playing.isAboutToPlay(documentId) || (now == Stand.Heard && playing.isPlaying && document == null)
        state.update { (if (now == Stand.Heard) it else it.withoutVoice()).copy(stand = now, playsWhenLoaded = playsWhenLoaded) }
        when (now) {
            Stand.Heard -> showHeard(playing)
            Stand.OnlyShown -> if (document != null) isViewElsewhere = true
            Stand.Undecided -> Unit
        }
    }

    private fun showHeard(playing: PlaybackState) {
        val opened = document ?: return
        val currentOrder = order ?: return
        val sentenceId = playing.currentSentenceId ?: return
        val labels = PlaceLabels.of(opened, currentOrder, sentenceId, playing.pace, pageLabels)
        val blockIndex = currentOrder.blockIndexOf(sentenceId)
        val bookPercent = BookProgress.of(playing, opened.sentenceIdEnd, isLast = currentOrder.isFinishedAt(sentenceId)).percent
        val hasToc = opened.toc.isNotEmpty()
        val sleepShort = sleepShort(playing.sleep)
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
            bookTimeLeft = Progress.formatTimeLeft(currentOrder.secondsLeft(sentenceId, playing.pace)),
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
        val comesFromElsewhere = isViewElsewhere
        isViewElsewhere = false
        state.update {
            it.copy(
                startAt = currentOrder.viewOf(sentenceId) ?: it.startAt,
                followRequest = if (comesFromElsewhere) it.followRequest + 1 else it.followRequest,
                currentSentenceId = sentenceId,
                currentBlockIndex = blockIndex,
                currentPage = currentOrder.sentence(sentenceId)?.pageIndex,
                back = back(),
                player = player,
                listen = listenInfo(opened, currentOrder, sentenceId, labels, bookPercent, playing.pace),
                helper = HelperLines.of(helper.state.value, playing),
                banner = banner(it.banner, playing, voice.state.value),
                content = (it.content as? ReaderContent.Ready)?.let { ready -> ready.copy(outline = ReaderModel.outline(opened, pageLabels, sentenceId)) } ?: it.content,
            )
        }
    }

    /** Nothing that belongs to the heard book is left of it. The page stays where it is. */
    private fun ReaderUiState.withoutVoice(): ReaderUiState =
        copy(currentSentenceId = null, currentBlockIndex = null, currentPage = null, back = null, player = null, listen = null, banner = null, helper = null)

    private fun PlaybackOrder.viewOf(sentenceId: Int): LookAt? = blockIndexOf(sentenceId)?.let { LookAt(it, sentenceId) }

    private fun back(): BackUi? {
        if (stand != Stand.Heard) return null
        val target = playback.state.value.jumps.backTo?.let { order?.resolvePlayable(it) }
        val page = target?.let { order?.sentence(it)?.pageIndex }
        return page?.let { BackUi(Pages.printedLabel(pageLabels, it), backOffer.isOpen) }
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

    private fun banner(current: ReaderBanner?, playing: PlaybackState, voiceState: VoiceState): ReaderBanner? {
        if (playing.isFileGone) return ReaderBanner.AudiobookMissing
        if (playing.status == PlaybackStatus.VoiceFailed || voiceState is VoiceState.Failed) {
            return ReaderBanner.VoiceFailed(lowMemory = voiceState == VoiceState.Failed(lowMemory = true), why = playing.voiceStop ?: VoiceStop.NoVoice)
        }
        if (helper.state.value.link.makesAudio) return null
        if (current is ReaderBanner.SlowPhone) return current
        val rtf = playing.rtf ?: return null
        val slow = playing.status == PlaybackStatus.CatchingUp && !SpeechPace.keepsUp(rtf, playing.speed) && !settings.isSlowTipShown(documentId)
        if (!slow) return null
        val best = PlaybackSpeed.ALL.lastOrNull { rtf * it.rate <= SMOOTH_LIMIT }
        return ReaderBanner.SlowPhone(playing.speed, best, canPrepare = true)
    }

    private fun publishPrepare() {
        state.update { it.copy(prepare = preparing.info(audiobook.source)) }
    }

    /** From the sentence that is heard. */
    override fun prepare(scope: PrepareScope) {
        val opened = document ?: return
        val currentOrder = order ?: return
        if (stand != Stand.Heard) return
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

    private fun listenInfo(opened: Document, currentOrder: PlaybackOrder, sentenceId: Int, labels: PlaceLabels, bookPercent: Int, pace: ListeningPace): ListenInfo {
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
        val left = if (location != null) currentOrder.secondsBetween(sentenceId, Toc.entryEndSentenceId(opened.toc, location.chapterIndex), pace) else currentOrder.secondsLeft(sentenceId, pace)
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
        val pace = ListeningPace(pauses = playing.pauses)
        var seconds = playing.readyAheadMs / MS_PER_SECOND.toDouble()
        var cursor = sentenceId
        while (seconds > 0) {
            val next = currentOrder.stepFrom(cursor, 1) ?: break
            seconds -= currentOrder.secondsBetween(next, currentOrder.stepFrom(next, 1), pace)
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

    override fun playPause() = when {
        // Pause would be for the book that is heard until this one is there.
        stand == Stand.OnlyShown -> listen()
        playback.state.value.isAboutToPlay(documentId) -> playback.pause()
        stand == Stand.Heard -> orSayAudiobookMissing(playback::togglePlayPause)
        else -> listen()
    }

    override fun listen() = listenFrom(null)

    /** Null: from the book's own place. */
    private fun listenFrom(sentenceId: Int?) {
        if (state.value.content !is ReaderContent.Failed) playback.listenTo(documentId, sentenceId, ::awaitText)
    }

    override fun next() {
        if (stand == Stand.Heard) playback.next()
    }

    override fun previous() {
        if (stand == Stand.Heard) playback.previous()
    }

    override fun nextSection() {
        val opened = document ?: return
        val current = playback.state.value.placeIn(documentId) ?: return
        Toc.nextSectionStart(opened.toc, current)?.let(::jump)
    }

    override fun previousSection() {
        val opened = document ?: return
        val currentOrder = order ?: return
        val current = playback.state.value.placeIn(documentId) ?: return
        Toc.previousSectionStart(opened.toc, current, currentOrder::resolvePlayable)?.let(::jump)
    }

    override fun jumpToSentence(sentenceId: Int) = when {
        stand == Stand.Heard -> jump(sentenceId)
        stand == Stand.OnlyShown || playback.state.value.isAboutToPlay(documentId) -> listenFrom(playable(sentenceId))
        else -> Unit
    }

    private fun playable(sentenceId: Int): Int = order?.resolvePlayable(sentenceId) ?: sentenceId

    override fun goToChapter(sentenceId: Int) = if (stand == Stand.Heard) jump(sentenceId) else lookAtPlace(sentenceId)

    override fun playFrom(sentenceId: Int) {
        if (stand != Stand.Heard) return listenFrom(playable(sentenceId))
        jump(sentenceId)
        orSayAudiobookMissing(playback::play)
    }

    private fun orSayAudiobookMissing(play: () -> Unit) {
        if (playback.state.value.isFileGone) state.update { it.copy(message = ReaderMessage.AudiobookMissing) } else play()
    }

    private val PlaybackState.isFileGone: Boolean get() = source == AudioSource.Audiobook && audiobookMissing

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
        if (stand != Stand.Heard) return lookAtPlace(sentenceId)
        if (currentOrder.contains(sentenceId) || currentOrder.blockIndexOf(sentenceId) == null) return jump(sentenceId)
        currentOrder.resolvePlayable(sentenceId)?.let(playback::jumpTo)
        lookAtPlace(sentenceId)
    }

    override fun lookAtPlace(sentenceId: Int) {
        order?.viewOf(sentenceId)?.let { place -> state.update { it.copy(lookAt = place) } }
    }

    override fun showPage(pageIndex: Int) = pages.show(pageIndex)

    override fun sharpenPage() = pages.sharpen()

    override fun closePage() = pages.close()

    override fun looked() = state.update { it.copy(lookAt = null) }

    override fun goBack() {
        if (stand != Stand.Heard) return
        playback.goBack()
        follow()
    }

    override fun holdBackOffer(isHeld: Boolean) = backOffer.hold(isHeld)

    override suspend fun figureBytes(imageId: String): ByteArray? = suspendRunCatching { library.figureImage(documentId, imageId) }.getOrNull()

    override fun tapBlock(blockIndex: Int) {
        val currentOrder = order ?: return
        currentOrder.firstPlayableFromBlock(blockIndex)?.let(::jumpToSentence)
    }

    /** Only in the heard book. */
    private fun jump(sentenceId: Int) {
        playback.jumpTo(playable(sentenceId))
        follow()
    }

    private fun follow() = state.update { it.copy(followRequest = it.followRequest + 1) }

    override fun seekTo(fraction: Float) {
        if (stand == Stand.Heard) seekTarget(fraction)?.let(::jump)
    }

    override fun seekLabel(fraction: Float): String {
        val opened = document ?: return ""
        val target = seekTarget(fraction) ?: return ""
        val labels = PlaceLabels.of(opened, order, target, ListeningPace(), pageLabels)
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
            is ReaderBanner.VoiceFailed -> {
                if (banner.why == VoiceStop.NoVoice) voice.retry()
                // Without that it was an export or a voice sample that failed, and the book stays silent.
                if (playback.state.value.status == PlaybackStatus.VoiceFailed) playback.play()
            }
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
