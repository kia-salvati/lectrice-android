package app.lectrice.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.AudiobookImport
import app.lectrice.core.model.AudiobookRepository
import app.lectrice.core.model.BookNames
import app.lectrice.core.model.BookProgress
import app.lectrice.core.model.Covers
import app.lectrice.core.model.DocumentOverview
import app.lectrice.core.model.DocumentSummary
import app.lectrice.core.model.ExportRepository
import app.lectrice.core.model.ExportStatus
import app.lectrice.core.model.ImportOutcome
import app.lectrice.core.model.ImportQueue
import app.lectrice.core.model.IncomingFiles
import app.lectrice.core.model.IncomingKind
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.LibraryNotice
import app.lectrice.core.model.LibraryNotices
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.NameChange
import app.lectrice.core.model.Pages
import app.lectrice.core.model.PdfSource
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.PlaybackOrder
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.Progress
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.RemovalController
import app.lectrice.core.model.RoughTime
import app.lectrice.core.model.SettingsStore
import app.lectrice.core.model.SmallPlayerWords
import app.lectrice.core.model.UncountedBooks
import app.lectrice.core.model.VoiceAvailability
import app.lectrice.core.model.VoiceState
import app.lectrice.core.model.suspendRunCatching
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where the Library sends the user; the app's navigator implements it. */
interface LibraryNavigation {
    /** To the book's reader. */
    fun openBook(documentId: String)

    /** The same, and the book is to be heard. */
    fun listenTo(documentId: String)

    /** To the export page of a book that needn't be open. */
    fun exportBook(documentId: String)
    fun openSettings()
    fun openModelSetup()
    fun openDownload()
}

/** File 02 (library), 03 (import), 21 (remove). */
class LibraryViewModel(
    private val library: LibraryRepository,
    private val playback: PlaybackController,
    private val imports: ImportQueue,
    private val removal: RemovalController,
    private val settings: SettingsStore,
    private val voice: VoiceAvailability,
    private val navigation: LibraryNavigation,
    private val audiobooks: AudiobookRepository,
    private val incoming: IncomingFiles,
    private val notices: LibraryNotices,
    private val exports: ExportRepository,
    private val uncounted: UncountedBooks,
    private val computation: CoroutineDispatcher = Dispatchers.Default,
    private val now: () -> Long = { System.currentTimeMillis() / MS_PER_SECOND },
) : ViewModel(), LibraryActions {
    private val state = MutableStateFlow(LibraryUiState())
    val uiState: StateFlow<LibraryUiState> = state.asStateFlow()

    private val summaries = mutableListOf<DocumentSummary>()
    private var total = 0
    /** The book in the small player, while it isn't among the loaded [summaries]. */
    private var heardSummary: DocumentSummary? = null
    /** Of the card's book or the heard one. */
    private var text: BookText? = null
    /** What [text] was last asked for, whether it came or not. It isn't asked for again before something is different. */
    private var textAsked: TextWish? = null
    /** Of the books without a [text] that may be finished: the last sentence that is read. Null: it can't be known, or there is none. */
    private val lastRead = mutableMapOf<EndWish, Int?>()
    private val seen = MutableStateFlow(emptySet<String>())
    /** Goes up whenever the list is made anew. */
    private val published = MutableStateFlow(0)
    /** Their removal isn't done yet; for the user they are gone. */
    private val leaving = mutableSetOf<String>()
    /** Since the list is read, which can still have them. */
    private val removedMeanwhile = mutableSetOf<String>()
    private var loadJob: Job? = null
    /** The user had time to read the message about an earlier file ([messageSeen]). */
    private var isMessageSeen = false

    init {
        viewModelScope.launch { imports.jobs.collect { jobs -> state.update { it.copy(imports = jobs.map { job -> ImportRow(job.key, job.displayName, job.running) }) } } }
        // Also one that was given up in its last moment can be here.
        viewModelScope.launch { imports.results.collect { if (it !is ImportOutcome.Failed) reload() } }
        viewModelScope.launch { imports.failures.collect(::showImportErrors) }
        viewModelScope.launch {
            incoming.waiting.collect { waiting ->
                val file = waiting.firstOrNull()
                if (file != null && file.key != state.value.incomingConfirm?.key) dropSeenMessage()
                state.update { it.copy(incomingConfirm = file?.let { IncomingConfirm(file.key, file.displayName, file.kind == IncomingKind.Audiobook) }) }
            }
        }
        viewModelScope.launch { voice.state.collect { voiceState -> state.update { it.copy(banner = banner(voiceState)) } } }
        viewModelScope.launch {
            notices.notice.collect { notice ->
                val snackbar = when (notice) {
                    null -> return@collect
                    LibraryNotice.BookGone -> LibrarySnackbar.BookGone
                    LibraryNotice.BookDamaged -> LibrarySnackbar.BookDamaged
                    LibraryNotice.NoteNotSaved -> LibrarySnackbar.NoteNotSaved
                }
                state.update { it.copy(snackbar = snackbar) }
                notices.consume(notice)
            }
        }
        viewModelScope.launch {
            playback.state.map { it.heard() to it.isBringingBack }.distinctUntilChanged().collect {
                // The first page brings it along.
                state.first { list -> !list.loading }
                loadHeard()
                publishList()
            }
        }
        viewModelScope.launch { playback.state.map { it.listenedToId }.distinctUntilChanged().collect { id -> state.update { it.copy(listenedToId = id) } } }
        viewModelScope.launch {
            removal.pending.collect { removed ->
                val ids = removed.map { it.documentId }
                removedMeanwhile += ids
                // On another page, for instance, after the list was read.
                if (summaries.removeAll { it.id in ids }) publishList()
            }
        }
        viewModelScope.launch {
            // Not those that were removed for good, in Storage.
            removal.pending.map { books -> books.filter { it.canComeBack } }.distinctUntilChanged().collect { removed ->
                state.update { current ->
                    when {
                        removed.isNotEmpty() -> current.copy(snackbar = LibrarySnackbar.Removed(removed.map { it.title }))
                        // Nothing is left to bring back: they are deleted, or here again.
                        current.snackbar is LibrarySnackbar.Removed -> current.copy(snackbar = null)
                        else -> current
                    }
                }
            }
        }
        // All that the times go by. It can change in Settings and in the reader.
        viewModelScope.launch { settings.settings.map { it.pace to it.readAloud }.distinctUntilChanged().drop(1).collect { publishList() } }
        viewModelScope.launch {
            // One book at a time: the core reads the whole text for each.
            while (true) combine(seen, published, playback.state) { _, _, playing -> nextToRead(playing) }.filterNotNull().first().read()
        }
        reload()
    }

    /** Page 1 again (on start and when coming back from the reader: positions and order changed). */
    fun reload() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            loadPage(offset = 0)
            suspendRunCatching { library.listDamaged() }.onSuccess { books -> state.update { it.copy(damaged = DamagedLine.of(books)) } }
            suspendRunCatching { library.countWaiting() }.onSuccess { count -> state.update { it.copy(waitingBooks = count) } }
        }
    }

    override fun loadMore() {
        if (loadJob?.isActive == true || summaries.size >= total) return
        loadJob = viewModelScope.launch { loadPage(offset = summaries.size) }
    }

    override fun retryList() = reload()

    private suspend fun loadPage(offset: Int) {
        try {
            removedMeanwhile.clear()
            val page = library.listRecent(PAGE_SIZE, offset)
            if (offset == 0) {
                summaries.clear()
                heardSummary = null
            }
            summaries += page.items.filterNot { it.id in removedMeanwhile }
            total = page.total
            loadHeard()
            publishList()
            state.update { it.copy(loading = false, listFailed = false) }
        } catch (error: LectriceError) {
            state.update { it.copy(loading = false, listFailed = true) }
        }
    }

    private fun find(documentId: String): DocumentSummary? = summaries.firstOrNull { it.id == documentId } ?: heardSummary?.takeIf { it.id == documentId }

    private suspend fun loadHeard() {
        val id = playback.state.value.heard()?.documentId ?: return
        if (find(id) == null) heardSummary = suspendRunCatching { library.overview(id).summary }.getOrNull()
    }

    private fun PlaybackState.heard(): Heard? {
        val id = documentId?.takeIf { wasPlayed } ?: return null
        val mark = if (SmallPlayerWords.of(this) == SmallPlayerWords.Plays) InPlayer.Sounds else InPlayer.Silent
        return Heard(id, currentSentenceId, mark, isPlaying)
    }

    /** After a restart: the small player will be there in a moment, so a card would only be seen to go. */
    private val PlaybackState.isBringingBack: Boolean get() = onItsWay?.isBroughtBack == true

    /** For the card: only without a small player. */
    private fun cardBook(playing: PlaybackState): DocumentSummary? =
        if (playing.heard() == null && !playing.isBringingBack) summaries.firstOrNull { it.id !in leaving && it.lastSentenceId != null } else null

    private fun heardBook(playing: PlaybackState): DocumentSummary? = playing.heard()?.documentId?.takeIf { it !in leaving }?.let(::find)

    private fun publishList() {
        val playing = playback.state.value
        val card = cardBook(playing)
        val onTop = card?.id ?: playing.heard()?.documentId
        state.update { current ->
            current.copy(
                continueCard = card?.let(::card),
                recent = listOfNotNull(heardBook(playing)?.let { heardRow(it, playing) }) + summaries.filter { it.id !in leaving && it.id != onTop }.map(::row),
            )
        }
        published.update { it + 1 }
    }

    // ---- Texts and numbers that are read for the list ----------------------------------------------------------

    private fun nextToRead(playing: PlaybackState): Wish? {
        val onTop = cardBook(playing) ?: heardBook(playing)?.takeIf { it.id in seen.value && !playing.isPreparing }
        val wish = onTop?.let { TextWish(it, settings.settings.value.readAloud) }
        if (wish != null && wish != textAsked && text?.let { it.isOf(wish.book) && it.readAloud == wish.readAloud } != true) return wish
        if (!playing.hasTimeToSpare) return null
        val rows = summaries.filter { it.id in seen.value }
        return rows.firstOrNull(uncounted::isWanted)?.let { CountWish(it.id) } ?: rows.filter { it != onTop && it.mayBeFinished() }.map(::endWish).firstOrNull { it !in lastRead }
    }

    private fun DocumentSummary.mayBeFinished(): Boolean = lastSentenceId != null && reading?.isNearAnEnd(settings.settings.value.readAloud, sentenceCount) == true

    private fun endWish(book: DocumentSummary) = EndWish(book.id, book.sentenceCount, settings.settings.value.readAloud)

    /** The voice needs the phone for itself, or will in a moment. */
    private val PlaybackState.isPreparing: Boolean get() = onItsWay != null || (isListenedTo && status != PlaybackStatus.Playing)

    private suspend fun Wish.read() = when (this) {
        is TextWish -> readText(this)
        is CountWish -> {
            overview(documentId)
            publishList()
        }
        is EndWish -> {
            lastRead[this] = suspendRunCatching { library.playbackOrder(documentId, readAloud).lastOrNull() }.getOrNull()
            publishList()
        }
    }

    private suspend fun overview(documentId: String): DocumentOverview? {
        uncounted.onAsked(documentId)
        val overview = suspendRunCatching { library.overview(documentId) }.getOrNull() ?: return null
        summaries.replaceAll { if (it.id == documentId) overview.summary else it }
        if (heardSummary?.id == documentId) heardSummary = overview.summary
        return overview
    }

    private suspend fun readText(wish: TextWish) {
        val before = text?.takeIf { it.isOf(wish.book) }
        val overview = if (before == null) overview(wish.book.id) else null
        val book = overview?.summary ?: wish.book
        // Loading an outdated book cleans it again, which takes long: that waits until the person opens it.
        if (before != null || overview?.isOutdated == false) {
            suspendRunCatching {
                val document = before?.document ?: library.getDocument(book.id, markOpened = false)
                val sentenceIds = library.playbackOrder(book.id, wish.readAloud)
                text = withContext(computation) { BookText(document, book.sentenceCount, wish.readAloud, PlaybackOrder(sentenceIds, document)) }
            }
        }
        textAsked = wish.copy(book = book)
        publishList()
    }

    // ---- What the list says of a book --------------------------------------------------------------------------

    private fun card(book: DocumentSummary): ContinueCard {
        val pace = settings.settings.value.pace
        val text = text?.takeIf { it.isOf(book) }
        val progress = BookProgress.of(book, text?.order?.lastSentenceId)
        val isFinished = progress == BookProgress.Finished
        // A finished book shows where it ended (its saved place can be past the last sentence that is read).
        val sentence = text?.order?.run { if (isFinished) lastSentenceId else startingSentenceId(book.lastSentenceId) }
        val labels = sentence?.let { text.labelsAt(it, pace) }
        // Only once it is clear that the text doesn't come: else another time would stand there for a moment.
        val isTextMissing = text == null && textAsked?.book == book
        val seconds = sentence?.let { text.order.secondsLeft(it, pace) } ?: book.reading?.takeIf { isTextMissing }?.secondsLeft(settings.settings.value)
        return ContinueCard(
            documentId = book.id,
            title = book.title,
            progress = progress,
            location = labels?.cardLocation(),
            timeLeft = seconds?.takeIf { !isFinished }?.let(Progress::formatTimeLeft),
            playLabel = when {
                isFinished -> CardPlayLabel.Again(book.title)
                labels != null -> CardPlayLabel.FromPage(book.title, labels.pageLabel)
                else -> CardPlayLabel.Book(book.title)
            },
        )
    }

    private fun row(book: DocumentSummary): RecentRow = row(book, BookProgress.of(book, lastRead[endWish(book)]), book.reading?.secondsLeft(settings.settings.value))

    /** By the player's sentence. The saved place follows it, and what the core said of that one counts only while it is the same. */
    private fun heardRow(book: DocumentSummary, playing: PlaybackState): RecentRow {
        val sentence = playing.currentSentenceId
        val order = text?.takeIf { it.isOf(book) }?.order
        val saved = book.reading?.takeIf { sentence == book.lastSentenceId }
        val isLast = order?.isFinishedAt(sentence) ?: saved?.isFinished
        val pace = settings.settings.value.pace.copy(file = playing.fileTimes)
        val seconds = sentence?.let { order?.secondsLeft(it, pace) ?: pace.file?.secondsBetween(it, null, pace.speed) } ?: saved?.secondsLeft(settings.settings.value)
        return row(book, BookProgress.of(playing, book.sentenceCount, isLast), seconds).copy(inPlayer = playing.heard()?.mark)
    }

    private fun row(book: DocumentSummary, progress: BookProgress, seconds: Double?) = RecentRow(
        documentId = book.id,
        title = book.title,
        initials = Covers.initials(book.title),
        hue = Covers.hue(book.title),
        progress = progress,
        time = RoughTime.of(progress, seconds),
        pages = Pages.count(book.pageCount),
        opened = "opened ${Progress.formatRelativeTime(book.lastOpenedAtEpochS, now())}",
    )

    override fun rowsSeen(documentIds: Set<String>) {
        seen.value = documentIds
    }

    override fun openBook(documentId: String) = navigation.openBook(documentId)

    override fun listenTo(documentId: String) = navigation.listenTo(documentId)

    override fun pickedPdf(uri: String) = importPdf(PdfSource(uri))

    private fun importPdf(source: PdfSource) {
        dropSeenMessage()
        if (!imports.enqueue(source)) state.update { it.copy(snackbar = LibrarySnackbar.ImportsFull) }
    }

    override fun cancelImport(key: Long) = imports.cancel(key)

    override fun pickedAudiobook(uri: String) = importAudiobook(uri, fromAnotherApp = false)

    override fun acceptIncoming(key: Long) {
        val file = incoming.take(key) ?: return
        when (file.kind) {
            IncomingKind.Pdf -> importPdf(PdfSource(file.uri, file.displayName, fromAnotherApp = true))
            IncomingKind.Audiobook -> importAudiobook(file.uri, fromAnotherApp = true)
        }
    }

    override fun declineIncoming(key: Long) {
        incoming.take(key)
    }

    private fun importAudiobook(uri: String, fromAnotherApp: Boolean) {
        dropSeenMessage()
        viewModelScope.launch {
            try {
                when (val outcome = audiobooks.import(uri, fromAnotherApp)) {
                    is AudiobookImport.Linked -> state.update { it.copy(snackbar = LibrarySnackbar.AudiobookLinked(outcome.link.documentId, outcome.title)) }
                    AudiobookImport.BookMissing -> showMessage { it.copy(audiobookBookMissing = AudiobookBookMissing) }
                    AudiobookImport.Foreign -> state.update { it.copy(snackbar = LibrarySnackbar.AudiobookForeign) }
                }
            } catch (error: LectriceError) {
                state.update { it.copy(snackbar = LibrarySnackbar.Error(error.name)) }
            }
        }
    }

    override fun listenToLinked(documentId: String) {
        playback.setAudioSource(documentId, AudioSource.Audiobook)
        navigation.listenTo(documentId)
    }

    override fun dismissBookMissing() = state.update { it.copy(audiobookBookMissing = null) }

    private fun showImportErrors(failures: List<ImportOutcome.Failed>) {
        val errors = failures.map { ImportError(it.error.name, it.displayName, it.error.bytes) }.distinct()
        if (errors.isEmpty()) state.update { it.copy(importErrors = errors) } else showMessage { it.copy(importErrors = errors) }
    }

    override fun dismissImportErrors() = imports.forgetFailures()

    override fun messageSeen() {
        isMessageSeen = true
    }

    private fun showMessage(change: (LibraryUiState) -> LibraryUiState) {
        val before = state.value
        state.update(change)
        // The same words again are on screen already: nothing new to read.
        if (state.value != before) isMessageSeen = false
    }

    /**
     * What went wrong with one file is old news once the user goes on to the next, so it doesn't wait for an OK then. A book that
     * is added after it, because it was waiting in the queue, takes nothing away.
     * A message nobody could read yet (the app was in the background, or a question covered it) stays.
     */
    private fun dropSeenMessage() {
        if (!isMessageSeen) return
        imports.forgetFailures()
        state.update { it.copy(audiobookBookMissing = null) }
    }

    override fun openBookSheet(documentId: String) {
        val summary = find(documentId) ?: return
        state.update { it.copy(bookSheet = BookSheet(documentId, summary.title, Covers.initials(summary.title), Covers.hue(summary.title), null, null)) }
        viewModelScope.launch {
            val usage = suspendRunCatching { library.storageUsage() }.getOrNull()?.documents?.firstOrNull { it.documentId == documentId }
            state.update { current -> current.copy(bookSheet = current.bookSheet?.takeIf { it.documentId == documentId }?.copy(libraryBytes = usage?.libraryBytes ?: 0, audioBytes = usage?.cacheBytes ?: 0)) }
        }
    }

    override fun closeBookSheet() = state.update { it.copy(bookSheet = null) }

    override fun exportBook(documentId: String) {
        closeBookSheet()
        navigation.exportBook(documentId)
    }

    override fun clearBookAudio(documentId: String) {
        viewModelScope.launch {
            try {
                library.clearDocumentAudio(documentId)
                state.update { current -> current.copy(bookSheet = current.bookSheet?.copy(audioBytes = 0)) }
            } catch (error: LectriceError) {
                state.update { it.copy(snackbar = LibrarySnackbar.Error(error.name)) }
            }
        }
    }

    override fun askRename(documentId: String) {
        val summary = find(documentId) ?: return
        val rename = RenameBook(documentId, summary.title.ifEmpty { BookNames.pdfOwn(summary) }, BookNames.pdfOwn(summary).takeIf { BookNames.hasOwn(summary) })
        state.update { it.copy(bookSheet = null, rename = rename) }
    }

    override fun cancelRename() = state.update { it.copy(rename = null) }

    override fun rename(typed: String) {
        val summary = state.value.rename?.let { find(it.documentId) } ?: return cancelRename()
        when (val change = BookNames.change(summary, typed)) {
            NameChange.None -> cancelRename()
            is NameChange.To -> saveName(summary.id, change.name)
        }
    }

    override fun usePdfName() {
        state.value.rename?.let { saveName(it.documentId, null) }
    }

    private fun saveName(documentId: String, name: String?) {
        if (state.value.rename?.isSaving == true) return
        state.update { it.copy(rename = it.rename?.copy(isSaving = true, problem = null)) }
        viewModelScope.launch {
            try {
                val renamed = library.rename(documentId, name)
                playback.retitle(documentId, renamed.title)
                summaries.replaceAll { if (it.id == documentId) renamed else it }
                if (heardSummary?.id == documentId) heardSummary = renamed
                publishList()
                state.update { it.copy(rename = null, snackbar = LibrarySnackbar.Renamed(renamed.title)) }
                // An export that isn't finished takes the new name.
                suspendRunCatching { exports.refresh() }
            } catch (error: LectriceError) {
                state.update { it.copy(rename = it.rename?.copy(isSaving = false, problem = error.name)) }
            }
        }
    }

    override fun askRemove(documentId: String) {
        val sheet = state.value.bookSheet
        val summary = find(documentId) ?: return
        viewModelScope.launch {
            suspendRunCatching { exports.refresh() }
            val freesBytes = if (sheet?.libraryBytes != null) {
                sheet.libraryBytes + (sheet.audioBytes ?: 0)
            } else {
                suspendRunCatching { library.storageUsage() }.getOrNull()?.documents?.firstOrNull { it.documentId == documentId }?.let { it.libraryBytes + it.cacheBytes }
            }
            val ofBook = exports.exports.value.filter { it.documentId == documentId }
            // Files saved to Audiobooks are outside Lectrice and never touched (file 21 §3.1).
            val finished = ofBook.filter { it.status == ExportStatus.Done && it.sharedUri == null }
            state.update {
                it.copy(
                    bookSheet = null,
                    removeConfirm = RemoveConfirm(
                        documentId = documentId,
                        title = summary.title,
                        freesBytes = freesBytes,
                        hasRunningExport = ofBook.any { export -> export.isUnfinished },
                        exportCount = finished.size,
                        exportBytes = finished.sumOf { export -> export.fileBytes ?: 0 },
                    ),
                )
            }
        }
    }

    override fun cancelRemove() = state.update { it.copy(removeConfirm = null) }

    override fun confirmRemove(deleteExports: Boolean) {
        val confirm = state.value.removeConfirm ?: return
        // At once: with its voice the small player goes, too, and the card would come back with this very book.
        leaving += confirm.documentId
        state.update { it.copy(removeConfirm = null) }
        publishList()
        viewModelScope.launch {
            try {
                removal.remove(confirm.documentId, confirm.title, deleteExports)
                summaries.removeAll { it.id == confirm.documentId }
                total = (total - 1).coerceAtLeast(0)
            } catch (error: LectriceError) {
                state.update { it.copy(snackbar = LibrarySnackbar.Error(error.name)) }
            } finally {
                leaving -= confirm.documentId
                publishList()
            }
        }
    }

    override fun undoRemove() {
        state.update { it.copy(snackbar = null) }
        viewModelScope.launch {
            try {
                removal.undo()
            } catch (error: LectriceError) {
                state.update { it.copy(snackbar = LibrarySnackbar.Error(error.name)) }
            }
            reload()
        }
    }

    override fun snackbarDismissed() {
        val removed = state.value.snackbar is LibrarySnackbar.Removed
        state.update { it.copy(snackbar = null) }
        if (removed) removal.purgeSoon()
    }

    override fun bannerAction() {
        when (state.value.banner) {
            LibraryBanner.VoiceNotInstalled -> navigation.openModelSetup()
            is LibraryBanner.Downloading -> navigation.openDownload()
            is LibraryBanner.EngineFailed -> voice.retry()
            null -> Unit
        }
    }

    override fun openSettings() = navigation.openSettings()

    private fun banner(voiceState: VoiceState): LibraryBanner? = when (voiceState) {
        VoiceState.NotInstalled -> LibraryBanner.VoiceNotInstalled
        is VoiceState.Downloading -> LibraryBanner.Downloading(voiceState.percent, voiceState.modelTitle, voiceState.paused)
        is VoiceState.Failed -> LibraryBanner.EngineFailed(voiceState.lowMemory)
        VoiceState.Installed -> null
    }

    /** What the list shows of the book in the small player. */
    private data class Heard(val documentId: String, val sentenceId: Int?, val mark: InPlayer, val isPlaying: Boolean)

    /** What the core is to read a whole book for. */
    private sealed interface Wish

    private data class TextWish(val book: DocumentSummary, val readAloud: ReadAloud) : Wish

    private data class CountWish(val documentId: String) : Wish

    /** With the number of its sentences: another text ends elsewhere. */
    private data class EndWish(val documentId: String, val sentenceCount: Int, val readAloud: ReadAloud) : Wish

    private companion object {
        const val PAGE_SIZE = 20
        const val MS_PER_SECOND = 1000L
    }
}
