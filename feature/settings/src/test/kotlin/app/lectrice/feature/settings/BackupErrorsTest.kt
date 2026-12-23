package app.lectrice.feature.settings

import app.lectrice.core.model.ErrorName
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
}
