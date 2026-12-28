package app.lectrice

import android.Manifest
import android.content.ContentResolver
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.core.content.IntentCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.lectrice.core.data.ForeignCalls
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.model.Document
import app.lectrice.core.model.IncomingKind
import app.lectrice.core.model.IncomingRules
import app.lectrice.core.model.LibraryNotice
import app.lectrice.core.model.ModelInstallState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.VoiceState
import app.lectrice.core.model.suspendRunCatching
import app.lectrice.feature.library.LibraryNavigation
import app.lectrice.feature.library.LibraryScreen
import app.lectrice.feature.library.LibraryViewModel
import app.lectrice.feature.reader.AudiobookSourcePresenter
import app.lectrice.feature.reader.ExportBook
import app.lectrice.feature.reader.ExportClose
import app.lectrice.feature.reader.ExportPage
import app.lectrice.feature.reader.ExportScreen
import app.lectrice.feature.reader.PreparePresenter
import app.lectrice.feature.reader.ExportViewModel
import app.lectrice.feature.reader.ReaderMessage
import app.lectrice.feature.reader.ReaderNavigation
import app.lectrice.feature.reader.ReaderScreen
import app.lectrice.feature.reader.ReaderViewModel
import app.lectrice.feature.reader.ReaderWish
import app.lectrice.core.link.ComputerHelperHub
import app.lectrice.feature.settings.ChooseModelScreen
import app.lectrice.feature.settings.ComputerHelperScreen
import app.lectrice.feature.settings.ComputerHelperViewModel
import app.lectrice.feature.settings.DownloadScreen
import app.lectrice.feature.settings.LicensesScreen
import app.lectrice.feature.settings.ModelPageScreen
import app.lectrice.feature.settings.ModelSetupNavigation
import app.lectrice.feature.settings.ModelSetupViewModel
import app.lectrice.feature.settings.SettingsNavigation
import app.lectrice.feature.settings.SettingsScreen
import app.lectrice.feature.settings.BackupPickers
import app.lectrice.feature.settings.SettingsViewModel
import app.lectrice.feature.settings.StorageNavigation
import app.lectrice.feature.settings.StorageScreen
import app.lectrice.feature.settings.StorageViewModel
import app.lectrice.feature.settings.WelcomeScreen
import app.lectrice.feature.settings.WordsScreen
import app.lectrice.feature.settings.WordsViewModel
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import java.time.LocalDate

/** The one Activity (spec §4.5). Screens are composables on our own back stack. */
class MainActivity : ComponentActivity() {
    private val container: AppContainer get() = (application as LectriceApplication).container
    private lateinit var screens: OpenScreens
    private val navigator: Navigator get() = screens.navigator

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        container.settings.update { it.copy(notificationAsked = true) }
        app.lectrice.core.data.Log.i(SCOPE, "notification permission granted=$granted")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        volumeControlStream = AudioManager.STREAM_MUSIC
        screens = openScreens(savedInstanceState, ::startScreen, container.playback, container.removal.pending, container.imported::startAnew)
        // A recreated Activity gets its first intent again: it was handled then.
        if (savedInstanceState == null) handleIntent(intent)
        askNotificationsBeforeFirstWork()
        setContent {
            val settings by container.settings.settings.collectAsStateWithLifecycle()
            val isReady by container.transfer.isReady.collectAsStateWithLifecycle()
            LectriceTheme(settings.look.paper) {
                if (isReady) AppScreens(screens, container)
            }
        }
    }

    /** S1 on a first start with no model; the Library otherwise (file 01 §2). */
    private fun startScreen(): Screen =
        if (!container.settings.settings.value.firstRunDone && container.models.installed().isEmpty()) Screen.Welcome else Screen.Library

    /**
     * File 17 §3.2: asked once ever, right before the first play or download (Android 13+). The answer never blocks
     * anything: playback, downloads and exports work without notifications.
     */
    private fun askNotificationsBeforeFirstWork() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || container.settings.settings.value.notificationAsked) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        lifecycleScope.launch {
            val playing = container.playback.state.filter { it.status == PlaybackStatus.Preparing || it.status == PlaybackStatus.Playing }
            // One that an earlier run left is there from the start, paused.
            val downloading = container.work.download.filterNotNull().filter { (it.state as? ModelInstallState.Downloading)?.paused == false }
            merge(playing, downloading).first()
            if (!container.settings.settings.value.notificationAsked) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        screens.save(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /**
     * "Open with Lectrice" / "Share to Lectrice" (file 03 §3.5). The activity is exported, so the intent can come from
     * any app with any content: [IncomingRules] decides what is taken, and the library asks before it is imported.
     */
    private fun handleIntent(intent: Intent?) {
        // Debug builds only: `adb shell am start … --es lectrice.play <docId>` opens a book playing (device checks over adb).
        if (BuildConfig.DEBUG) {
            intent?.getStringExtra(DEBUG_PLAY_EXTRA)?.let { navigator.showBook(it, ReaderWish.Listen) }
            intent?.getStringExtra(DEBUG_EXPORT_EXTRA)?.let { documentId -> debugExport(documentId, intent.getIntExtra(DEBUG_SPEED_EXTRA, 100)) }
        }
        val uri: Uri = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            // The two-argument getParcelableExtra exists from Android 13 only; minSdk is 29.
            Intent.ACTION_SEND -> runCatching { IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) }.getOrNull()
            else -> null
        } ?: return
        val action = intent?.action
        val declaredType = intent?.type
        val senderName = runCatching { intent?.getStringExtra(Intent.EXTRA_TITLE) }.getOrNull()
        // Nothing of this Activity: another one can be here before the sender has answered.
        val files = applicationContext.contentResolver
        val ownPackage = packageName
        val incoming = container.incoming
        screens.ask {
            // The sender's provider can throw or never answer.
            val type = declaredType ?: suspendRunCatching { ForeignCalls.ask(ForeignCalls.QUESTION_MS) { files.getType(uri) } }.getOrNull()
            val name = suspendRunCatching { ForeignCalls.ask(ForeignCalls.QUESTION_MS) { files.displayName(uri) } }.getOrNull()
            val kind = IncomingRules.kind(action, uri.scheme, uri.authority, type, ownPackage)
            if (kind == null) {
                app.lectrice.core.data.Log.w(SCOPE, "incoming file dropped action=$action scheme=${uri.scheme} type=$type")
                return@ask false
            }
            val fallback = if (kind == IncomingKind.Pdf) DEFAULT_PDF_NAME else DEFAULT_AUDIOBOOK_NAME
            incoming.offer(uri.toString(), kind, IncomingRules.bestName(name, senderName, uri.lastPathSegment, fallback)).also { waiting ->
                app.lectrice.core.data.Log.i(SCOPE, "incoming file kind=$kind waiting=$waiting")
            }
        }
    }

    /** Debug builds: `--es lectrice.export <docId> --ei lectrice.speed 150` starts an export with the model in use. */
    private fun debugExport(documentId: String, speedPercent: Int) {
        lifecycleScope.launch {
            val model = container.engine.activeModel() ?: return@launch
            val request = app.lectrice.core.model.ExportRequest(documentId, app.lectrice.core.model.Voices.DEFAULT_VOICE_ID, model.info.id, container.settings.settings.value.readAloud, container.settings.settings.value.pauses, app.lectrice.core.model.PlaybackSpeed.fromPercent(speedPercent))
            suspendRunCatching { container.exports.start(request) }.onFailure { app.lectrice.core.data.Log.w(SCOPE, "debug export failed", it) }
            container.work.onExportsChanged()
        }
    }

    override fun onStart() {
        super.onStart()
        container.onAppInFront(true)
        container.transfer.onForeground()
        container.work.onAppForeground()
        container.unsavedNotes.retry()
    }

    override fun onStop() {
        super.onStop()
        container.onAppInFront(false)
        container.positions.flush()
        container.removal.purgeSoon()
        container.transfer.onBackground()
    }

    private companion object {
        const val SCOPE = "MainActivity"
        const val DEBUG_PLAY_EXTRA = "lectrice.play"
        const val DEBUG_EXPORT_EXTRA = "lectrice.export"
        const val DEBUG_SPEED_EXTRA = "lectrice.speed"
        const val DEFAULT_PDF_NAME = "document.pdf"
        const val DEFAULT_AUDIOBOOK_NAME = "audiobook.m4b"
    }
}

private fun ContentResolver.displayName(uri: Uri): String? =
    query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        // A provider may ignore the projection, so the column is looked up by its name.
        cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 && cursor.moveToFirst() }?.let(cursor::getString)
    }

@Composable
private fun AppScreens(screens: OpenScreens, container: AppContainer) {
    val navigator = screens.navigator
    BackHandler(enabled = navigator.stack.size > 1) { navigator.pop() }
    AppFrame(screens, container.playback, container.messages, container.imported) { screen, isPlayerBelow ->
        when (screen) {
            Screen.Library -> LibraryRoute(navigator, container)
            is Screen.Reader -> ReaderRoute(screen, screens, container, isPlayerBelow)
            Screen.Settings -> SettingsRoute(navigator, container)
            Screen.Words -> WordsRoute(navigator, container)
            Screen.Welcome -> WelcomeScreen(onGetVoice = { navigator.push(Screen.ChooseModel) }, onNotNow = {
                container.settings.update { it.copy(firstRunDone = true) }
                navigator.resetTo(Screen.Library)
            })
            Screen.ChooseModel, Screen.Download, Screen.ModelPage -> ModelRoute(screen, navigator, container)
            is Screen.Storage -> StorageRoute(screen, navigator, container, closeInsteadOfBack = false, onClose = { navigator.pop() })
            is Screen.Export -> ExportScreenRoute(screen, navigator, container)
            Screen.Licenses -> LicensesScreen(onBack = { navigator.pop() })
            Screen.ComputerHelper -> ComputerHelperRoute(navigator, container)
        }
    }
}

@Composable
private fun LibraryRoute(navigator: Navigator, container: AppContainer) {
    val navigation = remember(navigator) {
        object : LibraryNavigation {
            override fun openBook(documentId: String) = navigator.showBook(documentId, ReaderWish.Look)
            override fun listenTo(documentId: String) = navigator.showBook(documentId, ReaderWish.Listen)
            override fun exportBook(documentId: String) = navigator.push(Screen.Export(documentId))
            override fun openSettings() = navigator.push(Screen.Settings)
            override fun openModelSetup() = navigator.push(Screen.ChooseModel)
            override fun openDownload() = navigator.push(Screen.Download)
        }
    }
    val viewModel: LibraryViewModel = viewModel {
        LibraryViewModel(container.library, container.playback, container.imports, container.removal, container.settings, container.engine, navigation, container.audiobooks, container.incoming, container.libraryNotices, container.exports, container.uncounted)
    }
    LaunchedEffect(viewModel) {
        viewModel.reload()
        container.unsavedNotes.retry()
    }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(state.importErrors) { if (state.importErrors.isNotEmpty()) container.work.onImportFailureShown() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { viewModel.pickedPdf(it.toString()) } }
    val audiobookPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { viewModel.pickedAudiobook(it.toString()) } }
    LibraryScreen(state, viewModel, onPickPdf = { picker.launch(arrayOf(PDF_MIME)) }, onPickAudiobook = { audiobookPicker.launch(arrayOf(AUDIO_MIME)) })
}

@Composable
private fun ReaderRoute(screen: Screen.Reader, screens: OpenScreens, container: AppContainer, isPlayerBelow: Boolean) {
    val navigator = screens.navigator
    val navigation = remember(navigator) {
        object : ReaderNavigation {
            override fun backToLibrary(message: ReaderMessage?) {
                when (message) {
                    ReaderMessage.BookGone -> container.libraryNotices.post(LibraryNotice.BookGone)
                    ReaderMessage.BookDamaged -> container.libraryNotices.post(LibraryNotice.BookDamaged)
                    else -> Unit
                }
                navigator.resetTo(Screen.Library)
            }
            override fun openModelSetup() = navigator.push(if (container.engine.state.value is VoiceState.Downloading) Screen.Download else Screen.ChooseModel)
            override fun openComputerHelper() = navigator.push(Screen.ComputerHelper)
        }
    }
    val viewModel: ReaderViewModel = viewModel(key = screen.documentId) {
        val preparing = PreparePresenter(screen.documentId, container.prepare, container.voiceModels, container.computerHelper)
        val audiobook = AudiobookSourcePresenter(screen.documentId, container.audiobooks, container.playback, container.settings)
        ReaderViewModel(
            screen.documentId, container.library, container.playback, container.settings, container.voices, container.voiceSamples,
            container.engine, container.voiceModels, navigation, preparing, audiobook, container.computerHelper, container.bookmarks, container.bookSearch, container.pages, container.unsavedNotes, container.mainScope,
        ).also { it.addCloseable(container.imported.isShown(screen.documentId, it::readNameAgain, it::readTextAgain)) }
    }
    screens.HandWish(screen.documentId, viewModel::open)
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val audiobookPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { viewModel.linkAudiobook(it.toString()) } }
    val activity = LocalActivity.current
    val settings by container.settings.settings.collectAsStateWithLifecycle()
    var onlyListening by remember { mutableStateOf(false) }
    // File 06 §3.6: with the setting on, the Listen view stays above the lock screen if it was open when the screen went
    // off. With a sheet or a viewer open over it the phone locks as always, and they are still there once it is unlocked.
    // Derived from the current state, and cleared when the reader goes, so it can't be left on (B3).
    val overLockScreen = onlyListening && settings.listenOverLockScreen
    DisposableEffect(activity, overLockScreen) {
        activity?.setShowWhenLocked(overLockScreen)
        onDispose { activity?.setShowWhenLocked(false) }
    }
    ReaderScreen(
        state,
        viewModel,
        onBack = { navigator.pop() },
        listenOverLockScreen = settings.listenOverLockScreen,
        onOnlyListening = { onlyListening = it },
        exportPage = { onBack -> ExportRoute(screen.documentId, navigator, container, onBack) },
        onPickAudiobook = { audiobookPicker.launch(arrayOf(AUDIO_MIME)) },
        isPlayerBelow = isPlayerBelow,
    )
}

/** In the player's sheet of its book's reader. */
@Composable
private fun ExportRoute(documentId: String, navigator: Navigator, container: AppContainer, onBack: () -> Unit) {
    val document by produceState<Document?>(null, documentId) { value = suspendRunCatching { container.library.getDocument(documentId, markOpened = false) }.getOrNull() }
    ExportPageOf(document ?: return, navigator, container, onBack, onClose = { onBack() })
}

/** From the library, for any book. */
@Composable
private fun ExportScreenRoute(screen: Screen.Export, navigator: Navigator, container: AppContainer) {
    val viewModel: ExportBook = viewModel { ExportBook(screen.documentId, container.library, container.playback) }
    val book by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(book.failure) { book.failure?.let { navigator.closeWithoutBook(screen, it, container.libraryNotices) } }
    val onBack: () -> Unit = { navigator.pop() }
    ExportScreen(book, onBack) { document ->
        ExportPageOf(document, navigator, container, onBack, book = book.title, onClose = { reason ->
            when (reason) {
                ExportClose.ListensToFile -> navigator.listenFrom(screen)
                ExportClose.UsesPhoneVoice -> if (navigator.top == screen) navigator.pop()
            }
        })
    }
}

@Composable
private fun ExportPageOf(document: Document, navigator: Navigator, container: AppContainer, onBack: () -> Unit, onClose: (ExportClose) -> Unit, book: String? = null) {
    val context = LocalContext.current
    val viewModel: ExportViewModel = viewModel(key = "export-${document.id}") {
        val files = AndroidExportFiles(context.applicationContext)
        val platform = AndroidExportPlatform(files, container.voiceSamples, container.work::onExportsChanged) { bytes -> navigator.push(Screen.Storage(bytes)) }
        ExportViewModel(document, container.exports, container.voiceModels, container.voices, container.playback, container.settings, platform, container.audiobooks)
    }
    LaunchedEffect(viewModel) { container.work.onExportsChanged() }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) { viewModel.closeRequests.collect(onClose) }
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(EXPORT_MIME)) { uri -> uri?.let { viewModel.saveAs(it.toString()) } }
    ExportPage(state, viewModel, onBack = onBack, onSaveAs = { saveAs.launch("${document.title}.m4b") }, book = book)
}

@Composable
private fun SettingsRoute(navigator: Navigator, container: AppContainer) {
    val navigation = remember(navigator) {
        object : SettingsNavigation {
            override fun openWords() = navigator.push(Screen.Words)
            override fun openModelPage() = navigator.push(Screen.ModelPage)
            override fun openStorage() = navigator.push(Screen.Storage())
            override fun openLicenses() = navigator.push(Screen.Licenses)
            override fun openComputerHelper() = navigator.push(Screen.ComputerHelper)
        }
    }
    val context = LocalContext.current
    val viewModel: SettingsViewModel = viewModel {
        SettingsViewModel(container.settings, container.voices, container.voiceSamples, AndroidSettingsPlatform(context.applicationContext, container), navigation, container.computerHelper)
    }
    LaunchedEffect(viewModel) { viewModel.refresh() }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val backup = container.backup
    val step by backup.step.collectAsStateWithLifecycle()
    val hasOlderBackup by backup.hasOlder.collectAsStateWithLifecycle()
    val waitingBooks by backup.waitingBooks.collectAsStateWithLifecycle()
    val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BACKUP_MIME)) { uri -> uri?.let { backup.save(it.toString()) } }
    val saveOlderBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BACKUP_MIME)) { uri -> uri?.let { backup.saveOlder(it.toString()) } }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { backup.open(it.toString()) } }
    SettingsScreen(
        state,
        viewModel,
        onBack = { navigator.pop() },
        backup = step,
        hasOlderBackup = hasOlderBackup,
        waitingBooks = waitingBooks,
        backupActions = backup,
        backupPickers = BackupPickers(
            onSave = { saveBackup.launch("Lectrice backup ${LocalDate.now()}.json") },
            onRestore = { openBackup.launch(arrayOf(ANY_MIME)) },
            onSaveOlder = { saveOlderBackup.launch("Lectrice older backup.json") },
        ),
    )
}

@Composable
private fun WordsRoute(navigator: Navigator, container: AppContainer) {
    val viewModel: WordsViewModel = viewModel { WordsViewModel(container.words) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    WordsScreen(state, viewModel, onBack = { navigator.pop() })
}

@Composable
private fun ModelRoute(screen: Screen, navigator: Navigator, container: AppContainer) {
    val navigation = remember(navigator) {
        object : ModelSetupNavigation {
            override fun toDownload() = navigator.replaceTop(Screen.Download)
            /** The model page shows the new model itself; the first-run screens go on to "The voice is ready". */
            override fun imported() {
                if (navigator.top == Screen.ChooseModel) navigator.replaceTop(Screen.Download)
            }
        }
    }
    val viewModel: ModelSetupViewModel = viewModel(key = "models") { ModelSetupViewModel(container.voiceModels, container.settings, container.voiceSamples, navigation) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { viewModel.importPicked(it.toString()) } }
    val importFile = { importer.launch(arrayOf(ANY_MIME)) }
    // A cancelled download leaves nothing to show on S3: back to the choice, or to the voices that are here.
    if (screen == Screen.Download && state.download == null && !state.ready && !state.importing) {
        val hasVoice = state.cards.any { it.state == ModelInstallState.Installed }
        LaunchedEffect(Unit) { navigator.replaceTop(if (hasVoice) Screen.ModelPage else Screen.ChooseModel) }
    }
    when (screen) {
        Screen.ChooseModel -> ChooseModelScreen(state, viewModel, onImportFile = importFile, onBack = { navigator.pop() })
        Screen.Download -> DownloadScreen(state, viewModel, onOpenPdf = { navigator.resetTo(Screen.Library) }, onLibrary = { navigator.resetTo(Screen.Library) })
        else -> ModelPageScreen(state, viewModel, onImportFile = importFile, onBack = { navigator.pop() })
    }
}

/** T3, from Settings or from Android's "Clear storage" ([ManageSpaceActivity], with ✕ instead of back). */
@Composable
fun StorageRoute(screen: Screen.Storage, navigator: Navigator?, container: AppContainer, closeInsteadOfBack: Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    val navigation = remember(navigator) {
        object : StorageNavigation {
            override fun openModelPage() {
                navigator?.push(Screen.ModelPage)
            }

            override fun close() = onClose()
        }
    }
    val viewModel: StorageViewModel = viewModel(key = "storage-${screen.requestedBytes}") {
        val files = AndroidExportFiles(context.applicationContext)
        StorageViewModel(container.library, container.exports, container.audiobooks, container.voiceModels, container.removal, container.playback, AndroidStoragePlatform(context.applicationContext, files), navigation, screen.requestedBytes)
    }
    LaunchedEffect(viewModel) { viewModel.refresh() }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    StorageScreen(state, viewModel, onBack = onClose, closeInsteadOfBack = closeInsteadOfBack)
}

private const val PDF_MIME = "application/pdf"
private const val EXPORT_MIME = "audio/mp4"
private const val AUDIO_MIME = "audio/*"
private const val BACKUP_MIME = "application/json"
/** File managers name a .tar.bz2 or a .json in many ways, and a wrong guess greys it out; the import checks the file itself. */
private const val ANY_MIME = "*/*"

/** File 24 H1–H6: Settings → Computer helper, with the pairing pages on top of it. */
@Composable
private fun ComputerHelperRoute(navigator: Navigator, container: AppContainer) {
    val viewModel: ComputerHelperViewModel = viewModel { ComputerHelperViewModel(container.computerHelper) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // Android 17+ only (target SDK 37): asked when the person turns the helper on or pairs, after the H6 rationale.
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { viewModel.permissionChanged() }
    BackHandler(enabled = state.pair != null) { viewModel.pairBack() }
    ComputerHelperScreen(
        state,
        viewModel,
        onBack = { navigator.pop() },
        onRequestPermission = { permission.launch(ComputerHelperHub.LOCAL_NETWORK_PERMISSION) },
        onOpenAppSettings = { container.openAppSettings() },
    )
}
