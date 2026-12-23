package app.lectrice.feature.settings

import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.UnsavedFile
import org.junit.Assert.assertEquals
import org.junit.Test

class BackupErrorsTest {
    private fun texts(task: BackupTask, vararg names: ErrorName) = names.map { it.backupMessage(task) }.toSet()

    @Test
    fun `each way a backup can fail has a text of its own`() {
        val opening = texts(BackupTask.Open, ErrorName.BackupInvalid, ErrorName.BackupTooNew, ErrorName.FileUnreadable, ErrorName.Internal)
        val saving = texts(BackupTask.Save, ErrorName.StorageFull, ErrorName.StorageFailed)
        val restoring = texts(BackupTask.Restore, ErrorName.StorageFull, ErrorName.StorageFailed)
        assertEquals(8, (opening + saving + restoring).size)
    }

    @Test
    fun `each task that can fail has a title of its own`() {
        assertEquals(3, listOf(BackupTask.Save, BackupTask.Open, BackupTask.ForgetWaiting).map { it.failedTitle() }.toSet().size)
    }

    @Test
    fun `a failed save says why, and what became of the file`() {
        fun messages(name: ErrorName, file: UnsavedFile, isMade: Boolean = true) = BackupStep.NotSaved(name, file, isMade).messages()
        assertEquals(listOf(R.string.backup_error_storage_full), messages(ErrorName.StorageFull, UnsavedFile.Gone))
        assertEquals(listOf(R.string.backup_error_storage, R.string.backup_file_unchanged), messages(ErrorName.StorageFailed, UnsavedFile.Unchanged))
        assertEquals(listOf(R.string.backup_error_cancelled, R.string.backup_file_kept), messages(ErrorName.RequestCancelled, UnsavedFile.Kept))
        assertEquals("the file wasn't the problem", listOf(R.string.backup_error_make, R.string.backup_file_unchanged), messages(ErrorName.StorageFailed, UnsavedFile.Unchanged, isMade = false))
    }
}
