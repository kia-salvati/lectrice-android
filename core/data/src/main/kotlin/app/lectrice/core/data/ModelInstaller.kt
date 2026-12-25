package app.lectrice.core.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.storage.StorageManager
import app.lectrice.core.model.DownloadNetwork
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.ModelInstallState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import uniffi.lectrice_ffi.unpackModelArchive
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.security.MessageDigest

/** Live numbers for S3 (file 01 §3.3). */
data class DownloadProgress(
    val spec: ModelSpec,
    val doneBytes: Long,
    val totalBytes: Long,
    /** Bytes per second over the last 5 s; null in the first 3 s. */
    val bytesPerSecond: Long?,
    val state: ModelInstallState,
    /** "Wait for Wi-Fi", or nobody was asked about mobile data. */
    val wifiOnly: Boolean,
)

/** What "Import from a file…" found: the model the file is, and whether it was already installed (then nothing changed). */
data class ImportedArchive(val spec: ModelSpec, val alreadyInstalled: Boolean)

/** What a download needs from the phone: space and the network. */
interface InstallerDevice {
    fun freeBytes(): Long

    fun isMetered(): Boolean

    /** A validated network, and an unmetered one when [wifiOnly]. */
    fun hasNetwork(wifiOnly: Boolean): Boolean
}

class AndroidInstallerDevice(private val context: Context) : InstallerDevice {
    override fun freeBytes(): Long {
        val storage = context.getSystemService(StorageManager::class.java)
        return storage.getAllocatableBytes(storage.getUuidForPath(context.filesDir))
    }

    override fun isMetered(): Boolean = context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered

    override fun hasNetwork(wifiOnly: Boolean): Boolean {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return false
        if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return false
        return !wifiOnly || capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }
}

/**
 * Downloads a model archive with resumable `Range` requests, checks its SHA-256 against the catalog, and unpacks it
 * through the core (one `.tar.bz2` per model, released on GitHub). Runs inside the foreground work service; one
 * download at a time. [connect] and [unpack] are the network and the core's unpacker (replaced in tests).
 */
class ModelInstaller(
    private val models: ModelStore,
    private val device: InstallerDevice,
    private val connect: (String) -> HttpURLConnection = { url -> URL(url).openConnection() as HttpURLConnection },
    private val unpack: (archive: File, spec: ModelSpec, target: File) -> Unit = { archive, spec, target ->
        RustCore.function("unpack_model_archive") { unpackModelArchive(archive.path, spec.archiveRoot, spec.keep, target.path) }
    },
    private val checksum: (File) -> String = ::sha256,
) {
    /** What an earlier run of the app left is there from the start, paused. */
    private val progressState = MutableStateFlow(leftByEarlierRun())
    val progress: StateFlow<DownloadProgress?> = progressState.asStateFlow()

    /** A paused download can hang in a read for some seconds more; a resumed one must not write the part file meanwhile. */
    private val installing = Mutex()
    private val importing = Any()

    private val partsDir: File get() = File(models.root, ".download")

    fun partFile(spec: ModelSpec): File = File(partsDir, "${spec.downloadName}.tar.bz2.part")

    fun downloadedBytes(spec: ModelSpec): Long = partFile(spec).length()

    /** Free space needed before starting or resuming: what's left to download + the unpacked size + 200 MB to work with. */
    fun spaceNeeded(spec: ModelSpec): Long = spec.info.downloadBytes - downloadedBytes(spec) + spec.info.installedBytes + WORK_MARGIN_BYTES

    fun freeBytes(): Long = device.freeBytes()

    fun isMetered(): Boolean = device.isMetered()

    private fun hasNetwork(wifiOnly: Boolean): Boolean = device.hasNetwork(wifiOnly)

    private fun leftByEarlierRun(): DownloadProgress? {
        val spec = ModelSpec.entries.filter { downloadedBytes(it) > 0 && !models.isInstalled(it) }.maxByOrNull { partFile(it).lastModified() } ?: return null
        val done = downloadedBytes(spec)
        val paused = ModelInstallState.Downloading(done, spec.info.downloadBytes, paused = true, waitingForNetwork = false, waitingForWifi = false)
        return DownloadProgress(spec, done, spec.info.downloadBytes, bytesPerSecond = null, paused, wifiOnly = networkChoice(spec) != DownloadNetwork.Any)
    }

    /** The answer about mobile data stands beside the part file, so it holds after a restart, too. */
    private fun mark(spec: ModelSpec, network: DownloadNetwork): File =
        File(partsDir, spec.downloadName + if (network == DownloadNetwork.WifiOnly) ".wifi-only" else ".any-network")

    /** Null: nobody was asked. */
    fun networkChoice(spec: ModelSpec): DownloadNetwork? = DownloadNetwork.entries.firstOrNull { mark(spec, it).exists() }

    private fun keep(spec: ModelSpec, network: DownloadNetwork) {
        DownloadNetwork.entries.forEach { if (it == network) mark(spec, it).createNewFile() else mark(spec, it).delete() }
    }

    fun publish(progress: DownloadProgress?) {
        progressState.value = progress
    }

    /**
     * Downloads (resuming), checks and installs. Suspends while there's no (allowed) network. Throws [LectriceError]:
     * `StorageFull`, `ModelChecksumMismatch` (the server has another file; only one that was put together from several
     * connections is fetched a second time), `ModelDownloadFailed` (refused, or [MAX_FAILED_TRIES] tries without a new byte;
     * the part file stays); any other name means the download is complete but couldn't be installed.
     * Cancelling keeps the part file (pause); [discard] deletes it. [network] null: the answer given before, if there is one.
     */
    suspend fun install(spec: ModelSpec, network: DownloadNetwork?) = installing.withLock { installLocked(spec, network) }

    private suspend fun installLocked(spec: ModelSpec, network: DownloadNetwork?) {
        partsDir.mkdirs()
        if (network != null) storageErrors(spec) { keep(spec, network) }
        // Mobile data is used only after a yes.
        val wifiOnly = networkChoice(spec) != DownloadNetwork.Any
        var mismatches = 0
        var failedTries = 0
        var backoff = FIRST_BACKOFF_MS

        suspend fun waitForNextTry(error: IOException) {
            // A read that was stuck while the user paused ends here, too: the screen already says "Paused".
            currentCoroutineContext().ensureActive()
            if (++failedTries >= MAX_FAILED_TRIES) throw LectriceError(ErrorName.ModelDownloadFailed, error)
            Log.w(SCOPE, "download interrupted, next try in ${backoff / MS_PER_SECOND} s, failed=$failedTries", error)
            report(spec, wifiOnly, retryingSoon = true)
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
        }

        while (true) {
            currentCoroutineContext().ensureActive()
            if (freeBytes() < spaceNeeded(spec)) throw LectriceError(ErrorName.StorageFull, bytes = spaceNeeded(spec))
            if (!hasNetwork(wifiOnly)) {
                report(spec, wifiOnly, waitingForNetwork = true)
                delay(NETWORK_POLL_MS)
                failedTries = 0
                backoff = FIRST_BACKOFF_MS
                continue
            }
            val before = downloadedBytes(spec)
            try {
                download(spec, wifiOnly)
            } catch (error: CancellationException) {
                throw error
            } catch (error: OtherFileException) {
                partFile(spec).delete()
                throw LectriceError(ErrorName.ModelChecksumMismatch, error)
            } catch (error: HttpStatusException) {
                // The server's file ends before ours does, so the part file isn't the start of the archive.
                if (error.status == RANGE_NOT_SATISFIABLE && partFile(spec).delete()) {
                    if (++mismatches >= MAX_MISMATCHES) throw LectriceError(ErrorName.ModelChecksumMismatch, error)
                    continue
                }
                if (error.status !in SERVER_ERRORS) throw LectriceError(ErrorName.ModelDownloadFailed, error)
                waitForNextTry(error)
                continue
            } catch (error: IOException) {
                if (CoreLibraryRepository.isOutOfSpace(error)) throw LectriceError(ErrorName.StorageFull, error, spaceNeeded(spec))
                if (downloadedBytes(spec) > before) {
                    failedTries = 0
                    backoff = FIRST_BACKOFF_MS
                }
                waitForNextTry(error)
                continue
            }
            currentCoroutineContext().ensureActive()
            progressState.update { it?.copy(bytesPerSecond = null, state = ModelInstallState.Installing) }
            if (storageErrors(spec) { checksum(partFile(spec)) } != spec.archiveSha256) {
                partFile(spec).delete()
                // A copy that came whole over one connection is what the server has, so another one would be the same.
                if (before == 0L || ++mismatches >= MAX_MISMATCHES) throw LectriceError(ErrorName.ModelChecksumMismatch)
                Log.w(SCOPE, "archive hash mismatch, retrying id=${spec.info.id}")
                continue
            }
            Log.i(SCOPE, "archive checked id=${spec.info.id} bytes=${spec.info.downloadBytes}")
            storageErrors(spec) { installArchive(spec, partFile(spec)) }
            discard(spec)
            return
        }
    }

    /**
     * "Import from a file…": a model archive the user picked, identified by its SHA-256. A model that is already
     * installed is left as it is (it may be in use). A file larger than the largest known archive can't be one, so the
     * copy stops there. [cancelled] is asked while copying and after unpacking: a cancelled import throws
     * [CancellationException] and leaves nothing behind. One import at a time: they share the copy's file. Their lock is
     * not the one of [installArchive]: another app that stalls while it hands over the file holds up the next import,
     * but not a download that is ready to be installed. [onRecognized]: the file is this model, not installed yet, and is
     * unpacked next.
     */
    fun importArchive(input: () -> InputStream, onRecognized: (ModelSpec) -> Unit = {}, cancelled: () -> Boolean = { false }): ImportedArchive = synchronized(importing) {
        partsDir.mkdirs()
        val temp = importFile
        try {
            input().use { source ->
                temp.outputStream().use { CappedCopy.copy(source, it, ModelSpec.entries.maxOf { spec -> spec.info.downloadBytes }) { stopIf(cancelled) } }
            }
            val hash = checksum(temp)
            val spec = ModelSpec.entries.firstOrNull { it.archiveSha256 == hash } ?: throw LectriceError(ErrorName.ModelChecksumMismatch)
            if (models.isInstalled(spec)) {
                Log.i(SCOPE, "import of an installed model id=${spec.info.id}")
                ImportedArchive(spec, alreadyInstalled = true)
            } else {
                onRecognized(spec)
                if (freeBytes() < spec.info.installedBytes + WORK_MARGIN_BYTES) throw LectriceError(ErrorName.StorageFull, bytes = spec.info.installedBytes + WORK_MARGIN_BYTES)
                stopIf(cancelled)
                installArchive(spec, temp, cancelled)
                ImportedArchive(spec, alreadyInstalled = false)
            }
        } catch (error: TooLargeException) {
            throw LectriceError(ErrorName.ModelChecksumMismatch, error)
        } catch (error: IOException) {
            throw LectriceError(if (CoreLibraryRepository.isOutOfSpace(error)) ErrorName.StorageFull else ErrorName.FileUnreadable, error)
        } finally {
            temp.delete()
        }
    }

    /**
     * Removed when the app starts: the copy and the half-unpacked folder that a kill during an import or an unpack leaves,
     * and parts of downloads that no model continues any more ([ModelSpec.downloadName]).
     */
    fun removeLeftovers() {
        val continued = ModelSpec.entries.flatMap { spec -> DownloadNetwork.entries.map { mark(spec, it) } + partFile(spec) }
        synchronized(importing) { partsDir.listFiles()?.filterNot(continued::contains)?.forEach { it.delete() } }
        synchronized(this) {
            models.root.listFiles { file -> file.isDirectory && file.name.endsWith(UNPACKING_SUFFIX) }?.forEach { it.deleteRecursively() }
        }
    }

    private val importFile: File get() = File(partsDir, IMPORT_FILE)

    private fun stopIf(cancelled: () -> Boolean) {
        if (cancelled()) throw CancellationException("import cancelled")
    }

    /** After the last byte an [IOException] is about this phone's storage, not the network. */
    private fun <T> storageErrors(spec: ModelSpec, block: () -> T): T = try {
        block()
    } catch (error: IOException) {
        if (CoreLibraryRepository.isOutOfSpace(error)) throw LectriceError(ErrorName.StorageFull, error, spaceNeeded(spec))
        throw LectriceError(ErrorName.StorageFailed, error)
    }

    fun discard(spec: ModelSpec) {
        partFile(spec).delete()
        DownloadNetwork.entries.forEach { mark(spec, it).delete() }
    }

    private suspend fun download(spec: ModelSpec, wifiOnly: Boolean) {
        val part = partFile(spec)
        val before = part.length()
        var done = before
        val total = spec.info.downloadBytes
        if (done >= total) return
        val started = System.currentTimeMillis()
        val connection = connect(spec.url).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            if (done > 0) setRequestProperty("Range", "bytes=$done-")
        }
        var offset = done
        var ended = "failed"
        try {
            val status = connection.responseCode
            val append = status == HttpURLConnection.HTTP_PARTIAL
            if (status != HttpURLConnection.HTTP_OK && !append) {
                ended = "status $status"
                throw HttpStatusException(status)
            }
            val offered = if (append) totalOf(connection.getHeaderField("Content-Range")) else connection.contentLengthLong
            if (offered != null && offered >= 0 && offered != total) {
                ended = "another file of $offered bytes"
                throw OtherFileException(offered)
            }
            if (!append) done = 0
            offset = done
            Log.i(SCOPE, "download id=${spec.info.id} from=$done status=$status length=${connection.contentLengthLong}")
            val speed = SpeedMeter()
            connection.inputStream.use { input ->
                java.io.FileOutputStream(part, append).use { output ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    var lastReport = 0L
                    // The archive's size is known: at that size the download is complete, whatever the connection does.
                    while (done < total) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer, 0, minOf(total - done, buffer.size.toLong()).toInt())
                        if (read < 0) break
                        currentCoroutineContext().ensureActive()
                        output.write(buffer, 0, read)
                        done += read
                        speed.add(read.toLong())
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= REPORT_INTERVAL_MS && done < total) {
                            lastReport = now
                            progressState.value = DownloadProgress(spec, done, total, speed.bytesPerSecond(), downloadingState(done, spec), wifiOnly)
                        }
                        if (wifiOnly && !hasNetwork(wifiOnly = true)) throw IOException("left Wi-Fi")
                    }
                }
            }
            // A connection that ended early goes on from here; one that brought nothing new leaves a file the checksum refuses.
            ended = if (done < total) "closed early" else "complete"
            if (done < total && done > before) throw IOException("the connection ended early")
        } catch (error: SocketTimeoutException) {
            ended = "stalled"
            throw error
        } finally {
            connection.disconnect()
            Log.i(SCOPE, "connection ended id=${spec.info.id} result=$ended received=${done - offset} done=$done expected=$total ms=${System.currentTimeMillis() - started}")
        }
    }

    /** "bytes 5-9/20" is 20; null when the server doesn't say. */
    private fun totalOf(contentRange: String?): Long? = contentRange?.substringAfterLast('/')?.toLongOrNull()

    /**
     * Synchronized: a download and an import of the same model would share the unpacking folder. Says nothing in [progress]:
     * that is the download's, and an import can run beside one that is paused.
     */
    @Synchronized
    private fun installArchive(spec: ModelSpec, archive: File, cancelled: () -> Boolean = { false }) {
        val target = models.dir(spec)
        val staging = File(models.root, "${spec.info.id}$UNPACKING_SUFFIX")
        staging.deleteRecursively()
        staging.mkdirs()
        try {
            unpack(archive, spec, staging)
            stopIf(cancelled)
        } catch (error: Exception) {
            staging.deleteRecursively()
            throw error
        }
        target.deleteRecursively()
        if (!staging.renameTo(target)) throw LectriceError(ErrorName.StorageFailed)
        models.markInstalled(spec)
        Log.i(SCOPE, "model installed id=${spec.info.id}")
    }

    private fun report(spec: ModelSpec, wifiOnly: Boolean, waitingForNetwork: Boolean = false, retryingSoon: Boolean = false) {
        val done = downloadedBytes(spec)
        progressState.value = DownloadProgress(
            spec, done, spec.info.downloadBytes, null,
            ModelInstallState.Downloading(done, spec.info.downloadBytes, paused = false, waitingForNetwork = waitingForNetwork, waitingForWifi = waitingForNetwork && wifiOnly, retryingSoon = retryingSoon),
            wifiOnly,
        )
    }

    private fun downloadingState(done: Long, spec: ModelSpec) =
        ModelInstallState.Downloading(done, spec.info.downloadBytes, paused = false, waitingForNetwork = false, waitingForWifi = false)

    /** Bytes per second over the last 5 s, after 3 s of data (file 01 §3.4). */
    private class SpeedMeter {
        private val samples = ArrayDeque<Pair<Long, Long>>()
        private val started = System.currentTimeMillis()

        fun add(bytes: Long) {
            val now = System.currentTimeMillis()
            samples.addLast(now to bytes)
            while (samples.isNotEmpty() && now - samples.first().first > WINDOW_MS) samples.removeFirst()
        }

        fun bytesPerSecond(): Long? {
            val now = System.currentTimeMillis()
            if (now - started < MIN_DATA_MS || samples.isEmpty()) return null
            val span = (now - samples.first().first).coerceAtLeast(1)
            return samples.sumOf { it.second } * MS_PER_SECOND / span
        }

        private companion object {
            const val WINDOW_MS = 5_000L
            const val MIN_DATA_MS = 3_000L
            const val MS_PER_SECOND = 1_000L
        }
    }

    private class HttpStatusException(val status: Int) : IOException("HTTP $status")

    /** The file at the address isn't the catalog's: known before its first byte is loaded. */
    private class OtherFileException(bytes: Long) : IOException("the server's file has $bytes bytes")

    private companion object {
        const val SCOPE = "ModelDownload"
        const val WORK_MARGIN_BYTES = 200L * 1_000_000
        const val CONNECT_TIMEOUT_MS = 15_000
        /** A connection that brings nothing for this long is given up; a new one goes on from the same byte. */
        const val READ_TIMEOUT_MS = 10_000
        const val BUFFER_BYTES = 1 shl 16
        const val REPORT_INTERVAL_MS = 250L
        const val NETWORK_POLL_MS = 3_000L
        const val FIRST_BACKOFF_MS = 1_000L
        const val MAX_BACKOFF_MS = 30_000L
        /** In a row and without a new byte: about a minute and a half of waits. */
        const val MAX_FAILED_TRIES = 8
        const val MS_PER_SECOND = 1_000L
        const val MAX_MISMATCHES = 2
        const val RANGE_NOT_SATISFIABLE = 416
        val SERVER_ERRORS = 500..599
        const val IMPORT_FILE = "import.tar.bz2"
        const val UNPACKING_SUFFIX = ".unpacking"
    }
}

private const val HASH_BUFFER_BYTES = 1 shl 16

private fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(HASH_BUFFER_BYTES)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
