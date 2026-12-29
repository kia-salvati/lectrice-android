package app.lectrice

import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import app.lectrice.core.designsystem.CoversScreen
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.designsystem.UsesScreen
import app.lectrice.core.model.AudioExport
import app.lectrice.core.model.BackupDevice
import app.lectrice.core.model.BackupRepository
import app.lectrice.core.model.BackupSettings
import app.lectrice.core.model.BackupSummary
import app.lectrice.core.model.BookPlace
import app.lectrice.core.model.BookSearch
import app.lectrice.core.model.Bookmark
import app.lectrice.core.model.BookmarkRepository
import app.lectrice.core.model.ComputerHelperRepository
import app.lectrice.core.model.DamagedBook
import app.lectrice.core.model.Document
import app.lectrice.core.model.DocumentOverview
import app.lectrice.core.model.DocumentSummary
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.ExportRepository
import app.lectrice.core.model.FakeCorrections
import app.lectrice.core.model.HelperNotice
import app.lectrice.core.model.HelperState
import app.lectrice.core.model.ImportQueue
import app.lectrice.core.model.ImportResult
import app.lectrice.core.model.IncomingFiles
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.LibraryNotices
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.ModelStatus
import app.lectrice.core.model.OpenedBackup
import app.lectrice.core.model.PageRepository
import app.lectrice.core.model.Paper
import app.lectrice.core.model.PauseStyle
import app.lectrice.core.model.PdfInfo
import app.lectrice.core.model.PdfSource
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.PositionSaver
import app.lectrice.core.model.PrepareController
import app.lectrice.core.model.PrepareState
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.RemovalController
import app.lectrice.core.model.RestoreReport
import app.lectrice.core.model.SummaryPage
import app.lectrice.core.model.UncountedBooks
import app.lectrice.core.model.UnsavedNote
import app.lectrice.core.model.UnsavedNotes
import app.lectrice.core.model.UnsavedNotesFile
import app.lectrice.core.model.Voice
import app.lectrice.core.model.VoiceGender
import app.lectrice.core.model.VoiceLanguage
import app.lectrice.core.model.VoiceModelInfo
import app.lectrice.core.model.VoiceModelRepository
import app.lectrice.core.model.VoiceRepository
import app.lectrice.core.playback.FakeAudiobooks
import app.lectrice.core.playback.FakeLibrary
import app.lectrice.core.playback.FakeSettings
import app.lectrice.core.playback.FakeSlicer
import app.lectrice.core.playback.FakeSpeech
import app.lectrice.core.playback.Media3PlaybackController
import app.lectrice.core.playback.PhoneSound
import app.lectrice.core.playback.PlaybackHost
import app.lectrice.core.playback.PlaybackService
import app.lectrice.core.playback.SampleSound
import app.lectrice.core.playback.VoiceSamples
import app.lectrice.core.playback.book
import app.lectrice.core.playback.madeAnew
import app.lectrice.core.playback.notUsed
import app.lectrice.core.playback.testController
import app.lectrice.core.playback.testEngine
import app.lectrice.feature.library.LibraryNavigation
import app.lectrice.feature.library.LibraryViewModel
import app.lectrice.feature.reader.AudiobookSourcePresenter
import app.lectrice.feature.reader.PreparePresenter
import app.lectrice.feature.reader.ReaderMessage
import app.lectrice.feature.reader.ReaderNavigation
import app.lectrice.feature.reader.ReaderViewModel
import app.lectrice.feature.reader.ReaderWish
import app.lectrice.feature.settings.BackupActions
import app.lectrice.feature.settings.BackupPickers
import app.lectrice.feature.settings.BackupStep
import app.lectrice.feature.settings.BackupWork
import app.lectrice.feature.settings.LectriceWords
import app.lectrice.feature.settings.SettingsNavigation
import app.lectrice.feature.settings.SettingsPlatform
import app.lectrice.feature.settings.SettingsScreen
import app.lectrice.feature.settings.SettingsViewModel
import app.lectrice.feature.settings.WordsScreen
import app.lectrice.feature.settings.WordsViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.robolectric.Robolectric
import org.robolectric.android.controller.ServiceController
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** What stays on the phone when the app's process ends. */
internal class WalkingPhone(context: Application) {
    val settings = FakeSettings()
    val library = WalkingLibrary()
    val audiobooks = FakeAudiobooks(*WalkingLibrary.ALL_BOOKS.toTypedArray())
    val sound = PhoneSound(context)
    val corrections = FakeCorrections()
    val unsavedNotes = object : UnsavedNotesFile {
        @Volatile private var kept: List<UnsavedNote> = emptyList()
        override fun read() = kept
        override fun write(notes: List<UnsavedNote>) {
            kept = notes
        }
    }
}

/** What the core knows of the books, and does with them. Of a text only the player's stand-in ([FakeLibrary]) has to know. */
internal class WalkingLibrary(val books: FakeLibrary = FakeLibrary()) : LibraryRepository by books, BookmarkRepository {
    /** In the library, the one that was opened last first. A removed one is still among them, until it is deleted for good. */
    private val known = CopyOnWriteArrayList(START_BOOKS)
    val names = ConcurrentHashMap(ALL_BOOKS.associateWith { "Invented $it" })
    private val bookmarks = ConcurrentHashMap<String, List<Bookmark>>()

    /** The next import takes time, until it is completed. */
    @Volatile var slowImport: CompletableDeferred<Unit>? = null

    /** The place in this book is another one now, whatever it was before. */
    @Volatile var onMoved: (documentId: String) -> Unit = {}

    init {
        ALL_BOOKS.forEach { books.texts[it] = firstText(it) }
    }

    fun isThere(documentId: String) = documentId in known && documentId !in books.removed

    fun booksThere(): List<String> = known.filter { isThere(it) }

    fun hasChapters(documentId: String) = books.texts.getValue(documentId).toc.isNotEmpty()

    fun words(documentId: String, sentenceId: Int): String = books.texts.getValue(documentId).blocks[sentenceId].sentences.single().text

    /** The sentence, or the one after it for a footnote: whether those are read can have been chosen anew since. */
    fun placeNear(documentId: String, sentenceId: Int?): Int? = if (sentenceId in books.footnotes[documentId].orEmpty()) sentenceId?.plus(1) else sentenceId

    private fun check(documentId: String) {
        if (!isThere(documentId)) throw LectriceError(ErrorName.DocumentNotFound)
    }

    private fun summary(documentId: String): DocumentSummary {
        check(documentId)
        val place = books.places[documentId]
        return DocumentSummary(documentId, names.getValue(documentId), "$documentId.pdf", 1, books.texts.getValue(documentId).blocks.size, 0, 0, place?.sentenceId, "Invented $documentId", place?.heardAtMs)
    }

    override suspend fun listRecent(limit: Int, offset: Int) = booksThere().let { ids -> SummaryPage(ids.map(::summary).drop(offset).take(limit), ids.size, limit, offset) }
    override suspend fun listDamaged(): List<DamagedBook> = emptyList()
    override suspend fun countWaiting() = 0
    override suspend fun overview(documentId: String) = DocumentOverview(summary(documentId), isOutdated = false)

    override suspend fun getDocument(documentId: String, markOpened: Boolean): Document {
        check(documentId)
        if (markOpened) {
            known -= documentId
            known.add(0, documentId)
        }
        return books.getDocument(documentId, markOpened).copy(title = names.getValue(documentId))
    }

    override suspend fun playbackOrder(documentId: String, readAloud: ReadAloud): List<Int> {
        check(documentId)
        return books.playbackOrder(documentId, readAloud)
    }

    override suspend fun savePosition(documentId: String, sentenceId: Int, listened: Boolean) {
        check(documentId)
        books.savePosition(documentId, sentenceId, listened)
    }

    override suspend fun rename(documentId: String, title: String?): DocumentSummary {
        check(documentId)
        names[documentId] = title ?: "Invented $documentId"
        return summary(documentId)
    }

    override suspend fun removeDocument(documentId: String) {
        check(documentId)
        books.removed += documentId
    }

    override suspend fun restoreDocument(documentId: String): DocumentSummary {
        books.removed -= documentId
        return summary(documentId)
    }

    override suspend fun purgeRemoved(deleteExportsFor: List<String>) {
        for (documentId in books.removed.toList()) {
            known -= documentId
            books.removed -= documentId
            books.places -= documentId
            books.texts[documentId] = firstText(documentId)
            names[documentId] = "Invented $documentId"
            bookmarks -= documentId
            onMoved(documentId)
        }
    }

    // ---- PDFs. A file is named after its book; "!" at the end: what is in it repairs the book or makes its text anew.

    override suspend fun describe(source: PdfSource) = PdfInfo("file.pdf", 1)

    override suspend fun importPdf(source: PdfSource, info: PdfInfo): ImportResult {
        slowImport?.await()
        val documentId = source.uri.substringAfterLast('/').removeSuffix(REPAIRS)
        val wasThere = documentId in known
        books.removed -= documentId
        if (!wasThere) known.add(0, documentId)
        if (wasThere && source.uri.endsWith(REPAIRS)) makeAnew(documentId)
        return ImportResult(summary(documentId), wasThere)
    }

    /** Every time at another place, so that the numbers go up and down. The place and the bookmarks go along with their sentences. */
    private fun makeAnew(documentId: String) {
        val before = books.texts.getValue(documentId)
        val round = before.cleanerVersion
        val now = madeAnew(documentId, from = round * 7 % 60, added = round * 5 % 23 + 1).copy(toc = before.toc, cleanerVersion = round + 1)
        books.texts[documentId] = now
        books.places.computeIfPresent(documentId) { _, place -> place.copy(sentenceId = sameSentence(before, now, place.sentenceId)) }
        bookmarks.computeIfPresent(documentId) { _, kept -> kept.map { it.copy(sentenceId = sameSentence(before, now, it.sentenceId)) } }
        onMoved(documentId)
    }

    // ---- Bookmarks

    override val maxNoteChars = 1_000

    override suspend fun bookmarks(documentId: String): List<Bookmark> {
        check(documentId)
        return bookmarks[documentId].orEmpty().sortedBy { it.sentenceId }
    }

    override suspend fun addBookmark(documentId: String, sentenceId: Int): Bookmark =
        bookmarks(documentId).firstOrNull { it.sentenceId == sentenceId } ?: setNote(documentId, sentenceId, null)

    override suspend fun setNote(documentId: String, sentenceId: Int, note: String?): Bookmark {
        val others = bookmarks(documentId).filter { it.sentenceId != sentenceId }
        return Bookmark(sentenceId, createdAtEpochS = sentenceId.toLong(), note).also { bookmarks[documentId] = others + it }
    }

    override suspend fun deleteBookmark(documentId: String, sentenceId: Int) {
        bookmarks[documentId] = bookmarks(documentId).filter { it.sentenceId != sentenceId }
    }

    companion object {
        val START_BOOKS = listOf("a", "b", "c")

        /** "d" and "e" have to be added first. */
        val ALL_BOOKS = START_BOOKS + listOf("d", "e")
        const val REPAIRS = "!"

        /** "c" has no chapters. */
        private fun firstText(documentId: String) = if (documentId == "c") book(documentId) else book(documentId, 0, 50, 120)

        fun sameSentence(before: Document, now: Document, sentenceId: Int): Int {
            val words = before.blocks.getOrNull(sentenceId)?.sentences?.single()?.text
            return now.blocks.indexOfFirst { it.sentences.single().text == words }.takeIf { it >= 0 } ?: sentenceId.coerceAtMost(now.blocks.lastIndex)
        }
    }
}

/** Moves the places of all books but the open ones, renames one and brings settings, as the core does it. */
private class WalkingBackups(private val library: WalkingLibrary) : BackupRepository by notUsed() {
    override suspend fun hasOlder() = false
    override suspend fun open(uri: String) = OpenedBackup(BackupSummary(0, BackupDevice.Phone, 3, 0, 0, 0, hasSettings = true), uri.toByteArray())

    override suspend fun restore(backup: OpenedBackup, withSettings: Boolean, openBookIds: Set<String>): RestoreReport {
        val number = backup.bytes.decodeToString().toInt()
        for (documentId in library.booksThere()) {
            if (documentId !in openBookIds) {
                library.books.places[documentId] = BookPlace(number % 150, heardAtMs = number.toLong())
                library.onMoved(documentId)
            }
            library.rename(documentId, "Invented $documentId ${number % 5}")
        }
        val settings = BackupSettings(voiceId = WalkingVoices.ids.random(kotlin.random.Random(number)), speedPercent = 100 + number % 100, readFootnotes = number % 2 == 0, pauses = PauseStyle.entries.random(kotlin.random.Random(number)))
        return RestoreReport(3, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, openBookKeptPlace = openBookIds.isNotEmpty(), settings.takeIf { withSettings })
    }
}

internal object WalkingVoices : VoiceRepository {
    val ids = listOf("af_heart", "bf_emma")
    override suspend fun listVoices() = ids.map { Voice(it, it, VoiceLanguage.EnUs, VoiceGender.Female) }
}

private object WalkingSettingsPlatform : SettingsPlatform by notUsed() {
    override suspend fun modelSummary() = "Fast"
    override suspend fun activeModel(): VoiceModelInfo? = null
    override suspend fun storageSummary() = "1.2 GB used"
    override fun versionLine() = "Version 0"
}

/** On pages with so much on them that a button is only found by its name, and never by its first word. */
internal const val PRESSED_BY_NAME = "pressed by name"

/** The clip of a voice sample. It sounds until somebody ends it. */
internal class WalkingSample : SampleSound {
    private var onEnd: (() -> Unit)? = null

    override fun play(wav: ByteArray, onEnd: () -> Unit) {
        this.onEnd = onEnd
    }

    override fun stop() {
        onEnd = null
    }

    fun end() = onEnd?.invoke().also { onEnd = null }
}

/** The service has to find the player of the process. */
internal class WalkingApplication : Application(), PlaybackHost {
    lateinit var process: WalkingProcess
    override val playbackController: Media3PlaybackController get() = process.player
}

/** The app from its start to the end of its process, put together as [AppContainer] and [MainActivity] do it. Main thread. */
internal class WalkingProcess(private val context: WalkingApplication, private val phone: WalkingPhone) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val library = phone.library
    val slicers = CopyOnWriteArrayList<FakeSlicer>()
    val speech = FakeSpeech(context)
    val engine = testEngine(scope, phone.settings, speech)
    private val positions = PositionSaver(library, scope)
    val player = testController(context, scope, phone.settings, library, phone.audiobooks, WalkingVoices, speech, engine, phone.corrections.changes, positions) { FakeSlicer().also(slicers::add) }
    val sample = WalkingSample()
    val samples = VoiceSamples({ _, _ -> byteArrayOf(1) }, sample, player, scope)
    val messages = MessageCenter(player, MutableSharedFlow<HelperNotice>(), positions.problem, main)
    val imports = ImportQueue(library, scope)
    val incoming = IncomingFiles()
    val removal = RemovalController(library, player, phone.settings, scope)
    val imported = ImportedBooks(imports, incoming, removal, player, messages, main)
    val backup = BackupWork(WalkingBackups(library), phone.settings, library, phone.corrections, player, { imported.shownBooks }, imported::readNamesAgain, imports.results, scope)
    val words = LectriceWords(phone.corrections, main)
    private val unsavedNotes = UnsavedNotes(library, phone.unsavedNotes, scope, Dispatchers.IO) {}

    private val backupActions = object : BackupActions by notUsed() {}
    private val helper = object : ComputerHelperRepository by notUsed() {
        override val state = MutableStateFlow(HelperState())
    }
    private val prepares = object : PrepareController by notUsed() {
        override val states = MutableStateFlow<Map<String, PrepareState>>(emptyMap())
    }
    private val models = object : VoiceModelRepository by notUsed() {
        override val statuses = MutableStateFlow<List<ModelStatus>>(emptyList())
        override fun isSlowPhone() = false
    }
    private val exports = object : ExportRepository by notUsed() {
        override val exports = MutableStateFlow<List<AudioExport>>(emptyList())
        override suspend fun refresh() = Unit
    }

    /** Those that aren't cleared, by their books. */
    val readers = mutableListOf<Pair<String, ReaderViewModel>>()

    /** The view model of the library that is on the screen now, or was last. */
    var libraryPage: LibraryViewModel? = null
        private set

    /** A sheet or a question is open. */
    var isCovered by mutableStateOf(false)

    /** The Listen view is open, or something else that takes the whole screen. */
    var isScreenUsed by mutableStateOf(false)

    private var service: ServiceController<PlaybackService>? = null

    /** What the lock screen, a headset and a car talk to: Android starts the service for them, and the app with the first Play. */
    val session: Player
        get() {
            val running = service ?: Robolectric.buildService(PlaybackService::class.java).create().also { service = it }
            val somebody = MediaSession.ControllerInfo.createTestOnlyControllerInfo(context.packageName, Process.myPid(), Process.myUid(), 1, 1, true, Bundle.EMPTY, true)
            return checkNotNull(running.get().onGetSession(somebody)).player
        }

    /** The app is swiped out of the list of open apps. Without a service nobody tells the player. */
    fun swipe() {
        if (player.state.value.wasPlayed) session
        service?.get()?.onTaskRemoved(Intent())
    }

    @Composable
    fun Screens(screens: OpenScreens) = LectriceTheme(Paper.Light) {
        AppFrame(screens, player, messages, imported) { screen, _ ->
            when (screen) {
                Screen.Library -> LibraryPage(screens.navigator)
                is Screen.Reader -> {
                    val reader = viewModel(key = screen.documentId) { reader(screen.documentId, screens.navigator) }
                    screens.HandWish(screen.documentId, reader::open)
                }
                Screen.Settings -> SettingsPage(screens.navigator)
                Screen.Words -> WordsPage()
                else -> Unit
            }
            if (isCovered) CoversScreen()
            if (isScreenUsed) UsesScreen()
        }
    }

    @Composable
    private fun LibraryPage(navigator: Navigator) {
        val navigation = object : LibraryNavigation by notUsed() {
            override fun openBook(documentId: String) = navigator.showBook(documentId, ReaderWish.Look)
            override fun listenTo(documentId: String) = navigator.showBook(documentId, ReaderWish.Listen)
        }
        val page = viewModel { LibraryViewModel(library, player, imports, removal, phone.settings, engine, navigation, phone.audiobooks, incoming, LibraryNotices(), exports, UncountedBooks()) }
        SideEffect { libraryPage = page }
        LaunchedEffect(page) { page.reload() }
    }

    @Composable
    private fun SettingsPage(navigator: Navigator) {
        val navigation = object : SettingsNavigation by notUsed() {
            override fun openWords() = navigator.push(Screen.Words)
        }
        val page = viewModel { SettingsViewModel(phone.settings, WalkingVoices, samples, WalkingSettingsPlatform, navigation) }
        val state by page.uiState.collectAsState()
        // The questions about a backup are answered by [Walk], and nothing of them covers the page.
        Box(Modifier.testTag(PRESSED_BY_NAME)) { SettingsScreen(state, page, onBack = {}, BackupStep.Idle, hasOlderBackup = false, waitingBooks = 0, backupActions, BackupPickers({}, {}, {})) }
    }

    @Composable
    private fun WordsPage() {
        val page = viewModel { WordsViewModel(words) }
        val state by page.uiState.collectAsState()
        Box(Modifier.testTag(PRESSED_BY_NAME)) { WordsScreen(state, page, onBack = {}) }
    }

    private fun reader(documentId: String, navigator: Navigator): ReaderViewModel {
        val navigation = object : ReaderNavigation by notUsed() {
            override fun backToLibrary(message: ReaderMessage?) = navigator.resetTo(Screen.Library)
        }
        val playback: PlaybackController = player
        return ReaderViewModel(
            documentId, library, playback, phone.settings, WalkingVoices, samples, engine, models, navigation, PreparePresenter(documentId, prepares, models, helper),
            AudiobookSourcePresenter(documentId, phone.audiobooks, playback, phone.settings), helper, library, notUsed<BookSearch>(), notUsed<PageRepository>(), unsavedNotes, main,
        ).also { reader ->
            readers += documentId to reader
            reader.addCloseable(AutoCloseable { readers.removeAll { it.second === reader } })
            reader.addCloseable(imported.isShown(documentId, reader::readNameAgain, reader::readTextAgain))
        }
    }

    /** The card is swiped away, or a stop key is pressed. */
    fun stop() {
        session.stop()
        service?.destroy()
        service = null
    }

    /** As [MainActivity] and [AppContainer] tell it. */
    fun onAppInFront(isInFront: Boolean) {
        if (!isInFront) samples.stop()
        player.onAppInFront(isInFront)
        if (isInFront) return
        positions.flush()
        removal.purgeSoon()
    }

    /** For good: what was open on its screens is gone, too. */
    fun onWindowClosed() {
        libraryPage = null
        isCovered = false
        isScreenUsed = false
    }

    /** Android ends the process: nobody is asked, and nothing is saved any more. */
    fun kill() {
        scope.cancel()
        main.cancel()
        service?.destroy()
        player.player.release()
    }
}

/** The window. Android makes it anew for larger letters, and after the process was ended. */
internal class WalkingActivity : ComponentActivity() {
    private val process get() = (application as WalkingApplication).process
    lateinit var screens: OpenScreens
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = process
        screens = openScreens(savedInstanceState, { Screen.Library }, app.player, app.removal.pending, app.imported::startAnew)
        setContent { app.Screens(screens) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        screens.save(outState)
    }

    override fun onStart() {
        super.onStart()
        process.onAppInFront(true)
    }

    override fun onStop() {
        super.onStop()
        process.onAppInFront(false)
    }
}
