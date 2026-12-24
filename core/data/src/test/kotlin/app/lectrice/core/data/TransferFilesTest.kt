package app.lectrice.core.data

import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TransferFilesTest {
    @get:Rule val folder = TemporaryFolder()

    private val carried by lazy { File(folder.root, "carried") }
    private val own by lazy { File(folder.root, "own") }

    /** As at a new start of the app. */
    private fun files() = TransferFiles(carried, own)

    /** What the system brings to a new phone: the folder, and nothing else. */
    private fun arrive(bytes: ByteArray) {
        carried.mkdirs()
        File(carried, "lectrice-backup.json").writeBytes(bytes)
    }

    @Test
    fun `another phone's file is there until it is settled`() {
        assertEquals("a phone of its own", false, files().hasArrived)
        arrive(byteArrayOf(1, 2, 3))
        assertEquals(true, files().hasArrived)
        assertArrayEquals(byteArrayOf(1, 2, 3), files().take(MAX))
        files().settle()
        assertEquals(false, files().hasArrived)
    }

    @Test
    fun `this phone's own file never passes for another's, and is the only one that is carried`() {
        files().write(byteArrayOf(1))
        files().write(byteArrayOf(2, 2))
        assertEquals(false, files().hasArrived)
        assertEquals(listOf("lectrice-backup.json"), carried.list().orEmpty().toList())
        assertArrayEquals(byteArrayOf(2, 2), File(carried, "lectrice-backup.json").readBytes())
    }

    @Test
    fun `a first start without a file is a start of its own, so one that comes later is left alone`() {
        files().settle()
        arrive(byteArrayOf(1))
        assertEquals(false, files().hasArrived)
    }

    @Test
    fun `a file that ends the app each time is given up`() {
        arrive(byteArrayOf(1))
        repeat(3) {
            assertEquals(true, files().hasArrived)
            files().take(MAX)
        }
        assertEquals(false, files().hasArrived)
    }

    @Test
    fun `whatever else is in the folder goes`() {
        File(carried, "more/of it").mkdirs()
        arrive(byteArrayOf(1))
        files().settle()
        assertEquals(listOf("lectrice-backup.json"), carried.list().orEmpty().toList())

        File(carried, "lectrice-backup.json").delete()
        File(carried, "lectrice-backup.json/in the way").mkdirs()
        files().write(byteArrayOf(2))
        assertArrayEquals(byteArrayOf(2), files().written(MAX))
    }

    @Test
    fun `only this phone's own file is one that was written`() {
        arrive(byteArrayOf(1))
        assertEquals(null, files().written(MAX))
        files().write(byteArrayOf(2, 2))
        assertArrayEquals(byteArrayOf(2, 2), files().written(MAX))
        assertEquals(null, files().written(1))
    }

    @Test
    fun `a file larger than any backup isn't read`() {
        arrive(ByteArray(MAX.toInt() + 1))
        assertEquals(ErrorName.BackupInvalid, assertThrows(LectriceError::class.java) { files().take(MAX) }.name)
    }

    @Test
    fun `a write that fails leaves the file as it was, and nothing half beside it`() {
        files().write(byteArrayOf(1))
        // No copy can be made where a folder has its name.
        File(own, "copy.partial/in the way").mkdirs()
        assertEquals(ErrorName.StorageFailed, assertThrows(LectriceError::class.java) { files().write(byteArrayOf(2)) }.name)
        assertArrayEquals(byteArrayOf(1), File(carried, "lectrice-backup.json").readBytes())
        assertEquals(1, carried.list().orEmpty().size)
    }

    private companion object {
        const val MAX = 1_000L
    }
}
