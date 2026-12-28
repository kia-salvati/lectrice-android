package app.lectrice.core.data

import android.content.Context
import app.lectrice.core.model.BackupSettings
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.TransferRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import uniffi.lectrice_ffi.maxBackupBytes
import java.io.File

/** The core makes the file and judges the one that came in, as for the backups made by hand ([AndroidBackupRepository]). */
class AndroidTransferRepository(context: Context, private val core: RustCore, private val appVersion: String) : TransferRepository {
    private val files = TransferFiles(File(context.filesDir, CARRIED_DIR), File(context.noBackupFilesDir, CARRIED_DIR))

    override val hasArrived: Boolean get() = files.hasArrived

    override val changes: StateFlow<Long> get() = core.changes

    override suspend fun restore(): BackupSettings? = onFiles("restore") {
        val bytes = files.take(maxBackupBytes().toLong())
        val report = core.blocking("restore_backup") { Mappers.restoreReport(it.restoreBackup(bytes, withSettings = true, openBooks = emptyList())) }
        Log.i(SCOPE, "another phone's file restored waiting=${report.booksWaiting} skipped=${report.booksSkipped}")
        report.settings
    }

    override suspend fun settle() = onFiles("settle") { files.settle() }

    override suspend fun write(settings: BackupSettings) = onFiles("write") {
        val made = core.blocking("make_backup") { it.makeBackup(Mappers.record(settings), appVersion, previous = files.written(maxBackupBytes().toLong())) }
        files.write(made.bytes)
        Log.i(SCOPE, "file for a new phone written books=${made.books} bytes=${made.bytes.size}")
    }

    private suspend fun <T> onFiles(name: String, block: () -> T): T = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (error: LectriceError) {
            Log.w(SCOPE, "$name failed: ${error.name}")
            throw error
        }
    }

    companion object {
        /** `res/xml/data_extraction_rules.xml` names it. */
        const val CARRIED_DIR = "new-phone"
        private const val SCOPE = "Transfer"
    }
}
