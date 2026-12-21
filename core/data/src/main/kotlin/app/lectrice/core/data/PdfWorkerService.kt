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
import androidx.core.os.BundleCompat
import uniffi.lectrice_ffi.runPdfWorker
import kotlin.concurrent.thread

/**
 * The PDF worker's own process (`android:process=":pdf"`, main repo `docs/2026-12-21-pdf-process-spec.md` §4): PDFium
 * runs here, inside memory and time limits, so a PDF that exhausts it ends this process and never the app. One job per
 * process: [PdfWorkerConnector] ends the process after every job.
 */
class PdfWorkerService : Service() {
    private val messenger = Messenger(Handler(Looper.getMainLooper()) { message -> onJob(message); true })

    override fun onBind(intent: Intent): IBinder = messenger.binder

    private fun onJob(message: Message) {
        if (message.what != MSG_JOB) return
        val data = message.data
        val fromApp = pipe(data, KEY_FROM_APP)
        val toApp = pipe(data, KEY_TO_APP)
        if (fromApp == null || toApp == null) {
            fromApp?.close()
            toApp?.close()
            Log.w(SCOPE, "job without its pipes")
            return
        }
        thread(name = THREAD_NAME) {
            val problem = runPdfWorker(fromApp.detachFd(), toApp.detachFd(), RustCore.PDFIUM_LIBRARY)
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
        private const val THREAD_NAME = "pdf-worker"
        private const val SCOPE = "PdfWorkerService"
    }
}
