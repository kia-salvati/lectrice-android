package app.lectrice.core.data

import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * [carried] is the only folder that Android takes to another phone (`res/xml/data_extraction_rules.xml`), and it holds one file.
 * [own] stays on this phone and says whose file that is. Everything here blocks.
 */
internal class TransferFiles(private val carried: File, private val own: File) {
    private val file = File(carried, "lectrice-backup.json")
    private val settled = File(own, "settled")
    /** One byte for each try: a file that ends the app each time must not do so for ever. */
    private val tries = File(own, "tries")

    val hasArrived: Boolean get() = !settled.exists() && file.isFile && tries.length() < MAX_TRIES

    /** What another phone left, unchecked. */
    fun take(maxBytes: Long): ByteArray = storing {
        own.mkdirs()
        tries.appendBytes(ByteArray(1))
        if (file.length() > maxBytes) throw LectriceError(ErrorName.BackupInvalid)
        file.readBytes()
    }

    /** What was written last, if it can be read. */
    fun written(maxBytes: Long): ByteArray? = try {
        if (settled.exists() && file.isFile && file.length() <= maxBytes) file.readBytes() else null
    } catch (error: IOException) {
        null
    }

    fun settle() = storing {
        // Everything in the folder goes along to the next phone, and a folder with the file's name would end the writing for good.
        carried.listFiles().orEmpty().filterNot { it == file && it.isFile }.forEach(File::deleteRecursively)
        own.mkdirs()
        settled.createNewFile()
        tries.delete()
        Unit
    }

    fun write(bytes: ByteArray) {
        // First: this phone's own file must not pass for another's at the next start.
        settle()
        storing {
            carried.mkdirs()
            writeWhole(File(own, "copy.partial"), file, bytes)
        }
    }

    private fun <T> storing(block: () -> T): T = try {
        block()
    } catch (error: IOException) {
        throw LectriceError(storageError(error), error)
    }

    private companion object {
        const val MAX_TRIES = 3L
    }
}

/** [target] holds all of [bytes] or what it held before. [partial] is on the same volume. */
internal fun writeWhole(partial: File, target: File, bytes: ByteArray) {
    try {
        FileOutputStream(partial).use {
            it.write(bytes)
            it.fd.sync()
        }
        if (!partial.renameTo(target)) throw IOException("the copy got no name")
    } catch (error: IOException) {
        partial.delete()
        throw error
    }
}

internal fun storageError(error: Exception): ErrorName =
    if (error is IOException && CoreLibraryRepository.isOutOfSpace(error)) ErrorName.StorageFull else ErrorName.StorageFailed
