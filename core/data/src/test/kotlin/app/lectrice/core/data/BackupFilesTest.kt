package app.lectrice.core.data

import app.lectrice.core.model.BackupNotSaved
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.UnsavedFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException

class BackupFilesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val older = ByteArray(1_590) { 'o'.code.toByte() }
    private val newer = ByteArray(2_000) { 'n'.code.toByte() }
    private val full = IOException("write failed: ENOSPC (No space left on device)")

    private var clock = 1_000L
    private val files by lazy { BackupFiles(File(folder.root, "kept"), maxBytes = 10_000, TEST_LIMITS, TEST_LIMITS) { clock++ } }

    private fun save(file: PickedFile, stopped: () -> Boolean = { false }, make: () -> ByteArray = { newer }) = files.save(file, stopped, make)

    private fun failed(file: PickedFile, stopped: () -> Boolean = { false }, make: () -> ByteArray = { newer }): BackupNotSaved =
        assertThrows(BackupNotSaved::class.java) { save(file, stopped, make) }

    @Test
    fun `a new file and an older backup both take the new one, and nothing is left in the app`() {
        for (file in listOf(FakePickedFile(), FakePickedFile(older))) {
            save(file)
            assertArrayEquals(newer, file.content)
        }
        assertNull(files.kept())
        assertEquals(emptyList<String>(), File(folder.root, "kept").list().orEmpty().toList())
    }

    @Test
    fun `a backup that can't be made leaves the older one untouched`() {
        val file = FakePickedFile(older)
        val error = failed(file) { throw LectriceError(ErrorName.StorageFailed) }
        assertArrayEquals(older, file.content)
        assertEquals(0, file.writes)
        assertEquals(UnsavedFile.Unchanged to false, error.file to error.isMade)
    }

    @Test
    fun `the empty file of the dialog goes when there is no backup for it`() {
        val notMade = FakePickedFile()
        assertEquals(UnsavedFile.Gone, failed(notMade) { throw LectriceError(ErrorName.StorageFailed) }.file)
        assertNull(notMade.content)

        val halfWritten = FakePickedFile().apply { failingWrites += full }
        val error = failed(halfWritten)
        assertEquals(ErrorName.StorageFull to UnsavedFile.Gone, error.name to error.file)
        assertNull(halfWritten.content)
    }

    @Test
    fun `an older backup is put back when the new one doesn't fit`() {
        val file = FakePickedFile(older).apply { failingWrites += full }
        val error = failed(file)
        assertArrayEquals(older, file.content)
        assertEquals(ErrorName.StorageFull to UnsavedFile.Unchanged, error.name to error.file)
        assertNull(files.kept())
    }

    @Test
    fun `an older backup that can't be put back is kept in the app, until a backup is saved`() {
        val file = FakePickedFile(older).apply { failingWrites += listOf(full, full) }
        assertEquals(UnsavedFile.Kept, failed(file).file)
        assertArrayEquals(older, files.kept()?.readBytes())

        // Another try fails as well: what is offered is still the backup, not the half file it left.
        file.failingWrites += listOf(full, full)
        failed(file)
        assertArrayEquals(older, files.kept()?.readBytes())

        save(file)
        files.dropKept()
        assertArrayEquals(newer, file.content)
        assertNull(files.kept())
    }

    @Test
    fun `any exception of the other app counts, not only errors of files`() {
        val file = FakePickedFile(older).apply { failingWrites += SecurityException("no") }
        assertEquals(ErrorName.StorageFailed to UnsavedFile.Unchanged, failed(file).let { it.name to it.file })
        assertArrayEquals(older, file.content)
    }

    @Test
    fun `a file that can't be read is not overwritten`() {
        val refused = FakePickedFile(older).apply { failingRead = SecurityException("no") }
        val brokenOff = FakePickedFile().apply { reportedSize = 1_590 }
        val tooLarge = FakePickedFile(ByteArray(10_001))
        for (file in listOf(refused, brokenOff, tooLarge)) {
            assertEquals(UnsavedFile.Unchanged, failed(file).file)
            assertEquals(0, file.writes)
        }
        assertEquals(10_001, tooLarge.content?.size)
    }

    @Test
    fun `without room for the copy the older backup isn't touched`() {
        File(folder.root, "kept").writeText("a file where the folder should be")
        val file = FakePickedFile(older)
        assertEquals(UnsavedFile.Unchanged, failed(file).file)
        assertEquals(0, file.writes)
    }

    @Test
    fun `an app that never answers ends the save, and the older backup is safe in Lectrice`() {
        val file = FakePickedFile(older).apply { hangsOnWrite = true }
        assertEquals(ErrorName.StorageFailed to UnsavedFile.Kept, failed(file).let { it.name to it.file })
        assertArrayEquals(older, files.kept()?.readBytes())
    }

    @Test
    fun `cancelling ends a save that hangs, before and while the file is written`() {
        val reading = FakePickedFile(older).apply { hangsOnRead = true }
        assertThrows(CancellationException::class.java) { save(reading, stopped = { true }) { newer } }
        assertEquals(0, reading.writes)

        val writing = FakePickedFile(older).apply { hangsOnWrite = true }
        assertEquals(ErrorName.RequestCancelled to UnsavedFile.Kept, failed(writing, stopped = { writing.writes > 0 }).let { it.name to it.file })
        assertArrayEquals(older, files.kept()?.readBytes())
    }

    @Test
    fun `opening a backup ends without an answer, when cancelled, and past the size of any backup`() {
        val hanging = FakePickedFile(older).apply { hangsOnRead = true }
        assertEquals(ErrorName.FileUnreadable, assertThrows(LectriceError::class.java) { files.read(hanging) { false } }.name)
        assertThrows(CancellationException::class.java) { files.read(hanging) { true } }
        assertEquals(ErrorName.BackupInvalid, assertThrows(LectriceError::class.java) { files.read(FakePickedFile(ByteArray(10_001))) { false } }.name)
        assertArrayEquals(older, files.read(FakePickedFile(older)) { false })
    }
}
