package app.lectrice.core.data

import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CancellationException

/** Carries a picked or shared PDF into the app's own folder. */
internal object PdfCopy {
    /**
     * Throws `FileUnreadable` when the other app refuses, breaks off or doesn't answer, `UploadTooLarge` past [maxBytes], and
     * [CancellationException] once [stopped]. The caller deletes [target].
     */
    fun copy(target: File, maxBytes: Long, stopped: () -> Boolean, limits: ForeignLimits = ForeignLimits.LARGE_FILE, open: () -> InputStream?) {
        target.parentFile?.mkdirs()
        val input = unreadable { ForeignInput.open(limits, stopped, open) } ?: throw LectriceError(ErrorName.FileUnreadable)
        input.use { source ->
            try {
                target.outputStream().use { output ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    var total = 0L
                    while (true) {
                        val read = unreadable { source.read(buffer) }
                        if (stopped()) throw CancellationException("given up")
                        if (read < 0) break
                        total += read
                        if (total > maxBytes) throw LectriceError(ErrorName.UploadTooLarge)
                        output.write(buffer, 0, read)
                    }
                }
            } catch (error: IOException) {
                throw LectriceError(if (CoreLibraryRepository.isOutOfSpace(error)) ErrorName.StorageFull else ErrorName.StorageFailed, error)
            }
        }
    }

    /** Another app's provider can answer with any exception. */
    private inline fun <T> unreadable(call: () -> T): T = try {
        call()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        throw LectriceError(ErrorName.FileUnreadable, error)
    }

    private const val BUFFER_BYTES = 1 shl 16
}
