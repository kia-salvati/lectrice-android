package app.lectrice.feature.reader

import app.lectrice.core.model.ErrorName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ReaderErrorsTest {
    @Test
    fun `a page that isn't shown says why`() {
        val named = listOf(ErrorName.DocumentNotFound, ErrorName.PdfReadFailed, ErrorName.PdfInvalid, ErrorName.PdfEncrypted, ErrorName.PdfReaderMissing, ErrorName.NotEnoughMemory, ErrorName.Internal)
        assertEquals(named.size, named.map { it.pageMessage() }.toSet().size)
        assertEquals("whatever ended the worker was the PDF", ErrorName.PdfReadFailed.pageMessage(), ErrorName.PdfTooComplex.pageMessage())
    }

    @Test
    fun `whatever meets damaged data says how to repair it`() {
        assertEquals(setOf(R.string.reader_snack_book_damaged), ErrorName.DocumentDamaged.run { setOf(pageMessage(), bookmarkMessage(), noteMessage(), exportMessage()) })
    }

    @Test
    fun `a damaged copy of the PDF offers no try that can't help`() {
        assertEquals("the book has the page, so its copy has lost it", ErrorName.PdfInvalid.pageMessage(), ErrorName.PageNotFound.pageMessage())
        assertEquals(listOf(false, false, true, true), listOf(ErrorName.PdfInvalid, ErrorName.PageNotFound, ErrorName.NotEnoughMemory, ErrorName.PdfReadFailed).map { it.canTryPageAgain() })
    }

    @Test
    fun `an export without a voice says what to do`() = assertEquals(R.string.export_snack_no_voice, ErrorName.SpeechEngineUnavailable.exportMessage())

    @Test
    fun `a bookmark on a full phone says that it wasn't saved`() = assertEquals(R.string.bookmark_error_space, ErrorName.StorageFull.bookmarkMessage())

    @Test
    fun `a note that isn't saved says why`() {
        val named = listOf(ErrorName.StorageFull, ErrorName.TooManyBookmarks, ErrorName.DocumentDamaged, ErrorName.StorageFailed)
        assertEquals(named.size, named.map { it.noteMessage() }.toSet().size)
    }

    @Test
    fun `a full list of bookmarks has a text of its own`() = assertNotEquals(ErrorName.Internal.bookmarkMessage(), ErrorName.TooManyBookmarks.bookmarkMessage())
}
