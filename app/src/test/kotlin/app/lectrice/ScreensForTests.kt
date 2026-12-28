package app.lectrice

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.designsystem.LocalBottomRoom
import app.lectrice.core.model.AppSettings
import app.lectrice.core.model.BlockKind
import app.lectrice.core.model.BookProgress
import app.lectrice.core.model.Correction
import app.lectrice.core.model.CorrectionExample
import app.lectrice.core.model.CorrectionKind
import app.lectrice.core.model.DocumentSummary
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.FoundComputer
import app.lectrice.core.model.HelperLink
import app.lectrice.core.model.HelperNotice
import app.lectrice.core.model.HelperState
import app.lectrice.core.model.ImportQueue
import app.lectrice.core.model.ImportResult
import app.lectrice.core.model.IncomingFiles
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.ModelInstallState
import app.lectrice.core.model.PairedComputer
import app.lectrice.core.model.Paper
import app.lectrice.core.model.PdfInfo
import app.lectrice.core.model.PdfSource
import app.lectrice.core.model.PlaybackSpeed
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.RemovalController
import app.lectrice.core.model.RoughTime
import app.lectrice.core.model.SettingsStore
import app.lectrice.core.model.SleepTimer
import app.lectrice.core.model.StatusPart
import app.lectrice.feature.library.ContinueCard
import app.lectrice.feature.library.CardPlayLabel
import app.lectrice.feature.library.LibraryActions
import app.lectrice.feature.library.LibraryScreen
import app.lectrice.feature.library.LibraryUiState
import app.lectrice.feature.library.RecentRow
import app.lectrice.feature.reader.ExportActions
import app.lectrice.feature.reader.ExportPage
import app.lectrice.feature.reader.ExportScreen
import app.lectrice.feature.reader.ListenInfo
import app.lectrice.feature.reader.LookAt
import app.lectrice.feature.reader.PlayerInfo
import app.lectrice.feature.reader.ReaderActions
import app.lectrice.feature.reader.ReaderBlock
import app.lectrice.feature.reader.ReaderContent
import app.lectrice.feature.reader.ReaderScreen
import app.lectrice.feature.reader.ReaderSentence
import app.lectrice.feature.reader.ReaderUiState
import app.lectrice.feature.reader.standOf
import app.lectrice.feature.settings.BackupActions
import app.lectrice.feature.settings.BackupPickers
import app.lectrice.feature.settings.BackupStep
import app.lectrice.feature.settings.ChooseModelScreen
import app.lectrice.feature.settings.CodePhase
import app.lectrice.feature.settings.ComputerHelperActions
import app.lectrice.feature.settings.ComputerHelperScreen
import app.lectrice.feature.settings.ComputerHelperUiState
import app.lectrice.feature.settings.DownloadScreen
import app.lectrice.feature.settings.DownloadUi
import app.lectrice.feature.settings.LectriceWordsActions
import app.lectrice.feature.settings.LectriceWordsState
import app.lectrice.feature.settings.LicensesScreen
import app.lectrice.feature.settings.ModelCard
import app.lectrice.feature.settings.ModelPageScreen
import app.lectrice.feature.settings.ModelSetupActions
import app.lectrice.feature.settings.ModelSetupUiState
import app.lectrice.feature.settings.PairStep
import app.lectrice.feature.settings.SettingsActions
import app.lectrice.feature.settings.SettingsScreen
import app.lectrice.feature.settings.SettingsUiState
import app.lectrice.feature.settings.StorageActions
import app.lectrice.feature.settings.StorageBookRow
import app.lectrice.feature.settings.StorageScreen
import app.lectrice.feature.settings.StorageUiState
import app.lectrice.feature.settings.WelcomeScreen
import app.lectrice.feature.settings.WordsScreen
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ActivityController
import java.io.File
import java.lang.reflect.Proxy

/** The app's frame with the real screens in it. What they show is invented, and the player is [PlayerWithOneBook]. */
internal class AppForTests(val player: PlayerWithOneBook = PlayerWithOneBook()) {
    private val main = CoroutineScope(Dispatchers.Main.immediate)
    val helperNotices = MutableSharedFlow<HelperNotice>(extraBufferCapacity = 1)
    val placeProblem = MutableStateFlow<ErrorName?>(null)
    val messages = MessageCenter(player, helperNotices, placeProblem, main)

    val files = LibraryOfFiles()
    val imports = ImportQueue(files, main)
    val incoming = IncomingFiles()
    val removal = RemovalController(files, player, files.settings, main)
    val imported = ImportedBooks(imports, incoming, removal, player, messages, main)
    val screens = OpenScreens(saved = null, start = { Screen.Library }, player, removal.pending, imported::startAnew)
    val navigator: Navigator get() = screens.navigator

    /** What the player does when a book is opened. */
    var onOpened: (documentId: String) -> Unit = {}

    /** What each screen was told last. */
    val rooms = mutableMapOf<Screen, Dp>()
    var fontScale by mutableStateOf(1f)

    /** What a keyboard's Tab moves. */
    lateinit var focus: FocusManager
        private set
    var paper by mutableStateOf(Paper.Light)

    var library by mutableStateOf(LibraryUiState())
    var storage by mutableStateOf(StorageUiState())
    var words by mutableStateOf(LectriceWordsState())
    var models by mutableStateOf(ModelSetupUiState())
    var helper by mutableStateOf(ComputerHelperUiState())
    var export by mutableStateOf(ExportPagesForTests.choose)
    var exportBook by mutableStateOf(ExportPagesForTests.book)

    /** What a reader shows besides its text. */
    var reader: ReaderUiState.() -> ReaderUiState by mutableStateOf({ this })

    init {
        fillPages()
    }

    /** Every page with enough on it to scroll, and nothing open on it. */
    fun fillPages() {
        library = LibraryUiState(loading = false, continueCard = card, recent = List(14, ::row))
        storage = StorageUiState(loading = false, totalLine = "1.2 GB used", freeLine = "23.4 GB free", booksHeader = "14 books", books = List(14, ::book), cacheLine = "120 MB", cacheFraction = 0.3f)
        words = LectriceWordsState(List(9, ::correction))
        models = ModelSetupUiState(cards = listOf(model("fast", "Fast"), model("full", "Full quality"), model("small", "Small")), selectedId = "fast", freeLine = "Free space: 23.4 GB")
        helper = ComputerHelperUiState(HelperState(enabled = true, computers = listOf(laptop), active = laptop, link = HelperLink.Connected, onWifi = true))
        export = ExportPagesForTests.choose
        exportBook = ExportPagesForTests.book
    }

    /** What the library asked for. */
    val libraryAsked = mutableListOf<Pair<String, Any?>>()
    private val libraryActions = unused<LibraryActions> { name, argument -> libraryAsked += name to argument }

    /** What the export page asked for. */
    val exportAsked = mutableListOf<String>()
    private val exportActions = unused<ExportActions> { name, _ -> exportAsked += name }

    /** What the reader asked for. */
    val readerAsked = mutableListOf<Pair<String, Any?>>()
    private val readerActions = unused<ReaderActions> { name, argument -> readerAsked += name to argument }
    private val settingsActions = unused<SettingsActions>()
    private val wordsActions = unused<LectriceWordsActions>()
    private val backupActions = unused<BackupActions>()
    private val modelActions = unused<ModelSetupActions>()
    private val storageActions = unused<StorageActions>()
    private val helperActions = unused<ComputerHelperActions>()

    @Composable
    fun Content() = CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
        focus = LocalFocusManager.current
        LectriceTheme(paper) {
            AppFrame(screens, player, messages, imported) { screen, isPlayerBelow ->
                rooms[screen] = LocalBottomRoom.current
                when (screen) {
                    Screen.Library -> LibraryScreen(library, libraryActions, onPickPdf = {})
                    is Screen.Reader -> {
                        screens.HandWish(screen.documentId) { onOpened(screen.documentId) }
                        val state by player.state.collectAsState()
                        ReaderScreen(shownBook.copy(stand = state.standOf(screen.documentId, isDecided = true)).reader(), readerActions, onBack = {}, listenOverLockScreen = false, onOnlyListening = {}, exportPage = {}, isPlayerBelow = isPlayerBelow)
                    }
                    Screen.Settings -> SettingsScreen(SettingsUiState(AppSettings(), storageSummary = "1.2 GB used"), settingsActions, onBack = {}, BackupStep.Idle, hasOlderBackup = false, waitingBooks = 0, backupActions, BackupPickers({}, {}, {}))
                    Screen.Words -> WordsScreen(words, wordsActions, onBack = {})
                    Screen.Welcome -> WelcomeScreen({}, {})
                    Screen.ChooseModel -> ChooseModelScreen(models, modelActions, onImportFile = {}, onBack = {})
                    Screen.Download -> DownloadScreen(models, modelActions, onOpenPdf = {}, onLibrary = {})
                    Screen.ModelPage -> ModelPageScreen(models, modelActions, onImportFile = {}, onBack = {})
                    is Screen.Storage -> StorageScreen(storage, storageActions, onBack = {}, closeInsteadOfBack = false)
                    is Screen.Export -> ExportScreen(exportBook, onBack = {}) { ExportPage(export, exportActions, onBack = {}, onSaveAs = {}, book = exportBook.title) }
                    Screen.Licenses -> LicensesScreen(onBack = {})
                    Screen.ComputerHelper -> ComputerHelperScreen(helper, helperActions, onBack = {}, onRequestPermission = {}, onOpenAppSettings = {})
                }
            }
        }
    }

    companion object {
        val laptop = PairedComputer("1", "Sam's laptop", label = null, lastAddress = "192.0.2.7:8080", pairedAtMs = 0, lastSeenAtMs = null)
        val downloading = DownloadUi(
            "fast", "Fast · Kokoro 82M v1.0", "42 MB of 111 MB · 38 %", 38, "2.1 MB/s · about 1 min left", paused = false, waitingForNetwork = true, waitingForWifi = false, retryingSoon = false,
            installing = false, done = false, error = null, neededBytes = null,
        )
        val pairing = mapOf(
            "list" to PairStep.List(searchedLong = true),
            "address" to PairStep.Address("192.0.2.7", invalid = true),
            "code" to PairStep.Code("Sam's laptop", "192.0.2.7:8080", CodePhase.NoCode),
            "done" to PairStep.Done(laptop),
        )
        val found = listOf(FoundComputer("2", "Mia's desktop", "192.0.2.9:8080", paired = false))

        private val card = ContinueCard("a", "The Invented Book", BookProgress.Started(38), location = null, timeLeft = "4 h 12 min left", CardPlayLabel.Book("The Invented Book"))

        private fun row(index: Int) = RecentRow("row-$index", "Invented Book ${index + 1}", "IB", index % 6, BookProgress.Started(34), RoughTime.of(BookProgress.Started(34), 13 * 60.0), "18 pages", "opened 2 hours ago")

        private fun book(index: Int) = StorageBookRow("row-$index", "Invented Book ${index + 1}", "IB", index % 6, 4_000_000, 60_000_000, "4 MB · 60 MB of audio", exportCount = 0)

        private fun correction(index: Int) =
            Correction("entry-$index", CorrectionKind.Rule, "Invented Entry ${index + 1}", "Its short form is read as a whole word.", listOf(CorrectionExample("Inv. ${index + 1}", "Invented ${index + 1}")), isOn = index % 3 != 1)

        private fun model(id: String, name: String) = ModelCard(
            id, name, "$name · Kokoro 82M v1.0", "Kokoro 82M v1.0 · made for phones", "The same voice, made faster for phones.", "Download 111 MB · 140 MB on the phone", "Fast enough for 1× on this phone", recommended = id == "fast",
            if (id == "fast") ModelInstallState.Installed else ModelInstallState.NotInstalled, progressLine = null, inUse = id == "fast", downloadBytes = 111_000_000, installedBytes = 140_000_000,
        )

        /** The reader of the heard book, which can open its Listen view. */
        val heardReader: ReaderUiState.() -> ReaderUiState = {
            copy(
                currentSentenceId = 2,
                currentBlockIndex = 2,
                player = PlayerInfo(
                    PlaybackStatus.Playing, error = null, isPlaying = true, isInterrupted = false, location = listOf(StatusPart("Ch. 7"), StatusPart("p. 265")), locationSpoken = "Chapter 7, page 265. Open the Listen view",
                    speed = PlaybackSpeed.X1, sleep = SleepTimer.Off, sleepShort = null, sleepSummary = "Off", bookPercent = 38, bookTimeLeft = "4 h 12 min left", bookFraction = 0.38f, bufferedFraction = 0.4f,
                    chapterTicks = emptyList(), sliderCaption = "Ch. 7 · 38 %", chapterLineTitle = "7 · A Quiet Chapter", chapterLineDetail = "p. 265", hasToc = true, canPreviousSection = true, canNextSection = true,
                    voice = null, readAloud = ReadAloud(),
                ),
                listen = ListenInfo(
                    bookTitle = "Calm Software", title = "7 A Quiet Chapter", previous = "The sentence before it.", current = "This is the sentence that is heard now.", next = "And the one after it.",
                    currentBlockKind = BlockKind.Paragraph, currentBoxText = null, progress = "38 % of chapter 7", timeLeft = "9 min left", chapterFraction = 0.38f, sectionTicks = emptyList(),
                ),
            )
        }

        private const val WORDS = "with quite a few calm words in a row, one line after the other, so that it needs more than one of them also on a wide screen."
        private val shownBook = ReaderUiState(
            ReaderContent.Ready(
                "Another Invented Book",
                List(12) { ReaderBlock(it, it, BlockKind.Paragraph, level = 0, listOf(ReaderSentence(it, "Paragraph $it $WORDS")), boxText = null, cue = null, chipBeforeBlock = null, chipsBeforeSentence = emptyMap()) },
                outline = emptyList(), pageCount = 30, pageLabels = emptyMap(),
            ),
            startAt = LookAt(0, 0),
        )
    }
}

/** Opens [app] on a screen of this size; Android's own bars take [bars]. */
internal class TestWindow(app: AppForTests, compose: ComposeTestRule, qualifiers: String, private val bars: Insets = Insets.of(0, 24, 0, 24)) : AutoCloseable {
    val activity: ActivityController<ComponentActivity> = RuntimeEnvironment.setQualifiers(qualifiers).run {
        // Buttons take the focus of a keyboard only then.
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        Robolectric.buildActivity(ComponentActivity::class.java).setup()
    }

    init {
        activity.get().setContent { app.Content() }
        // Only what is composed hears of the bars.
        compose.waitForIdle()
        keyboard(0)
        compose.waitForIdle()
    }

    /** [height] in dp; 0 puts it away. */
    fun keyboard(height: Int) {
        val density = activity.get().resources.displayMetrics.density
        fun px(dp: Insets) = Insets.of((dp.left * density).toInt(), (dp.top * density).toInt(), (dp.right * density).toInt(), (dp.bottom * density).toInt())
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), px(Insets.of(0, bars.top, 0, 0)))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), px(Insets.of(bars.left, 0, bars.right, bars.bottom)))
            .setInsets(WindowInsetsCompat.Type.ime(), px(Insets.of(0, 0, 0, height)))
            .setVisible(WindowInsetsCompat.Type.ime(), height > 0)
            .build()
        ViewCompat.dispatchApplyWindowInsets(activity.get().window.decorView, insets)
    }

    override fun close() {
        activity.close()
    }
}

/** What the core makes of the PDFs that are added: nothing until a test says so. A book has the address of its file as its id. */
internal class LibraryOfFiles : LibraryRepository by unused<LibraryRepository>() {
    private val ends = mutableMapOf<String, CompletableDeferred<ImportResult>>()

    /** The books whose settings were deleted with them. */
    val forgotten = mutableListOf<String>()
    val settings = object : SettingsStore by unused<SettingsStore>() {
        override val settings = MutableStateFlow(AppSettings())
        override fun update(change: (AppSettings) -> AppSettings) {
            settings.value = change(settings.value)
        }
        override fun forgetBook(documentId: String) {
            forgotten += documentId
        }
    }

    private fun end(uri: String) = ends.getOrPut(uri) { CompletableDeferred() }

    fun isAdded(uri: String, wasThere: Boolean = false) {
        end(uri).complete(ImportResult(DocumentSummary(uri, "An Invented Book", "$uri.pdf", 1, 1, 0, 0, null), wasThere))
    }

    fun fails(uri: String) {
        end(uri).completeExceptionally(LectriceError(ErrorName.PdfEncrypted))
    }

    override suspend fun describe(source: PdfSource) = PdfInfo("${source.uri}.pdf", 1)
    override suspend fun importPdf(source: PdfSource, info: PdfInfo) = end(source.uri).await()
    override suspend fun removeDocument(documentId: String) = Unit
    override suspend fun purgeRemoved(deleteExportsFor: List<String>) = Unit
}

/** Nobody does anything on these screens; what they ask for isn't there. */
private inline fun <reified T : Any> unused(crossinline onCall: (name: String, argument: Any?) -> Unit = { _, _ -> }): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { self, call, arguments ->
    when (call.name) {
        "equals" -> self === arguments[0]
        "hashCode" -> System.identityHashCode(self)
        else -> null.also { onCall(call.name, arguments?.firstOrNull()) }
    }
} as T

/** Whatever scrolls on the screen is scrolled to its end. */
internal fun ComposeTestRule.scrollToEnd() {
    onAllNodes(hasScrollAction()).fetchSemanticsNodes().forEach { node ->
        val range = node.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) ?: return@forEach
        // A list knows its end only when it gets there.
        repeat(MAX_SCROLLS) {
            if (range.value() < range.maxValue()) runOnUiThread { node.config[SemanticsActions.ScrollBy].action!!(0f, SCROLL_PX) }
            waitForIdle()
        }
    }
}

private const val MAX_SCROLLS = 8
private const val SCROLL_PX = 4_000f

/** Left in `build/screens/`, to be looked at after a run. */
internal fun SemanticsNodeInteraction.picture(name: String) = captureToImage().asAndroidBitmap().let { bitmap ->
    File("build/screens").apply { mkdirs() }.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}
