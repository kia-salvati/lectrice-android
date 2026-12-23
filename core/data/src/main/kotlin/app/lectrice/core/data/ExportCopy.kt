package app.lectrice.core.data

import app.lectrice.core.model.CopyNotSaved
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import java.io.IOException
import java.io.InputStream

/**
 * "Save as…" for a finished export. Another rule than for backups ([BackupFiles]): an audiobook is too large to keep what it is
 * saved over, and the export itself stays in the app. So a failure is told as it is, and only a file that was new is deleted.
 */
object ExportCopy {
    /** Throws [CopyNotSaved]. [open]: the export; it is opened before [file] is touched. */
    fun copy(open: () -> InputStream?, file: PickedFile, limits: ForeignLimits = ForeignLimits.SMALL_FILE) {
        val source = try {
            open()
        } catch (error: Exception) {
            throw CopyNotSaved(ErrorName.ExportNotReady, isFileDamaged = false, error)
        } ?: throw CopyNotSaved(ErrorName.ExportNotReady, isFileDamaged = false)
        source.use {
            val isNew = isEmpty(file, limits)
            try {
                ForeignOutput.open(limits, stopped = { false }, file::output).use { output -> source.copyTo(output, BUFFER_BYTES) }
            } catch (error: Exception) {
                // Another app's provider can answer with any exception.
                if (isNew) runCatching { ForeignCalls.await(limits.openMs, call = file::delete) }
                val name = if (error is IOException && CoreLibraryRepository.isOutOfSpace(error)) ErrorName.StorageFull else ErrorName.StorageFailed
                throw CopyNotSaved(name, isFileDamaged = !isNew, error)
            }
        }
    }

    /** False also when nobody can tell: then the file isn't deleted. */
    private fun isEmpty(file: PickedFile, limits: ForeignLimits): Boolean = runCatching {
        val first = ForeignInput.open(limits, { false }, file::input)?.use { it.read() } ?: return false
        first < 0 && (ForeignCalls.await(ForeignCalls.QUESTION_MS, call = file::size) ?: 0) == 0L
    }.getOrDefault(false)

    private const val BUFFER_BYTES = 1 shl 16
}
