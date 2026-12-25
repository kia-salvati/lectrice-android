package app.lectrice.core.data

import app.lectrice.core.model.DownloadNetwork
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.ModelInstallState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

private const val STALL_LIMIT_MS = 5_000L

class ModelInstallerTest {
    @get:Rule val folder = TemporaryFolder()
    private val spec = ModelSpec.Fast

    private class Device(var onMobileData: Boolean = false) : InstallerDevice {
        override fun freeBytes() = Long.MAX_VALUE / 2
        override fun isMetered() = onMobileData
        override fun hasNetwork(wifiOnly: Boolean) = !(wifiOnly && onMobileData)
    }

    /**
     * Answers each request with the next of [answers] (status, body), recording the Range header asked for. [fileBytes]: the
     * size it states for its file, if it does.
     */
    private class Server(private val answers: List<Pair<Int, ByteArray>>, private val fileBytes: Long? = null, private val body: (ByteArray) -> InputStream = ::ByteArrayInputStream) {
        val ranges = mutableListOf<String?>()

        fun connect(url: String): HttpURLConnection = object : HttpURLConnection(URL(url)) {
            private val answer = answers[ranges.size.coerceAtMost(answers.lastIndex)].also { ranges += null }

            override fun setRequestProperty(key: String, value: String) {
                if (key == "Range") ranges[ranges.lastIndex] = value
            }

            override fun getResponseCode() = answer.first
            override fun getContentLengthLong() = fileBytes?.takeIf { answer.first == HTTP_OK } ?: -1
            override fun getHeaderField(name: String?) = if (name == "Content-Range" && fileBytes != null) "bytes 5-${fileBytes - 1}/$fileBytes" else null
            override fun getInputStream(): InputStream = body(answer.second)
            override fun connect() = Unit
            override fun disconnect() = Unit
            override fun usingProxy() = false
        }
    }

    private fun installer(server: Server, unpacked: MutableList<ModelSpec> = mutableListOf(), device: Device = Device()) =
        ModelInstaller(ModelStore(folder.root), device, server::connect, unpack = { _, spec, _ -> unpacked += spec })

    private suspend fun failure(block: suspend () -> Unit): ErrorName {
        try {
            block()
        } catch (error: LectriceError) {
            return error.name
        }
        fail("no error")
        error("unreachable")
    }

    @Test
    fun `a download resumes from the part file and a wrong archive is fetched again once`() = runTest {
        val server = Server(listOf(HttpURLConnection.HTTP_PARTIAL to ByteArray(10), HttpURLConnection.HTTP_OK to ByteArray(20)))
        val unpacked = mutableListOf<ModelSpec>()
        val installer = installer(server, unpacked)
        installer.partFile(spec).apply { parentFile.mkdirs() }.writeBytes(ByteArray(5))

        val name = failure { installer.install(spec, network = null) }

        assertEquals(ErrorName.ModelChecksumMismatch, name)
        // Each copy is continued while it grows, and given up when the server has no more for it.
        assertEquals(listOf("bytes=5-", "bytes=15-", "bytes=20-", null, "bytes=20-"), server.ranges)
        assertFalse(installer.partFile(spec).exists())
        assertEquals(emptyList<ModelSpec>(), unpacked)
    }

    @Test
    fun `a download that an earlier run of the app left is there, paused, with its wish for Wi-Fi`() = runTest {
        val interrupted = installer(Server(listOf(HttpURLConnection.HTTP_FORBIDDEN to ByteArray(0))))
        assertNull(interrupted.progress.value)
        interrupted.partFile(ModelSpec.Small).apply { parentFile.mkdirs() }.writeBytes(ByteArray(5))
        failure { interrupted.install(ModelSpec.Small, DownloadNetwork.WifiOnly) }

        val restarted = installer(Server(emptyList()))
        val left = restarted.progress.value!!
        assertEquals(Triple(ModelSpec.Small, 5L, true), Triple(left.spec, left.doneBytes, left.wifiOnly))
        assertTrue((left.state as ModelInstallState.Downloading).paused)

        restarted.discard(ModelSpec.Small)
        val again = installer(Server(emptyList()))
        assertEquals(null to null, again.progress.value to again.networkChoice(ModelSpec.Small))
    }

    /** A download from version 0.1.0, which kept no answer, or one that began on Wi-Fi. */
    @Test
    fun `mobile data is used only after a yes, and the yes holds after a restart`() = runTest {
        val server = Server(listOf(HttpURLConnection.HTTP_FORBIDDEN to ByteArray(0)))
        val device = Device(onMobileData = true)
        val unasked = launch { installer(server, device = device).install(spec, network = null) }
        delay(60_000)
        assertEquals(0, server.ranges.size)
        unasked.cancelAndJoin()

        failure { installer(server, device = device).install(spec, DownloadNetwork.Any) }
        assertEquals(1, server.ranges.size)
        val restarted = installer(server, device = device)
        assertEquals(DownloadNetwork.Any, restarted.networkChoice(spec))
        failure { restarted.install(spec, network = null) }
        assertEquals(2, server.ranges.size)
    }

    @Test
    fun `a part file of a model that is installed by now is no download`() {
        val store = ModelStore(folder.root)
        store.dir(spec).mkdirs()
        store.markInstalled(spec)
        val first = installer(Server(emptyList()))
        first.partFile(spec).apply { parentFile.mkdirs() }.writeBytes(ByteArray(5))

        assertNull(installer(Server(emptyList())).progress.value)
    }

    /** What became of Full quality on 2026-10-26: 700 MB were loaded before the app gave up. */
    @Test
    fun `a file of another size is refused before its first byte is loaded`() = runTest {
        for ((status, part) in listOf(HttpURLConnection.HTTP_OK to 0, HttpURLConnection.HTTP_PARTIAL to 5)) {
            val server = Server(listOf(status to ByteArray(20)), fileBytes = spec.info.downloadBytes - 20_434) { fail("loaded"); error("unreachable") }
            val installer = installer(server)
            if (part > 0) installer.partFile(spec).writeBytes(ByteArray(part))

            val name = failure { installer.install(spec, network = null) }

            assertEquals(ErrorName.ModelChecksumMismatch, name)
            assertEquals(1, server.ranges.size)
            assertFalse(installer.partFile(spec).exists())
        }
    }

    @Test
    fun `a file of the right size is loaded from the start or goes on`() = runTest {
        val server = Server(listOf(HttpURLConnection.HTTP_PARTIAL to ByteArray(10), HttpURLConnection.HTTP_FORBIDDEN to ByteArray(0)), fileBytes = spec.info.downloadBytes)
        val installer = installer(server)
        installer.partFile(spec).apply { parentFile.mkdirs() }.writeBytes(ByteArray(5))

        assertEquals(ErrorName.ModelDownloadFailed, failure { installer.install(spec, network = null) })

        assertEquals(listOf("bytes=5-", "bytes=15-"), server.ranges)
        assertEquals(15L, installer.downloadedBytes(spec))
    }

    /** Versions before 0.2.1 took Full quality from an address whose file was replaced: that part doesn't fit the new one. */
    @Test
    fun `a part of Full quality from its old address is never continued, and is removed with its yes to mobile data`() = runTest {
        val downloads = folder.root.resolve("models/.download").apply { mkdirs() }
        downloads.resolve("kokoro-en-v1_0-fp32.tar.bz2.part").writeBytes(ByteArray(5))
        downloads.resolve("kokoro-en-v1_0-fp32.any-network").createNewFile()
        val server = Server(listOf(HttpURLConnection.HTTP_FORBIDDEN to ByteArray(0)))
        val installer = installer(server)

        assertEquals(null to null, installer.progress.value to installer.networkChoice(ModelSpec.Full))
        failure { installer.install(ModelSpec.Full, network = null) }
        assertEquals(listOf<String?>(null), server.ranges)

        installer.removeLeftovers()
        assertEquals(emptyList<String>(), downloads.list()?.toList())
    }

    @Test
    fun `a server whose file ends before the part file is asked from the start again`() = runTest {
        val server = Server(listOf(416 to ByteArray(0), HttpURLConnection.HTTP_OK to ByteArray(20)))
        val installer = installer(server)
        installer.partFile(spec).apply { parentFile.mkdirs() }.writeBytes(ByteArray(5))

        val name = failure { installer.install(spec, network = null) }

        assertEquals(ErrorName.ModelChecksumMismatch, name)
        assertEquals(listOf("bytes=5-", null, "bytes=20-"), server.ranges)
        assertFalse(installer.partFile(spec).exists())
    }

    @Test
    fun `eight tries that bring nothing end the download and keep what was loaded`() = runTest {
        val stuck = object : InputStream() {
            override fun read(): Int = throw SocketTimeoutException("stuck")
        }
        val server = Server(listOf(HttpURLConnection.HTTP_PARTIAL to ByteArray(0))) { stuck }
        val installer = installer(server)
        installer.partFile(spec).apply { parentFile.mkdirs() }.writeBytes(ByteArray(5))

        val name = failure { installer.install(spec, network = null) }

        assertEquals(ErrorName.ModelDownloadFailed, name)
        assertEquals(List(8) { "bytes=5-" }, server.ranges)
        assertEquals(5L, installer.downloadedBytes(spec))
        assertTrue("took ${currentTime / 1000} s of waits", currentTime in 60_000..120_000)
    }

    @Test
    fun `at the full size the download is complete although the connection stays open`() = runTest {
        // Right size, wrong bytes: the checksum refuses it, and no state in between says that a try failed.
        val server = Server(listOf(HttpURLConnection.HTTP_OK to ByteArray(0))) { HeldOpen(spec.info.downloadBytes) }
        val installer = installer(server)
        val states = mutableListOf<ModelInstallState>()
        installer.publish(DownloadProgress(spec, 0, spec.info.downloadBytes, null, ModelInstallState.NotInstalled, wifiOnly = false))
        val watching = CoroutineScope(Dispatchers.Unconfined).launch { installer.progress.collect { progress -> progress?.let { states += it.state } } }

        val name = failure { installer.install(spec, network = null) }
        watching.cancel()

        assertEquals(ErrorName.ModelChecksumMismatch, name)
        assertEquals("the server has nothing better, so it is loaded once", listOf<String?>(null), server.ranges)
        val downloading = states.filterIsInstance<ModelInstallState.Downloading>()
        assertFalse(downloading.any { it.retryingSoon || it.doneBytes == it.totalBytes })
        assertEquals("checking shows after the last byte", ModelInstallState.Installing, states.last())
    }

    @Test
    fun `no speed is shown while the download is checked`() = runTest {
        val installer = ModelInstaller(ModelStore(folder.root), Device(), Server(emptyList())::connect, unpack = { _, _, _ -> }, checksum = { spec.archiveSha256 })
        val downloading = ModelInstallState.Downloading(1, spec.info.downloadBytes, paused = false, waitingForNetwork = false, waitingForWifi = false)
        installer.publish(DownloadProgress(spec, 1, spec.info.downloadBytes, bytesPerSecond = 1_000, downloading, wifiOnly = false))
        installer.partFile(spec).apply { parentFile.mkdirs() }.let { RandomAccessFile(it, "rw").use { file -> file.setLength(spec.info.downloadBytes) } }
        installer.install(spec, network = null)

        val shown = installer.progress.value!!
        assertEquals(ModelInstallState.Installing to null, shown.state to shown.bytesPerSecond)
    }

    /** Sends [size] zero bytes and then hangs until the read times out. */
    private class HeldOpen(private val size: Long) : InputStream() {
        private var sent = 0L

        override fun read(): Int = throw UnsupportedOperationException()

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (sent == size) throw SocketTimeoutException("held open")
            val count = minOf(length.toLong(), size - sent).toInt()
            buffer.fill(0, offset, offset + count)
            sent += count
            return count
        }
    }

    @Test
    fun `server errors are retried, then the download fails`() = runTest {
        val server = Server(listOf(HttpURLConnection.HTTP_UNAVAILABLE to ByteArray(0)))

        val name = failure { installer(server).install(spec, network = null) }

        assertEquals(ErrorName.ModelDownloadFailed, name)
        assertEquals(8, server.ranges.size)
    }

    @Test
    fun `an imported file that is no known model is refused and not kept`() {
        val installer = installer(Server(emptyList()))

        val name = try {
            installer.importArchive({ ByteArrayInputStream(ByteArray(64)) })
            null
        } catch (error: LectriceError) {
            error.name
        }

        assertEquals(ErrorName.ModelChecksumMismatch, name)
        assertNull(folder.root.resolve("models/.download").listFiles()?.firstOrNull())
    }

    @Test
    fun `an imported file larger than every known archive, or one that breaks off, is refused and not kept`() {
        val endless = object : InputStream() {
            override fun read() = 0
            override fun read(buffer: ByteArray, offset: Int, length: Int) = length
        }
        val broken = object : InputStream() {
            override fun read(): Int = throw java.io.IOException("gone")
        }
        val names = listOf(endless, broken).map { input -> runCatching { installer(Server(emptyList())).importArchive({ input }) }.exceptionOrNull() as LectriceError }

        assertEquals(listOf(ErrorName.ModelChecksumMismatch, ErrorName.FileUnreadable), names.map { it.name })
        assertNull(folder.root.resolve("models/.download").listFiles()?.firstOrNull())
    }

    @Test
    fun `an import from an app that stalls leaves the installer free for a download`() {
        val installer = installer(Server(emptyList()))
        val stalled = java.util.concurrent.CountDownLatch(1)
        val goOn = java.util.concurrent.CountDownLatch(1)
        val input = object : InputStream() {
            override fun read(): Int {
                stalled.countDown()
                goOn.await()
                return -1
            }
        }
        val importing = kotlin.concurrent.thread { runCatching { installer.importArchive({ input }) } }
        stalled.await()

        val install = kotlin.concurrent.thread { synchronized(installer) {} }
        install.join(STALL_LIMIT_MS)

        assertEquals("the lock of the installation is taken", false, install.isAlive)
        goOn.countDown()
        importing.join()
        install.join()
    }

    /** Any file counts as [spec]'s archive. */
    private fun importer(unpacked: MutableList<ModelSpec>) =
        ModelInstaller(ModelStore(folder.root), Device(), Server(emptyList())::connect, { _, spec, target -> unpacked += spec; target.resolve("model.onnx").writeText("x") }) { spec.archiveSha256 }

    @Test
    fun `importing a model that is installed leaves the installed one as it is`() {
        val store = ModelStore(folder.root)
        store.dir(spec).mkdirs()
        store.markInstalled(spec)
        val unpacked = mutableListOf<ModelSpec>()

        val imported = importer(unpacked).importArchive({ ByteArrayInputStream(ByteArray(64)) })

        assertEquals(ImportedArchive(spec, alreadyInstalled = true), imported)
        assertEquals(emptyList<ModelSpec>(), unpacked)
        assertTrue(store.isInstalled(spec))
        assertNull(folder.root.resolve("models/.download").listFiles()?.firstOrNull())
    }

    /** Its card said "Checking and unpacking the voice…", without a button, until the app was started again. */
    @Test
    fun `an import leaves a paused download paused, also one that ends without a model`() {
        val paused = ModelInstallState.Downloading(5, 10, paused = true, waitingForNetwork = false, waitingForWifi = false)
        val installer = importer(mutableListOf())
        for (waiting in listOf(ModelSpec.Small, spec)) {
            val download = DownloadProgress(waiting, 5, 10, bytesPerSecond = null, paused, wifiOnly = true)
            installer.publish(download)
            var asked = 0
            runCatching { installer.importArchive({ ByteArrayInputStream(ByteArray(64)) }) { ++asked > 2 } }
            assertEquals(download, installer.progress.value)
        }
        installer.importArchive({ ByteArrayInputStream(ByteArray(64)) })
        assertEquals(paused, installer.progress.value?.state)
    }

    @Test
    fun `a cancelled import, while copying or after unpacking, leaves nothing behind`() {
        val unpacked = mutableListOf<ModelSpec>()
        var asked = 0
        val whileCopying = runCatching { importer(unpacked).importArchive({ ByteArrayInputStream(ByteArray(64)) }) { true } }.exceptionOrNull()
        val recognized = mutableListOf<ModelSpec>()
        val afterUnpacking = runCatching { importer(unpacked).importArchive({ ByteArrayInputStream(ByteArray(64)) }, { recognized += it }) { ++asked > 2 } }.exceptionOrNull()

        assertEquals("named before it is unpacked", listOf(spec), recognized)
        assertTrue(whileCopying is kotlinx.coroutines.CancellationException)
        assertTrue(afterUnpacking is kotlinx.coroutines.CancellationException)
        assertEquals(listOf(spec), unpacked)
        assertFalse(ModelStore(folder.root).isInstalled(spec))
        assertEquals(listOf(".download"), folder.root.resolve("models").list()?.toList())
        assertNull(folder.root.resolve("models/.download").listFiles()?.firstOrNull())
    }

    @Test
    fun `what a killed import left is removed, a paused download is kept`() {
        val installer = installer(Server(emptyList()))
        val models = folder.root.resolve("models")
        models.resolve(".download").mkdirs()
        models.resolve(".download/import.tar.bz2").writeBytes(ByteArray(8))
        installer.partFile(spec).writeBytes(ByteArray(8))
        models.resolve("${spec.info.id}.unpacking/espeak-ng-data").mkdirs()
        models.resolve(spec.info.id).mkdirs()

        installer.removeLeftovers()

        assertEquals(listOf(installer.partFile(spec).name), models.resolve(".download").list()?.toList())
        assertEquals(setOf(".download", spec.info.id), models.list()?.toSet())
    }

    /** The released archive itself; skipped unless `LECTRICE_MODEL_ARCHIVES` names the folder that holds it. */
    @Test
    fun `an imported released archive is the model its checksum says`() {
        val archive = System.getenv("LECTRICE_MODEL_ARCHIVES")?.let { java.io.File(it, "${spec.archiveRoot}.tar.bz2") }
        assumeTrue(archive?.isFile == true)
        val unpacked = mutableListOf<ModelSpec>()

        assertEquals(ImportedArchive(spec, alreadyInstalled = false), installer(Server(emptyList()), unpacked).importArchive({ archive!!.inputStream() }))

        assertEquals(listOf(spec), unpacked)
        assertEquals(listOf(spec), ModelStore(folder.root).installed())
    }
}
