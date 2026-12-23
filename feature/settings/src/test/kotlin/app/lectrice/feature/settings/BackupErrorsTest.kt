package app.lectrice.feature.settings

import app.lectrice.core.model.ErrorName
import org.junit.Assert.assertEquals
import org.junit.Test

class BackupErrorsTest {
    @Test
    fun `each way a backup can fail has a text of its own`() {
        val named = listOf(ErrorName.BackupInvalid, ErrorName.BackupTooNew, ErrorName.FileUnreadable, ErrorName.StorageFull, ErrorName.StorageFailed, ErrorName.Internal)
        assertEquals(named.size, named.map { it.backupMessage() }.toSet().size)
    }
}
