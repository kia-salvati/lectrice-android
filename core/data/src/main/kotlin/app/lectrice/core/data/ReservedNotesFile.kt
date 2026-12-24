package app.lectrice.core.data

import app.lectrice.core.model.UnsavedNote
import app.lectrice.core.model.UnsavedNotesFile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.zip.CRC32

/**
 * Notes that couldn't be saved, most often because the phone is full. So the room for them is taken beforehand ([reserve]) and only
 * written over. Two files take turns: one that was cut off in the middle leaves the other as it was.
 */
class ReservedNotesFile(private val folder: File) : UnsavedNotesFile {
    private class Slot(val number: Long, val notes: List<UnsavedNote>)

    private val files = listOf("a", "b").map { File(folder, "unsaved-notes-$it") }
    private var last = 0L

    /** While the phone still has room. */
    @Synchronized
    fun reserve() {
        folder.mkdirs()
        files.filter { it.length() < ROOM_BYTES }.forEach { file ->
            RandomAccessFile(file, "rwd").use {
                it.seek(it.length())
                it.write(ByteArray((ROOM_BYTES - it.length()).toInt()))
            }
        }
    }

    @Synchronized
    override fun read(): List<UnsavedNote> {
        val newest = files.mapNotNull(::readSlot).maxByOrNull { it.number } ?: return emptyList()
        last = newest.number
        return newest.notes
    }

    @Synchronized
    override fun write(notes: List<UnsavedNote>) {
        folder.mkdirs()
        // Once all are saved, nothing of them stays in either file.
        repeat(if (notes.isEmpty()) files.size else 1) { writeNext(notes) }
    }

    private fun writeNext(notes: List<UnsavedNote>) {
        val number = maxOf(last, files.mapNotNull(::readSlot).maxOfOrNull { it.number } ?: 0) + 1
        val content = encode(number, notes)
        RandomAccessFile(files[(number % files.size).toInt()], "rwd").use {
            it.writeInt(content.size)
            it.writeLong(checksum(content))
            it.write(content)
            it.write(ByteArray((it.length() - it.filePointer).toInt()))
        }
        last = number
    }

    private fun readSlot(file: File): Slot? = try {
        RandomAccessFile(file, "r").use {
            val size = it.readInt()
            val sum = it.readLong()
            if (size !in 1..it.length()) return null
            val content = ByteArray(size).also(it::readFully)
            if (checksum(content) == sum) decode(content) else null
        }
    } catch (_: IOException) {
        null
    }

    private fun checksum(content: ByteArray) = CRC32().apply { update(content) }.value

    private fun encode(number: Long, notes: List<UnsavedNote>): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).run {
            writeLong(number)
            writeInt(notes.size)
            for (note in notes) {
                writeUTF(note.documentId)
                writeInt(note.sentenceId)
                writeUTF(note.text)
                writeBoolean(note.base != null)
                note.base?.let(::writeUTF)
            }
        }
    }.toByteArray()

    private fun decode(content: ByteArray): Slot = DataInputStream(ByteArrayInputStream(content)).run {
        Slot(readLong(), List(readInt()) { UnsavedNote(readUTF(), readInt(), readUTF(), if (readBoolean()) readUTF() else null) })
    }

    private companion object {
        /** Five of the longest notes with the ones they replace. More than that takes new room. */
        const val ROOM_BYTES = 64 * 1024L
    }
}
