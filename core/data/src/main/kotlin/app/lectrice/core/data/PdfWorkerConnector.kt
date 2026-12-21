package app.lectrice.core.data

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.RemoteException
import androidx.core.os.bundleOf
import uniffi.lectrice_ffi.PdfWorkerHost
import uniffi.lectrice_ffi.PdfWorkerPipes
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Starts and ends [PdfWorkerService]'s process for the core, one process per job. Called by the core on its import
 * thread (start, stop) and its watchdog thread (stop), never on the main thread.
 */
class PdfWorkerConnector(context: Context) : PdfWorkerHost {
    private val context = context.applicationContext
    private val lock = Any()
    private var connection: Connection? = null

    override fun start(): PdfWorkerPipes? = synchronized(lock) {
        stopLocked()
        val connection = Connection()
        if (!context.bindService(Intent(context, PdfWorkerService::class.java), connection, Context.BIND_AUTO_CREATE)) {
            Log.w(SCOPE, "the worker service can't be bound")
            runCatching { context.unbindService(connection) }
            return null
        }
        this.connection = connection
        val messenger = connection.await()
        if (messenger == null) {
            Log.w(SCOPE, "the worker service did not connect")
            stopLocked()
            return null
        }
        val toWorker = ParcelFileDescriptor.createPipe()
        val fromWorker = ParcelFileDescriptor.createPipe()
        val job = Message.obtain(null, PdfWorkerService.MSG_JOB).apply {
            data = bundleOf(PdfWorkerService.KEY_FROM_APP to toWorker[READ], PdfWorkerService.KEY_TO_APP to fromWorker[WRITE])
        }
        try {
            messenger.send(job)
        } catch (error: RemoteException) {
            Log.w(SCOPE, "the job could not be sent", error)
            (toWorker + fromWorker).forEach { it.close() }
            stopLocked()
            return null
        }
        // The worker has its own copies of these ends now.
        toWorker[READ].close()
        fromWorker[WRITE].close()
        PdfWorkerPipes(toWorkerFd = toWorker[WRITE].detachFd(), fromWorkerFd = fromWorker[READ].detachFd())
    }

    override fun stop() = synchronized(lock) { stopLocked() }

    /** Unbinds first: a bound service whose process is killed is started again by the system. */
    private fun stopLocked() {
        val connection = connection ?: return
        this.connection = null
        runCatching { context.unbindService(connection) }
        workerPid()?.let(Process::killProcess)
    }

    private fun workerPid(): Int? {
        val name = context.packageName + PdfWorkerService.PROCESS_SUFFIX
        val manager = context.getSystemService(ActivityManager::class.java) ?: return null
        return manager.runningAppProcesses?.firstOrNull { it.processName == name }?.pid
    }

    private class Connection : ServiceConnection {
        private val connected = CountDownLatch(1)
        @Volatile private var messenger: Messenger? = null

        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            messenger = Messenger(service)
            connected.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            messenger = null
        }

        override fun onBindingDied(name: ComponentName) {
            connected.countDown()
        }

        override fun onNullBinding(name: ComponentName) {
            connected.countDown()
        }

        fun await(): Messenger? = if (connected.await(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)) messenger else null
    }

    private companion object {
        const val SCOPE = "PdfWorker"
        const val READ = 0
        const val WRITE = 1
        /** A cold process start on a slow phone, with the native libraries loaded. */
        const val CONNECT_TIMEOUT_SECONDS = 20L
    }
}
