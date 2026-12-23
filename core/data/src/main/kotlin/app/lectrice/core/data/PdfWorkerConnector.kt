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
import android.system.Os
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
    private val processes = WorkerProcesses(running = ::workerPids, kill = Process::killProcess, isAlive = ::isAlive)
    private val lock = Any()
    private var connection: Connection? = null

    /** Whatever goes wrong here is `null` for the core: nothing thrown may cross into Rust. */
    override fun start(): PdfWorkerPipes? = synchronized(lock) {
        try {
            unbind()
            // Also one that an earlier start of the app left behind: its limits are used up, and it may never answer again.
            processes.endAllAndWait()
            handOver(connect())
        } catch (error: Exception) {
            Log.w(SCOPE, "the worker service did not start", error)
            endLocked()
            null
        }
    }

    override fun stop() = synchronized(lock) { endLocked() }

    /** Asked when a worker has answered. It is gone first: until then its memory counts as taken. */
    override fun roomForCleaning(): ULong? = synchronized(lock) {
        runCatching {
            processes.endAllAndWait()
            val memory = ActivityManager.MemoryInfo().also(context.getSystemService(ActivityManager::class.java)::getMemoryInfo)
            CleaningMemory.roomBytes(memory.availMem, memory.threshold)?.toULong()
        }.onFailure { Log.w(SCOPE, "the free memory is unknown", it) }.getOrNull()
    }

    private fun connect(): Messenger {
        val connection = Connection()
        // Kept before binding: also a service that could not be bound has to be unbound.
        this.connection = connection
        check(context.bindService(Intent(context, PdfWorkerService::class.java), connection, Context.BIND_AUTO_CREATE)) { "it can't be bound" }
        return checkNotNull(connection.await()) { "it did not connect" }
    }

    /** Gives the worker its ends of two new pipes and returns the app's. */
    private fun handOver(worker: Messenger): PdfWorkerPipes {
        val pipes = mutableListOf<ParcelFileDescriptor>()
        try {
            val (fromApp, toWorker) = ParcelFileDescriptor.createPipe().also { pipes += it }
            val (fromWorker, toApp) = ParcelFileDescriptor.createPipe().also { pipes += it }
            val job = Message.obtain(null, PdfWorkerService.MSG_JOB)
            job.data = bundleOf(PdfWorkerService.KEY_FROM_APP to fromApp, PdfWorkerService.KEY_TO_APP to toApp)
            worker.send(job)
            return PdfWorkerPipes(toWorkerFd = toWorker.detachFd(), fromWorkerFd = fromWorker.detachFd())
        } finally {
            // The worker has its own copies of its ends now, and closing a detached one does nothing.
            pipes.forEach { it.close() }
        }
    }

    /**
     * Unbinds first: a bound service whose process is killed is started again by the system. A process that the system
     * doesn't list ends itself when it is unbound ([PdfWorkerService.onUnbind]).
     */
    private fun endLocked() {
        val wasBound = unbind()
        if (wasBound) runCatching { processes.endAll() }.onFailure { Log.w(SCOPE, "the worker process could not be ended", it) }
    }

    private fun unbind(): Boolean {
        val connection = connection ?: return false
        this.connection = null
        runCatching { context.unbindService(connection) }
        return true
    }

    private fun workerPids(): List<Int> {
        val name = context.packageName + PdfWorkerService.PROCESS_SUFFIX
        val manager = context.getSystemService(ActivityManager::class.java)
        return manager?.runningAppProcesses.orEmpty().filter { it.processName == name }.map { it.pid }
    }

    /** Signal 0 only asks whether the process is there. */
    private fun isAlive(pid: Int): Boolean = runCatching { Os.kill(pid, 0) }.isSuccess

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
        /** A cold process start on a slow phone, with the native libraries loaded. */
        const val CONNECT_TIMEOUT_SECONDS = 20L
    }
}
