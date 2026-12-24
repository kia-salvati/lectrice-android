package app.lectrice.core.data

import app.lectrice.core.model.UnsavedNote
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

class ReservedNotesFileTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val files get() = folder.root.listFiles().orEmpty().sortedBy { it.name }

    private fun note(text: String, base: String? = null) = UnsavedNote("5e".repeat(32), 7, text, base)

    private fun File.texts() = ReservedNotesFile(this).read().map { it.text }

    @Test
    fun `notes come back after a restart, also without a base, and nothing is there at first`() {
        assertEquals(emptyList<String>(), folder.root.texts())
        ReservedNotesFile(folder.root).write(listOf(note("Ask 🐦\nthem", base = "Older"), note("Lamp")))
        val read = ReservedNotesFile(folder.root).read()
        assertEquals(listOf("Ask 🐦\nthem" to "Older", "Lamp" to null), read.map { it.text to it.base })
        assertEquals(7 to "5e".repeat(32), read.first().run { sentenceId to documentId })
    }

    @Test
    fun `the room is taken beforehand, and five of the longest notes need no more`() {
        val file = ReservedNotesFile(folder.root)
        file.reserve()
        val before = files.map { it.length() }
        val long = "🐦".repeat(1_000)
        repeat(3) { file.write(List(5) { note(long, base = long) }) }
        file.reserve()
        assertArrayEquals(before.toLongArray(), files.map { it.length() }.toLongArray())
        assertEquals(5, folder.root.texts().size)
    }

    @Test
    fun `one that was cut off in the middle leaves the one before`() {
        val file = ReservedNotesFile(folder.root).apply { reserve() }
        file.write(listOf(note("first")))
        val between = files.map { it.readBytes() }
        file.write(listOf(note("second")))
        assertEquals(listOf("second"), folder.root.texts())
        val written = files.single { f -> between.none { it.contentEquals(f.readBytes()) } }
        RandomAccessFile(written, "rw").use { it.seek(20); it.write(byteArrayOf(1, 2, 3)) }
        assertEquals(listOf("first"), folder.root.texts())
        RandomAccessFile(written, "rw").use { it.setLength(5) }
        assertEquals(listOf("first"), folder.root.texts())
        ReservedNotesFile(folder.root).write(listOf(note("third")))
        assertEquals(listOf("third"), folder.root.texts())
    }

    @Test
    fun `nothing of a saved note stays on the phone`() {
        val file = ReservedNotesFile(folder.root).apply { reserve() }
        file.write(listOf(note("Zanzibar")))
        file.write(listOf(note("Zanzibar"), note("Lamp")))
        file.write(emptyList())
        for (f in files) assertFalse("Zanzibar" in f.readBytes().decodeToString())
    }
}
