package app.lectrice.core.data

import app.lectrice.core.model.CopyNotSaved
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch

/** A PDF that comes in and an audiobook that goes out. */
class PickedCopiesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val bytes = ByteArray(200_000) { it.toByte() }

    /** Gives a little, then nothing more, as a cloud folder without a network does. */
    private class Stalling : InputStream() {
        private var given = false

        override fun read(): Int = throw IOException("not used")

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (given) CountDownLatch(1).await()
            given = true
            return minOf(length, 100)
        }
    }

    private fun copyPdf(stopped: () -> Boolean = { false }, maxBytes: Long = 1_000_000, open: () -> InputStream?): File =
        File(folder.root, "import/copy.pdf").also { PdfCopy.copy(it, maxBytes, stopped, TEST_LIMITS, open) }

    private fun pdfError(maxBytes: Long = 1_000_000, open: () -> InputStream?): ErrorName = assertThrows(LectriceError::class.java) { copyPdf(maxBytes = maxBytes, open = open) }.name

    @Test
    fun `a PDF is copied whole, and no larger than allowed`() {
        assertArrayEquals(bytes, copyPdf { ByteArrayInputStream(bytes) }.readBytes())
        assertEquals(ErrorName.UploadTooLarge, pdfError(maxBytes = 100_000) { ByteArrayInputStream(bytes) })
        assertEquals(ErrorName.FileUnreadable, pdfError { throw SecurityException("no") })
        assertEquals(ErrorName.FileUnreadable, pdfError { null })
    }

    @Test
    fun `an import ends when the other app never opens the PDF or stops in the middle`() {
        assertEquals(ErrorName.FileUnreadable, pdfError { CountDownLatch(1).await(); null })
        assertEquals(ErrorName.FileUnreadable, pdfError { Stalling() })
    }

    @Test
    fun `a cancelled import doesn't wait for the other app`() {
        assertThrows(CancellationException::class.java) { copyPdf(stopped = { true }) { CountDownLatch(1).await(); null } }
        assertThrows(CancellationException::class.java) { copyPdf(stopped = { true }) { Stalling() } }
    }

    private fun exportError(file: PickedFile, open: () -> InputStream? = { ByteArrayInputStream(bytes) }): CopyNotSaved =
        assertThrows(CopyNotSaved::class.java) { ExportCopy.copy(open, file, TEST_LIMITS) }

    @Test
    fun `an export that is gone leaves the older file as it was`() {
        for (open in listOf<() -> InputStream?>({ null }, { throw IOException("gone") })) {
            val file = FakePickedFile(byteArrayOf(1))
            assertEquals(false, exportError(file, open).isFileDamaged)
            assertEquals(0, file.writes)
        }
    }

    @Test
    fun `a failed copy deletes only a file that was new, and says when an older one is damaged`() {
        val full = IOException("ENOSPC")
        val new = FakePickedFile().apply { failingWrites += full }
        assertEquals(ErrorName.StorageFull to false, exportError(new).let { it.name to it.isFileDamaged })
        assertNull(new.content)

        val overwritten = FakePickedFile(byteArrayOf(1)).apply { failingWrites += full }
        assertEquals(true, exportError(overwritten).isFileDamaged)
        assertEquals(true, overwritten.content != null)

        val hanging = FakePickedFile(byteArrayOf(1)).apply { hangsOnWrite = true }
        assertEquals(true, exportError(hanging).isFileDamaged)
    }

    @Test
    fun `a copy replaces the whole older file`() {
        val file = FakePickedFile(ByteArray(500_000))
        ExportCopy.copy({ ByteArrayInputStream(bytes) }, file, TEST_LIMITS)
        assertArrayEquals(bytes, file.content)
    }
}
