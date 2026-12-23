package app.lectrice.core.data

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.core.os.BundleCompat
import uniffi.lectrice_ffi.runPdfWorker
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * The PDF worker's own process (`android:process=":pdf"`, main repo `docs/2026-12-21-pdf-process-spec.md` §4): PDFium
 * runs here, inside memory and time limits, so a PDF that exhausts it ends this process and never the app. One job per
 * process: [PdfWorkerConnector] ends the process after every job, and a second job is refused.
 */
class PdfWorkerService : Service() {
    private val messenger = Messenger(Handler(Looper.getMainLooper()) { message -> onJob(message); true })

    override fun onBind(intent: Intent): IBinder = messenger.binder

    /**
     * The app is done with this worker, or gone: also when it was killed during an import. Nothing of the PDF stays, and no
     * later job gets a process whose limits are used up. The job runs on a thread of its own, so this comes through
     * whatever PDFium does.
     */
    override fun onUnbind(intent: Intent): Boolean {
        Process.killProcess(Process.myPid())
        return false
    }

    private fun onJob(message: Message) {
        if (message.what != MSG_JOB) return
        val data = message.data
        val fromApp = pipe(data, KEY_FROM_APP)
        val toApp = pipe(data, KEY_TO_APP)
        if (fromApp == null || toApp == null || hadItsJob.getAndSet(true)) {
            // The app reads the end of a closed pipe, and reports that the PDF could not be read.
            fromApp?.close()
            toApp?.close()
            Log.w(SCOPE, "job refused: a second one, or without its pipes")
            return
        }
        thread(name = THREAD_NAME) {
            // A panic is logged there, without its text. The app sees that the pipes are closed.
            val problem = runCatching { RustCore.function("run_pdf_worker") { runPdfWorker(fromApp.detachFd(), toApp.detachFd(), RustCore.PDFIUM_LIBRARY) } }.getOrNull()
            if (problem != null) Log.w(SCOPE, "worker: $problem")
        }
    }

    private fun pipe(data: Bundle, key: String): ParcelFileDescriptor? =
        BundleCompat.getParcelable(data, key, ParcelFileDescriptor::class.java)

    companion object {
        /** The process name after the package name, as in the manifest. */
        const val PROCESS_SUFFIX = ":pdf"
        internal const val MSG_JOB = 1
        internal const val KEY_FROM_APP = "fromApp"
        internal const val KEY_TO_APP = "toApp"
        /** For the whole process: the system may make the service anew in it. */
        private val hadItsJob = AtomicBoolean(false)
        private const val THREAD_NAME = "pdf-worker"
        private const val SCOPE = "PdfWorkerService"
    }
}
