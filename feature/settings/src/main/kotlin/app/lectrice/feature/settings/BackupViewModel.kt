package app.lectrice.feature.settings

import androidx.lifecycle.ViewModel
import app.lectrice.core.model.BackupRepository
import app.lectrice.core.model.BackupSettings
import app.lectrice.core.model.BackupSummary
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.OpenedBackup
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.RestoreReport
import app.lectrice.core.model.SavedBackup
import app.lectrice.core.model.SettingsStore
import app.lectrice.core.model.suspendRunCatching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class BackupTask { Save, Open, Restore }

/** What Settings → Backup shows over the page, or does. */
sealed interface BackupStep {
    data object Idle : BackupStep

    data class Busy(val task: BackupTask) : BackupStep

    data class Saved(val backup: SavedBackup) : BackupStep

    /** Nothing is changed yet. [problem]: why the last try didn't work; the question stays open for another. */
    data class Asking(val summary: BackupSummary, val isRestoring: Boolean = false, val problem: ErrorName? = null) : BackupStep

    data class Restored(val report: RestoreReport) : BackupStep

    data class Failed(val task: BackupTask, val name: ErrorName) : BackupStep
}

interface BackupActions {
    /** [uri]: the file the system's dialog made. */
    fun save(uri: String)
    /** Reads the file and asks. */
    fun open(uri: String)
    fun restore(withSettings: Boolean)
    /** The result or the question is closed. Not while it restores. */
    fun dismiss()
}

/** "F11 A". [work] outlives the screen: a restore that has begun also puts its settings to use when the person leaves. */
class BackupViewModel(
    private val backups: BackupRepository,
    private val settings: SettingsStore,
    private val library: LibraryRepository,
    private val playback: PlaybackController,
    private val work: CoroutineScope,
) : ViewModel(), BackupActions {
    private val state = MutableStateFlow<BackupStep>(BackupStep.Idle)
    val step: StateFlow<BackupStep> = state.asStateFlow()

    /** The one the question is about. */
    private var opened: OpenedBackup? = null

    override fun save(uri: String) = run(BackupTask.Save) { BackupStep.Saved(backups.save(uri, BackupSettings.of(settings.settings.value))) }

    override fun open(uri: String) = run(BackupTask.Open) {
        val backup = backups.open(uri)
        opened = backup
        BackupStep.Asking(backup.summary)
    }

    private fun run(task: BackupTask, job: suspend () -> BackupStep) {
        if (state.value is BackupStep.Busy) return
        state.value = BackupStep.Busy(task)
        work.launch {
            state.value = try {
                job()
            } catch (error: LectriceError) {
                BackupStep.Failed(task, error.name)
            }
        }
    }

    override fun restore(withSettings: Boolean) {
        val asked = state.value as? BackupStep.Asking ?: return
        val backup = opened ?: return
        if (asked.isRestoring) return
        state.value = asked.copy(isRestoring = true, problem = null)
        work.launch {
            state.value = try {
                val openBookId = playback.state.value.documentId
                val report = backups.restore(backup, withSettings && backup.summary.hasSettings, openBookId)
                report.settings?.let(::use)
                openBookId?.let { showName(it) }
                BackupStep.Restored(report)
            } catch (error: LectriceError) {
                asked.copy(isRestoring = false, problem = error.name)
            }
        }
    }

    /** The open book follows the settings by itself, except for what is read aloud. */
    private fun use(restored: BackupSettings) {
        settings.update(restored::applyTo)
        playback.setReadAloud(settings.settings.value.readAloud)
    }

    /** The backup can have given the open book another name. */
    private suspend fun showName(documentId: String) {
        suspendRunCatching { library.summary(documentId) }.onSuccess { playback.retitle(documentId, it.title) }
    }

    override fun dismiss() {
        val shown = state.value
        if (shown is BackupStep.Busy || (shown as? BackupStep.Asking)?.isRestoring == true) return
        opened = null
        state.value = BackupStep.Idle
    }
}
