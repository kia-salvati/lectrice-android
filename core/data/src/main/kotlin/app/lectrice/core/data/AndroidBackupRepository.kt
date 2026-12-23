package app.lectrice.core.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import app.lectrice.core.model.BackupRepository
import app.lectrice.core.model.BackupSettings
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.OpenedBackup
import app.lectrice.core.model.RestoreReport
import app.lectrice.core.model.SavedBackup
import app.lectrice.core.model.suspendRunCatching
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.lectrice_ffi.maxBackupBytes
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * Backups in files the reader picked in the system's dialogs. The core makes the file and judges the ones that come in; here
 * they are only carried, and no name or path of one is logged.
 */
class AndroidBackupRepository(context: Context, private val core: RustCore, private val appVersion: String) : BackupRepository {
    private val resolver: ContentResolver = context.applicationContext.contentResolver

    override suspend fun save(uri: String, settings: BackupSettings): SavedBackup {
        val target = Uri.parse(uri)
        try {
            val made = core.call("make_backup") { it.makeBackup(Mappers.record(settings), appVersion) }
            withContext(Dispatchers.IO) { write(target, made.bytes) }
            return Mappers.savedBackup(made)
        } catch (error: LectriceError) {
            // The system's dialog has made the file already.
            withContext(Dispatchers.IO) { suspendRunCatching { DocumentsContract.deleteDocument(resolver, target) } }
            throw error
        }
    }

    /** "wt": over an older backup nothing of it may stay behind the new one. */
    private fun write(target: Uri, bytes: ByteArray) = try {
        val output = resolver.openOutputStream(target, "wt") ?: throw LectriceError(ErrorName.StorageFailed)
        output.use { it.write(bytes) }
    } catch (error: IOException) {
        throw LectriceError(if (CoreLibraryRepository.isOutOfSpace(error)) ErrorName.StorageFull else ErrorName.StorageFailed, error)
    } catch (error: RuntimeException) {
        // Another app's provider can answer with any exception.
        throw LectriceError(ErrorName.StorageFailed, error)
    }

    override suspend fun open(uri: String): OpenedBackup {
        val bytes = withContext(Dispatchers.IO) { read(Uri.parse(uri)) }
        return OpenedBackup(core.call("inspect_backup") { Mappers.backupSummary(it.inspectBackup(bytes)) }, bytes)
    }

    private fun read(source: Uri): ByteArray = try {
        val input = resolver.openInputStream(source) ?: throw LectriceError(ErrorName.FileUnreadable)
        val bytes = ByteArrayOutputStream()
        input.use { CappedCopy.copy(it, bytes, maxBackupBytes().toLong()) }
        bytes.toByteArray()
    } catch (error: TooLargeException) {
        throw LectriceError(ErrorName.BackupInvalid, error)
    } catch (error: IOException) {
        throw LectriceError(ErrorName.FileUnreadable, error)
    } catch (error: RuntimeException) {
        throw LectriceError(ErrorName.FileUnreadable, error)
    }

    override suspend fun restore(backup: OpenedBackup, withSettings: Boolean, openBookId: String?): RestoreReport =
        core.call("restore_backup") { Mappers.restoreReport(it.restoreBackup(backup.bytes, withSettings, openBookId)) }
}
