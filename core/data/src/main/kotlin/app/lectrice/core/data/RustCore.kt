package app.lectrice.core.data

import android.content.Context
import android.os.Looper
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.Voices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.lectrice_ffi.CancelSignal
import uniffi.lectrice_ffi.CoreConfig
import uniffi.lectrice_ffi.CoreException
import uniffi.lectrice_ffi.InternalException
import uniffi.lectrice_ffi.LectriceCore
import uniffi.lectrice_ffi.LogLevel
import uniffi.lectrice_ffi.LogSink
import java.io.File

/**
 * Owns the uniffi `LectriceCore` (one per process). Every call runs on [Dispatchers.IO] and maps core errors to
 * [LectriceError]; debug builds throw if a blocking call is made on the main thread (StrictMode doesn't see JNA calls).
 */
class RustCore(private val context: Context, private val debug: Boolean) {
    private val opened = lazy { open() }
    private val core: LectriceCore by opened

    val dataDir: File get() = File(context.filesDir, DATA_DIR)

    private val changesMade = MutableStateFlow(0L)

    /** Goes up whenever what a backup holds can have changed: places, bookmarks, names, and which books there are. */
    val changes: StateFlow<Long> = changesMade.asStateFlow()

    /** Runs [block] on IO with the core; errors become [LectriceError]. */
    suspend fun <T> call(name: String, block: (LectriceCore) -> T): T = withContext(Dispatchers.IO) { blocking(name, block) }

    /** [call] for what [changes] counts. One that failed can have done a part of it. */
    suspend fun <T> change(name: String, block: (LectriceCore) -> T): T = try {
        call(name, block)
    } finally {
        changed()
    }

    fun changed() = changesMade.update { it + 1 }

    /**
     * [call] for work the core can stop: cancelling the coroutine stops it there, too. Returns only once the core has
     * ended, so nothing of a cancelled call is left then.
     */
    suspend fun <T> cancellableCall(name: String, block: (LectriceCore, CancelSignal) -> T): T = CancelSignal().use { signal ->
        coroutineScope {
            // Unconfined: the signal is given on the thread that cancels, without waiting for a free one.
            val watcher = launch(Dispatchers.Unconfined) {
                try {
                    awaitCancellation()
                } finally {
                    signal.cancel()
                }
            }
            try {
                withContext(Dispatchers.IO) { blocking(name) { block(it, signal) } }
            } catch (error: LectriceError) {
                // The core's own "cancelled" is no failure of a coroutine that was cancelled.
                currentCoroutineContext().ensureActive()
                throw error
            } finally {
                watcher.cancel()
            }
        }
    }

    /** Android asks for memory: the core drops what it can make again. Nothing to do before its first use. */
    suspend fun releaseMemory() {
        if (opened.isInitialized()) call("release_memory") { it.releaseMemory() }
    }

    /** For callers already on a background thread (ExoPlayer's loader, the export callbacks). */
    fun <T> blocking(name: String, block: (LectriceCore) -> T): T {
        if (debug && Looper.myLooper() == Looper.getMainLooper()) error("core call $name on the main thread")
        return function(name) { block(core) }
    }

    private fun open(): LectriceCore {
        val config = CoreConfig(
            dataDir = dataDir.path,
            cacheDir = File(context.cacheDir, DATA_DIR).path,
            pdfiumLibrary = PDFIUM_LIBRARY,
            defaultVoice = Voices.DEFAULT_VOICE_ID,
            readAheadMinutes = READ_AHEAD_MINUTES,
            keepMinutesPerDocument = KEEP_MINUTES_PER_DOCUMENT,
            cacheMaxMb = CACHE_MAX_MB,
            importMaxMb = IMPORT_MAX_MB,
        )
        return try {
            LectriceCore(config, LogcatSink, if (READ_PDFS_IN_WORKER) PdfWorkerConnector(context) else null)
        } catch (failed: CoreException.Failed) {
            throw LectriceError(ErrorName.fromName(failed.name), failed)
        }
    }

    /** The core's `tracing` events (ids, counts, durations) go to logcat. */
    private object LogcatSink : LogSink {
        override fun log(level: LogLevel, target: String, message: String, fieldsJson: String) {
            val line = "$target: $message $fieldsJson"
            when (level) {
                LogLevel.ERROR, LogLevel.WARN -> Log.w(CORE_SCOPE, line)
                LogLevel.INFO -> Log.i(CORE_SCOPE, line)
                LogLevel.DEBUG, LogLevel.TRACE -> Log.d(CORE_SCOPE, line)
            }
        }
    }

    companion object {
        const val IMPORT_MAX_MB = 200uL

        /** A core function that needs no `LectriceCore` (model unpacking): same error mapping and timing as [blocking]. */
        fun <T> function(name: String, block: () -> T): T {
            val started = System.nanoTime()
            try {
                return block()
            } catch (failed: CoreException.Failed) {
                val error = ErrorName.fromName(failed.name)
                if (error == ErrorName.RequestCancelled) Log.i(SCOPE, "$name cancelled") else Log.w(SCOPE, "$name failed: ${failed.name} (${failed.code})")
                throw LectriceError(error, failed)
            } catch (error: CoreException) {
                Log.w(SCOPE, "$name failed", error)
                throw LectriceError(ErrorName.Internal, error)
            } catch (panic: InternalException) {
                // Its message can quote the text the core worked on, and a cause would take it into the system's crash log.
                Log.w(SCOPE, "$name failed", panic)
                throw LectriceError(ErrorName.Internal)
            } catch (error: CharacterCodingException) {
                // Half an emoji in a text for the core. The bindings can't hand it over.
                Log.w(SCOPE, "$name failed", error)
                throw LectriceError(ErrorName.RequestInvalid, error)
            } finally {
                Log.d(SCOPE, "$name ${(System.nanoTime() - started) / NANOS_PER_MS} ms")
            }
        }

        private const val SCOPE = "RustCore"
        private const val CORE_SCOPE = "core"
        private const val DATA_DIR = "lectrice"
        /** A bare name: the system linker finds it in the app's native library folder. */
        internal const val PDFIUM_LIBRARY = "libpdfium.so"
        /** PDFs are read in [PdfWorkerService]'s own process; `false` reads them in the app's process. */
        private const val READ_PDFS_IN_WORKER = true
        private const val READ_AHEAD_MINUTES = 10u
        private const val KEEP_MINUTES_PER_DOCUMENT = 60u
        /** The phone's audio cache cap (file 08 §3.2). */
        private const val CACHE_MAX_MB = 1024uL
        private const val NANOS_PER_MS = 1_000_000
    }
}
