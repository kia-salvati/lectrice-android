package app.lectrice.core.data

import app.lectrice.core.model.BackupNotSaved
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.UnsavedFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.CancellationException

/**
 * Backups in picked files. A save can go over an older backup, perhaps the only one there is: what stands in the file is copied
 * into [keptDir] before the first byte is written, is put back when the save fails, and stays in [keptDir] when that can't be
 * trusted. Everything here blocks; [stopped] is asked while another app is waited for.
 */
internal class BackupFiles(
    private val keptDir: File,
    private val maxBytes: Long,
    private val limits: ForeignLimits = ForeignLimits.SMALL_FILE,
    private val afterwards: ForeignLimits = AFTERWARDS,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    /** `BackupInvalid` or `FileUnreadable` when it can't be read. */
    fun read(file: PickedFile, stopped: () -> Boolean): ByteArray = try {
        bytesOf(file, limits, stopped)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: TooLargeException) {
        throw LectriceError(ErrorName.BackupInvalid, error)
    } catch (error: Exception) {
        // Another app's provider can answer with any exception.
        throw LectriceError(ErrorName.FileUnreadable, error)
    }

    /** Puts what [make] returns into [file]. It is made first: a backup that can't be made changes nothing. Throws [BackupNotSaved]. */
    fun save(file: PickedFile, stopped: () -> Boolean, make: () -> ByteArray) {
        val bytes = try {
            make().also { if (stopped()) throw CancellationException("given up") }
        } catch (error: Exception) {
            val state = discardIfNew(file)
            throw if (error is LectriceError) BackupNotSaved(error.name, state, isMade = false, error) else error
        }
        val older = try {
            contentOf(file, limits, stopped)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // Nobody knows what is in it, so it isn't overwritten.
            throw BackupNotSaved(ErrorName.StorageFailed, UnsavedFile.Unchanged, cause = error)
        }
        if (older.isEmpty()) writeNew(file, bytes, stopped) else replace(file, older, bytes, stopped)
    }

    private fun writeNew(file: PickedFile, bytes: ByteArray, stopped: () -> Boolean) {
        try {
            write(file, bytes, limits, stopped)
        } catch (error: Exception) {
            delete(file)
            throw if (error is CancellationException) error else BackupNotSaved(storageError(error), UnsavedFile.Gone, cause = error)
        }
    }

    private fun replace(file: PickedFile, older: ByteArray, bytes: ByteArray, stopped: () -> Boolean) {
        val copy = try {
            keep(older)
        } catch (error: IOException) {
            throw BackupNotSaved(storageError(error), UnsavedFile.Unchanged, cause = error)
        }
        try {
            write(file, bytes, limits, stopped)
        } catch (error: Exception) {
            val isBack = putBack(file, older)
            // A call nobody waits for any more can still reach the file.
            val isOver = error !is CancellationException && error !is NoAnswerException
            if (isBack && isOver) copy.delete()
            val name = if (error is CancellationException) ErrorName.RequestCancelled else storageError(error)
            throw BackupNotSaved(name, if (isBack && isOver) UnsavedFile.Unchanged else UnsavedFile.Kept, cause = error)
        }
        copy.delete()
    }

    /** What a failed save left in the app's own folder: the one that was first in its file. */
    fun kept(): File? = keptFiles().minByOrNull { it.name }

    /** After a new backup was saved, the older one is replaced as it was meant to be. */
    fun dropKept() = keptFiles().forEach { it.delete() }

    private fun keptFiles(): List<File> = keptDir.listFiles { file -> file.name.endsWith(KEPT_SUFFIX) }.orEmpty().toList()

    private fun keep(older: ByteArray): File {
        keptDir.mkdirs()
        val partial = File(keptDir, PARTIAL_NAME)
        val copy = File(keptDir, "${nowMs()}$KEPT_SUFFIX")
        try {
            FileOutputStream(partial).use {
                it.write(older)
                it.fd.sync()
            }
            if (!partial.renameTo(copy)) throw IOException("the copy got no name")
        } catch (error: IOException) {
            partial.delete()
            throw error
        }
        return copy
    }

    /** True when [file] holds [older] again, or still. */
    private fun putBack(file: PickedFile, older: ByteArray): Boolean = runCatching {
        if (holds(file, older)) return true
        write(file, older, afterwards, stopped = { false })
        holds(file, older)
    }.getOrDefault(false)

    private fun holds(file: PickedFile, bytes: ByteArray): Boolean = runCatching { bytesOf(file, afterwards, stopped = { false }).contentEquals(bytes) }.getOrDefault(false)

    private fun discardIfNew(file: PickedFile): UnsavedFile {
        val isNew = runCatching { contentOf(file, afterwards, stopped = { false }).isEmpty() }.getOrDefault(false)
        if (!isNew) return UnsavedFile.Unchanged
        delete(file)
        return UnsavedFile.Gone
    }

    private fun delete(file: PickedFile) {
        runCatching { ForeignCalls.await(afterwards.openMs, call = file::delete) }
    }

    /** All that is in [file]. Less than its app says it holds is no answer: a stream that broke off would pass for an empty file. */
    private fun contentOf(file: PickedFile, limits: ForeignLimits, stopped: () -> Boolean): ByteArray {
        val bytes = bytesOf(file, limits, stopped)
        val size = ForeignCalls.await(ForeignCalls.QUESTION_MS, stopped, call = file::size)
        if (size != null && size > bytes.size) throw IOException("the file broke off")
        return bytes
    }

    private fun bytesOf(file: PickedFile, limits: ForeignLimits, stopped: () -> Boolean): ByteArray {
        val input = ForeignInput.open(limits, stopped, file::input) ?: throw IOException("no input stream")
        val bytes = ByteArrayOutputStream()
        input.use { CappedCopy.copy(it, bytes, maxBytes) }
        return bytes.toByteArray()
    }

    private fun write(file: PickedFile, bytes: ByteArray, limits: ForeignLimits, stopped: () -> Boolean) =
        ForeignOutput.open(limits, stopped, file::output).use { it.write(bytes) }

    private fun storageError(error: Exception): ErrorName =
        if (error is IOException && CoreLibraryRepository.isOutOfSpace(error)) ErrorName.StorageFull else ErrorName.StorageFailed

    private companion object {
        const val KEPT_SUFFIX = ".json"
        const val PARTIAL_NAME = "copy.partial"

        /** For tidying up after a failure, while the person waits to hear about it. */
        val AFTERWARDS = ForeignLimits(openMs = 10_000, pieceMs = 10_000)
    }
}
