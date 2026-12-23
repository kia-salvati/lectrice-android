package app.lectrice.feature.library

import app.lectrice.core.model.ErrorName
import org.junit.Assert.assertEquals
import org.junit.Test

class SnackbarTextTest {
    /** Everything that linking a picked or sent file can end in. */
    @Test
    fun `each reason why an audiobook file can't be linked has words of its own`() {
        val reasons = listOf(ErrorName.AudiobookUnreadable, ErrorName.AudiobookOtherBook, ErrorName.FileUnreadable, ErrorName.UploadTooLarge, ErrorName.StorageFull)

        val texts = reasons.map(::snackbarText)

        assertEquals(reasons.size, (texts - R.string.library_error_other).distinct().size)
    }
}
