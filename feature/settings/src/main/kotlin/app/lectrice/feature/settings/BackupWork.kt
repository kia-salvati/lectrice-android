package app.lectrice.feature.settings

import app.lectrice.core.model.BackupNotSaved
import app.lectrice.core.model.BackupRepository
import app.lectrice.core.model.BackupSettings
import app.lectrice.core.model.BackupSummary
import app.lectrice.core.model.CorrectionRepository
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.ImportOutcome
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.OpenedBackup
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.RestoreReport
import app.lectrice.core.model.SavedBackup
import app.lectrice.core.model.SettingsStore
import app.lectrice.core.model.UnsavedFile
import app.lectrice.core.model.suspendRunCatching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class BackupTask { Save, SaveOlder, Open, Restore, ForgetWaiting }

/** What Settings → Backup shows over the page, or does. */
sealed interface BackupStep {
    data object Idle : BackupStep

    /** [isCancelling]: only tidying up is left. */
    data class Busy(val task: BackupTask, val isCancelling: Boolean = false) : BackupStep

    data class Saved(val backup: SavedBackup) : BackupStep

    /** The older backup that a failed save had to keep in the app is in a file again. */
    data object OlderSaved : BackupStep

    /** Nothing is changed yet. [problem]: why the last try didn't work; the question stays open for another. */
    data class Asking(val summary: BackupSummary, val isRestoring: Boolean = false, val problem: ErrorName? = null) : BackupStep

    data class Restored(val report: RestoreReport) : BackupStep

    /** Before the [books] that wait for their PDF are forgotten. */
    data class AskingToForget(val books: Int) : BackupStep

    data class Failed(val task: BackupTask, val name: ErrorName) : BackupStep

    /** [file]: what became of the file it should have gone into. [isMade]: the backup itself was ready. */
    data class NotSaved(val name: ErrorName, val file: UnsavedFile, val isMade: Boolean) : BackupStep
}

interface BackupActions {
    /** [uri]: the file the system's dialog made. */
    fun save(uri: String)
    /** Reads the file and asks. */
    fun open(uri: String)
    fun restore(withSettings: Boolean)
    /** To [uri], as [save]: the older backup that a failed save had to keep. */
    fun saveOlder(uri: String)
    /** Asks before the books that wait for their PDF are forgotten. */
    fun askToForget()
    /** The answer was yes. */
    fun forgetWaiting()
    /** Ends a save or the reading of a file, also when another app doesn't answer. */
    fun cancel()
    /** The result or the question is closed. Not while it restores. */
    fun dismiss()
}

/**
 * "F11 A". One for the whole app, in its [work] scope: what has begun goes on when the person leaves Settings, and how it ended is
 * shown there until it is closed.
 */
class BackupWork(
    private val backups: BackupRepository,
    private val settings: SettingsStore,
    private val library: LibraryRepository,
    private val corrections: CorrectionRepository,
    private val playback: PlaybackController,
    /** On the main thread. */
    private val shownBooks: () -> Set<String>,
    /** The books on the screens may have other names now. */
    private val onRenamed: () -> Unit,
    /** Any of them can be a book that waited. */
    imports: Flow<ImportOutcome>,
    private val work: CoroutineScope,
) : BackupActions {
    private val state = MutableStateFlow<BackupStep>(BackupStep.Idle)
    val step: StateFlow<BackupStep> = state.asStateFlow()

    private val older = MutableStateFlow(false)
    /** A failed save had to keep the backup it should have replaced. */
    val hasOlder: StateFlow<Boolean> = older.asStateFlow()

    private val waitingCount = MutableStateFlow(0)
    /** Books of restored backups that wait for their PDF. */
    val waitingBooks: StateFlow<Int> = waitingCount.asStateFlow()

    private var running: Job? = null

    /** The one the question is about. */
    private var opened: OpenedBackup? = null

    init {
        work.launch { refreshOlder() }
        work.launch { refreshWaiting() }
        work.launch { imports.collect { refreshWaiting() } }
    }

    private suspend fun refreshOlder() {
        older.value = suspendRunCatching { backups.hasOlder() }.getOrDefault(older.value)
    }

    private suspend fun refreshWaiting() {
        waitingCount.value = suspendRunCatching { library.countWaiting() }.getOrDefault(waitingCount.value)
    }

    override fun save(uri: String) = run(BackupTask.Save) { BackupStep.Saved(backups.save(uri, BackupSettings.of(settings.settings.value))) }

    override fun saveOlder(uri: String) = run(BackupTask.SaveOlder) {
        backups.saveOlder(uri)
        BackupStep.OlderSaved
    }

    override fun open(uri: String) = run(BackupTask.Open) {
        val backup = backups.open(uri)
        opened = backup
        BackupStep.Asking(backup.summary)
    }

    override fun askToForget() {
        val books = waitingCount.value
        if (books > 0) state.update { if (it == BackupStep.Idle) BackupStep.AskingToForget(books) else it }
    }

    override fun forgetWaiting() {
        if (state.value !is BackupStep.AskingToForget) return
        run(BackupTask.ForgetWaiting) {
            try {
                library.forgetWaiting()
            } finally {
                refreshWaiting()
            }
            BackupStep.Idle
        }
    }

    private fun run(task: BackupTask, job: suspend () -> BackupStep) {
        if (state.value is BackupStep.Busy) return
        state.value = BackupStep.Busy(task)
        running = work.launch {
            val ended = try {
                job()
            } catch (error: BackupNotSaved) {
                BackupStep.NotSaved(error.name, error.file, error.isMade)
            } catch (error: LectriceError) {
                // Another app can answer a cancelled question with an error.
                if (isActive) BackupStep.Failed(task, error.name) else BackupStep.Idle
            }
            // Also after a cancelled save.
            withContext(NonCancellable) { refreshOlder() }
            state.value = ended
        }.also { it.invokeOnCompletion { state.update { step -> if (step is BackupStep.Busy) BackupStep.Idle else step } } }
    }

    override fun cancel() {
        val shown = state.updateAndGet { if (it is BackupStep.Busy) it.copy(isCancelling = true) else it }
        if (shown is BackupStep.Busy) running?.cancel()
    }

    override fun restore(withSettings: Boolean) {
        val asked = state.value as? BackupStep.Asking ?: return
        val backup = opened ?: return
        if (asked.isRestoring) return
        state.value = asked.copy(isRestoring = true, problem = null)
        val shown = shownBooks()
        val takesSettings = withSettings && backup.summary.hasSettings
        work.launch {
            val ended = try {
                val report = backups.restore(backup, takesSettings, shown + setOfNotNull(playback.state.value.documentId))
                report.settings?.let(::use)
                BackupStep.Restored(report)
            } catch (error: LectriceError) {
                asked.copy(isRestoring = false, problem = error.name)
            }
            // A restore that failed half-way can have changed them, too.
            showNames()
            if (takesSettings) corrections.onRestored()
            state.value = ended
            refreshWaiting()
        }
    }

    /** The open book follows the settings by itself, except for what is read aloud. */
    private fun use(restored: BackupSettings) {
        settings.update(restored::applyTo)
        playback.setReadAloud(settings.settings.value.readAloud)
    }

    /** The backup can have given any book another name. */
    private suspend fun showNames() {
        val now = playback.state.value
        for (documentId in setOfNotNull(now.documentId, now.onItsWay?.documentId, playback.waiting.value?.documentId)) {
            suspendRunCatching { library.overview(documentId) }.onSuccess { playback.retitle(documentId, it.summary.title) }
        }
        onRenamed()
    }

    override fun dismiss() {
        val shown = state.value
        if (shown is BackupStep.Busy || (shown as? BackupStep.Asking)?.isRestoring == true) return
        opened = null
        state.value = BackupStep.Idle
    }
}
