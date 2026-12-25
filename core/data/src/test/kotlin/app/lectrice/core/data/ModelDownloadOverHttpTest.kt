package app.lectrice.core.data

import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.ModelInstallState
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

/**
 * Download, resume, checksum, unpack and install through real HTTP with the real archives: the catalog pins their
 * hashes, so no made-up file would do. Skipped unless `LECTRICE_MODEL_ARCHIVES` names the folder that holds them. `tar`
 * stands in for the core's unpacker, which is an arm64 library.
 */
@RunWith(Parameterized::class)
class ModelDownloadOverHttpTest(private val spec: ModelSpec) {
    @get:Rule val folder = TemporaryFolder()
    private val archive = System.getenv("LECTRICE_MODEL_ARCHIVES")?.let { File(it, spec.url.substringAfterLast('/')) }
    private lateinit var server: HttpServer
    private val offsets = mutableListOf<Long>()
    private var cutAt: Long? = null

    /** The connection that is cut or complete stays open instead of closing. */
    private var staysOpen = false
    private val release = CountDownLatch(1)

    @Before
    fun startServer() {
        assumeTrue("the archive isn't here", archive?.isFile == true)
        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/") { exchange ->
            exchange.responseHeaders.add("Location", "http://127.0.0.1:${server.address.port}/asset")
            exchange.sendResponseHeaders(HttpURLConnection.HTTP_MOVED_TEMP, -1)
            exchange.close()
        }
        server.createContext("/asset", ::sendArchive)
        server.executor = Executors.newCachedThreadPool()
        server.start()
    }

    @After
    fun stopServer() {
        release.countDown()
        if (::server.isInitialized) server.stop(0)
    }

    private fun sendArchive(exchange: HttpExchange) {
        val size = archive!!.length()
        val from = exchange.requestHeaders.getFirst("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toLong() ?: 0
        offsets += from
        val end = cutAt?.takeIf { from < it } ?: size
        // Length 0 means "not announced" here.
        val announced = if (staysOpen && cutAt == null) 0 else size - from
        exchange.sendResponseHeaders(if (from > 0) HttpURLConnection.HTTP_PARTIAL else HttpURLConnection.HTTP_OK, announced)
        archive.inputStream().use { input ->
            input.channel.position(from)
            val buffer = ByteArray(BUFFER_BYTES)
            var left = end - from
            while (left > 0) {
                val read = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                exchange.responseBody.write(buffer, 0, read)
                left -= read
            }
            exchange.responseBody.flush()
        }
        if (staysOpen && end != size || announced == 0L) release.await()
        // Closing before every announced byte was sent breaks the connection.
        exchange.close()
    }

    private val device = object : InstallerDevice {
        override fun freeBytes() = Long.MAX_VALUE / 2
        override fun isMetered() = false
        override fun hasNetwork(wifiOnly: Boolean) = true
    }

    private fun installer(store: ModelStore, unpack: (File, ModelSpec, File) -> Unit = ::untar) =
        ModelInstaller(store, device, { url -> URL("http", "127.0.0.1", server.address.port, URL(url).file).openConnection() as HttpURLConnection }, unpack)

    private fun untar(archive: File, spec: ModelSpec, target: File) {
        val paths = spec.keep.map { "${spec.archiveRoot}/$it" }
        val exit = ProcessBuilder(listOf("tar", "-xjf", archive.path, "-C", target.path, "--strip-components=1") + paths).inheritIO().start().waitFor()
        // Like the core, it leaves out what an archive doesn't have (sherpa-onnx's has no NOTICE); tar ends with 2 then.
        check(exit == 0 || exit == TAR_NAME_NOT_FOUND) { "tar failed" }
    }

    @Test
    fun `the archive is redirected, downloaded, checked, unpacked and installed`() = runTest {
        val store = ModelStore(folder.root)

        installer(store).install(spec, network = null)

        assertTrue(store.isInstalled(spec))
        assertTrue(File(store.dir(spec), spec.modelFile).isFile)
        assertEquals(listOf(0L), offsets)
        assertFalse(installer(store).partFile(spec).exists())
    }

    @Test
    fun `a connection cut just before the end resumes there and shows why it waits`() = runTest {
        val store = ModelStore(folder.root)
        cutAt = spec.info.downloadBytes - 1
        val states = mutableListOf<ModelInstallState>()
        val installer = installer(store)
        val watching = CoroutineScope(Dispatchers.Unconfined).launch { installer.progress.collect { progress -> progress?.let { states += it.state } } }

        installer.install(spec, network = null)
        watching.cancel()

        assertTrue(store.isInstalled(spec))
        assertEquals(listOf(0L, spec.info.downloadBytes - 1), offsets)
        assertTrue(states.any { it is ModelInstallState.Downloading && it.retryingSoon })
    }

    @Test
    fun `last bytes that hang come over a new connection`() = runTest {
        val store = ModelStore(folder.root)
        cutAt = spec.info.downloadBytes - 100_000
        staysOpen = true

        installer(store).install(spec, network = null)

        assertTrue(store.isInstalled(spec))
        assertEquals(listOf(0L, spec.info.downloadBytes - 100_000), offsets)
    }

    @Test
    fun `a connection that stays open after the last byte is a finished download`() = runTest {
        val store = ModelStore(folder.root)
        staysOpen = true
        val states = mutableListOf<ModelInstallState>()
        val installer = installer(store)
        val watching = CoroutineScope(Dispatchers.Unconfined).launch { installer.progress.collect { progress -> progress?.let { states += it.state } } }

        installer.install(spec, network = null)
        watching.cancel()

        assertTrue(store.isInstalled(spec))
        assertEquals(listOf(0L), offsets)
        assertFalse(states.any { it is ModelInstallState.Downloading && it.retryingSoon })
    }

    @Test
    fun `a failure after the last byte is about the install, and a retry downloads nothing`() = runTest {
        val store = ModelStore(folder.root)
        val failure = runCatching { installer(store) { _, _, _ -> throw IOException("read-only") }.install(spec, network = null) }.exceptionOrNull()

        assertEquals(ErrorName.StorageFailed, (failure as LectriceError).name)
        assertFalse(store.isInstalled(spec))

        installer(store).install(spec, network = null)
        assertTrue(store.isInstalled(spec))
        assertEquals("the second install starts from the finished download", listOf(0L), offsets)
    }

    companion object {
        private const val BUFFER_BYTES = 1 shl 16
        private const val TAR_NAME_NOT_FOUND = 2

        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun models() = ModelSpec.entries
    }
}
