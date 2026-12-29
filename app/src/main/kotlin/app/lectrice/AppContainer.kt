package app.lectrice

import android.content.Context
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import app.lectrice.core.data.AndroidAudiobookRepository
import app.lectrice.core.data.AndroidBackupRepository
import app.lectrice.core.data.AndroidInstallerDevice
import app.lectrice.core.data.AndroidTransferRepository
import app.lectrice.core.data.CoreBookRepository
import app.lectrice.core.data.CoreCorrectionRepository
import app.lectrice.core.data.CoreExportRepository
import app.lectrice.core.data.CoreLibraryRepository
import app.lectrice.core.data.CoreVoiceRepository
import app.lectrice.core.data.EngineFactory
import app.lectrice.core.data.EngineHost
import app.lectrice.core.data.ModelInstaller
import app.lectrice.core.data.ModelStore
import app.lectrice.core.data.PreferencesSettingsStore
import app.lectrice.core.data.ReservedNotesFile
import app.lectrice.core.data.RustCore
import app.lectrice.core.data.RustEngine
import app.lectrice.core.model.AudiobookRepository
import app.lectrice.core.model.BookSearch
import app.lectrice.core.model.BookmarkRepository
import app.lectrice.core.model.ImportQueue
import app.lectrice.core.model.IncomingFiles
import app.lectrice.core.model.LibraryNotice
import app.lectrice.core.model.LibraryNotices
import app.lectrice.core.playback.Conditions
import app.lectrice.core.playback.CoreSampleClips
import app.lectrice.core.playback.DeviceConditions
import app.lectrice.core.playback.ExoSampleSound
import app.lectrice.core.playback.Media3PlaybackController
import app.lectrice.core.playback.PlaybackService
import app.lectrice.core.playback.VoiceSamples
import app.lectrice.core.model.CorrectionRepository
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.PageRepository
import app.lectrice.core.model.PhoneTransfer
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.PositionSaver
import app.lectrice.core.model.RemovalController
import app.lectrice.core.model.SettingsStore
import app.lectrice.core.model.UncountedBooks
import app.lectrice.core.model.UnsavedNotes
import app.lectrice.core.model.VoiceRepository
import app.lectrice.core.model.VoiceSamplePlayer
import app.lectrice.core.model.VoiceModelRepository
import app.lectrice.core.work.AacEncoderSink
import app.lectrice.core.work.AndroidVoiceModels
import app.lectrice.core.work.Charger
import app.lectrice.core.work.CorePrepareJobs
import app.lectrice.core.work.PreferencesPrepareStore
import app.lectrice.core.work.PrepareCenter
import app.lectrice.core.work.WorkCenter
import app.lectrice.core.link.ComputerHelperHub
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.suspendRunCatching
import app.lectrice.core.playback.ReadAheadGovernor
import app.lectrice.feature.settings.BackupWork
import app.lectrice.feature.settings.LectriceWords
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Builds everything once per process, by hand (no DI framework, spec §4.1). Only this class knows concrete types. */
@OptIn(UnstableApi::class)
class AppContainer(context: Context, debug: Boolean) {
    private val appContext = context.applicationContext

    /** Lives as long as the process: imports, purges and position saves outlive any screen. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** The same on the main thread. */
    val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val core = RustCore(appContext, debug)
    val settings: SettingsStore = PreferencesSettingsStore(appContext)
    private val coreLibrary = CoreLibraryRepository(appContext, core)
    val library: LibraryRepository = coreLibrary
    val voices: VoiceRepository = CoreVoiceRepository(core)
    private val coreBook = CoreBookRepository(core)
    val bookmarks: BookmarkRepository = coreBook
    val bookSearch: BookSearch = coreBook
    val pages: PageRepository = coreBook
    val corrections: CorrectionRepository = CoreCorrectionRepository(core)
    val words by lazy { LectriceWords(corrections, mainScope) }
    val models = ModelStore(appContext.filesDir)
    val engine = EngineHost(RustEngine(core), models, EngineFactory(models), settings, scope) { availableMemory(appContext) }
    val positions = PositionSaver(library, scope)
    private val androidAudiobooks = AndroidAudiobookRepository(appContext, core)
    val audiobooks: AudiobookRepository = androidAudiobooks

    /** Files from "Open with" / "Share", waiting for the user's yes on the library screen. */
    val incoming = IncomingFiles()
    val libraryNotices = LibraryNotices()
    val uncounted = UncountedBooks()
    private val unsavedNotesFile = ReservedNotesFile(appContext.noBackupFilesDir)
    val unsavedNotes = UnsavedNotes(bookmarks, unsavedNotesFile, scope, Dispatchers.IO) { libraryNotices.post(LibraryNotice.NoteNotSaved) }
    val media3 = Media3PlaybackController(appContext, core, engine, library, voices, settings, positions, scope, PlaybackService::class.java, audiobooks, corrections.changes)
    val playback: PlaybackController = media3
    val voiceSamples: VoiceSamplePlayer = VoiceSamples(CoreSampleClips(core, engine), ExoSampleSound(appContext), media3, scope)
    private val conditions = DeviceConditions(appContext)
    val installer = ModelInstaller(models, AndroidInstallerDevice(appContext), modelConnection(appContext))
    val exports = CoreExportRepository(appContext, core, core.dataDir, engine) { conditions.conditions.value.savesBattery() }
    val prepare = PrepareCenter(PreferencesPrepareStore(appContext), CorePrepareJobs(core), Charger(appContext)::isCharging, engine::canLoad, scope)
    val imports = ImportQueue(library, scope)
    val work = WorkCenter(appContext, installer, exports, prepare, imports, engine, playback, settings, { conditions.conditions.value.exportPauseCause() }, scope)
    val voiceModels: VoiceModelRepository = AndroidVoiceModels(appContext, models, installer, work, engine, settings, playback, { media3.modelChanged() }, scope)
    val removal = RemovalController(library, playback, settings, scope) { documentId ->
        prepare.cancel(documentId)
        scope.launch { audiobooks.unlink(documentId) }
    }
    val backup by lazy { BackupWork(AndroidBackupRepository(appContext, core, BuildConfig.VERSION_NAME), settings, library, corrections, playback, { imported.shownBooks }, { imported.readNamesAgain() }, imports.results, scope) }
    val transfer = PhoneTransfer(AndroidTransferRepository(appContext, core, BuildConfig.VERSION_NAME), library, settings, playback.state.map { it.status }, scope)
    val computerHelper = ComputerHelperHub(appContext, core, engine, media3.state, { settings.settings.value.readAhead.minutes }, scope)
    val messages = MessageCenter(playback, computerHelper.notices, positions.problem, mainScope)
    val imported = ImportedBooks(imports, incoming, removal, playback, messages, mainScope)

    /** Battery and heat feed the read-ahead governor (file 08 §3.3). Main thread. */
    fun start() {
        transfer.start()
        scope.launch(Dispatchers.IO) { installer.removeLeftovers() }
        // Taken while there is room, for the day when there is none.
        scope.launch(Dispatchers.IO) { suspendRunCatching { unsavedNotesFile.reserve() } }
        scope.launch { coreLibrary.removeLeftovers() }
        scope.launch { androidAudiobooks.removeLeftovers() }
        conditions.start()
        scope.launch { suspendRunCatching { core.call("set_encoder_sink") { it.setEncoderSink(AacEncoderSink()) } } }
        // Prepare runs while charging (file 14): plugging in starts the work service if a book waits for it.
        val powerConnected = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: Context, intent: android.content.Intent) {
                work.goOnPreparing()
            }
        }
        val filter = android.content.IntentFilter(android.content.Intent.ACTION_POWER_CONNECTED)
        ContextCompat.registerReceiver(appContext, powerConnected, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        scope.launch(Dispatchers.Main) { conditions.conditions.collect(media3.readAhead::onConditions) }
        scope.launch { conditions.conditions.map(Conditions::exportPauseCause).distinctUntilChanged().collect { work.onPhoneChanged() } }
        for (isOver in listOf(Conditions::isCalm, Conditions::isCool)) scope.launch {
            conditions.conditions.map(isOver).distinctUntilChanged().collectLatest { isOverNow ->
                if (!isOverNow) return@collectLatest
                delay(CALM_MS)
                work.onPhoneCalm()
            }
        }
        startComputerHelper()
    }

    /** The app came to the screen or left it (another app, the home screen, the screen off, swiped away). Main thread. */
    fun onAppInFront(isInFront: Boolean) {
        // The book goes on at once, so a swipe right after this finds it reading and leaves it alone.
        if (!isInFront) voiceSamples.stop()
        work.onAppInFront(isInFront)
        media3.onAppInFront(isInFront)
        computerHelper.onAppInFront(isInFront)
    }

    /** File 24: the governor runs the computer helper; a lost computer gives the local read-ahead its length. */
    private fun startComputerHelper() {
        computerHelper.onLostMinutes = media3.readAhead::onHelperLostMinutes
        computerHelper.keepAlive = prepare::needsHelper
        prepare.helperConnected = { computerHelper.state.value.link.makesAudio }
        computerHelper.start()
        scope.launch { media3.readAhead.modes.collect { computerHelper.onActive(ReadAheadGovernor.helperRuns(it)) } }
        scope.launch { media3.state.map { it.isPlaying }.distinctUntilChanged().filter { it }.collect { computerHelper.onPlayPressed() } }
        // File 24 §3.12: a book playing from its audiobook file gets nothing from the computer.
        scope.launch {
            media3.state.map { it.documentId to it.source }.distinctUntilChanged().collect { (documentId, source) ->
                if (documentId != null && source == AudioSource.Audiobook) suspendRunCatching { core.call("helper_stop_document") { it.helperStopDocument(documentId) } }
            }
        }
        scope.launch { prepare.states.map { prepare.needsHelper() }.distinctUntilChanged().collect { computerHelper.onKeepAliveChanged() } }
        // A Prepare range on the computer starts as soon as the computer is there (no charger needed).
        scope.launch { computerHelper.state.map { it.link.makesAudio }.distinctUntilChanged().filter { it }.collect { work.goOnPreparing() } }
    }

    /** The app's page in Android's settings (permissions), e.g. after "Nearby devices" was denied. */
    fun openAppSettings() {
        val intent = android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", appContext.packageName, null))
        appContext.startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
