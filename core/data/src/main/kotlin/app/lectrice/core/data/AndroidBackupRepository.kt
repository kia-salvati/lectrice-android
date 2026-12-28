package app.lectrice.core.data

import android.content.Context
import android.net.Uri
import app.lectrice.core.model.BackupRepository
import app.lectrice.core.model.BackupSettings
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.OpenedBackup
import app.lectrice.core.model.RestoreReport
import app.lectrice.core.model.SavedBackup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import uniffi.lectrice_ffi.MadeBackupRecord
import uniffi.lectrice_ffi.maxBackupBytes
import java.io.File

/**
 * Backups in files the reader picked in the system's dialogs. The core makes the file and judges the ones that come in; here
 * they are only carried, and no name or path of one is logged.
 */
class AndroidBackupRepository(context: Context, private val core: RustCore, private val appVersion: String) : BackupRepository {
    private val resolver = context.applicationContext.contentResolver
    private val files by lazy { BackupFiles(File(context.applicationContext.noBackupFilesDir, KEPT_DIR), maxBackupBytes().toLong()) }

    override suspend fun save(uri: String, settings: BackupSettings): SavedBackup = carry { stopped ->
        lateinit var made: MadeBackupRecord
        files.save(file(uri), stopped) {
            made = core.blocking("make_backup") { it.makeBackup(Mappers.record(settings), appVersion, previous = null) }
            made.bytes
        }
        files.dropKept()
        Mappers.savedBackup(made)
    }

    override suspend fun hasOlder(): Boolean = withContext(Dispatchers.IO) { files.kept() != null }

    override suspend fun saveOlder(uri: String) = carry { stopped ->
        val older = files.kept() ?: throw LectriceError(ErrorName.StorageFailed)
        files.save(file(uri), stopped, older::readBytes)
        older.delete()
        Unit
    }

    override suspend fun open(uri: String): OpenedBackup {
        val bytes = carry { stopped -> files.read(file(uri), stopped) }
        return OpenedBackup(core.call("inspect_backup") { Mappers.backupSummary(it.inspectBackup(bytes)) }, bytes)
    }

    override suspend fun restore(backup: OpenedBackup, withSettings: Boolean, openBookId: String?): RestoreReport =
        core.change("restore_backup") { Mappers.restoreReport(it.restoreBackup(backup.bytes, withSettings, listOfNotNull(openBookId))) }

    private fun file(uri: String) = ResolverFile(resolver, Uri.parse(uri))

    /** A cancelled [block] stops waiting for the other app, but still tidies up. */
    private suspend fun <T> carry(block: (stopped: () -> Boolean) -> T): T {
        val job = currentCoroutineContext().job
        return withContext(NonCancellable + Dispatchers.IO) { block { !job.isActive } }
    }

    private companion object {
        const val KEPT_DIR = "older-backups"
    }
}
