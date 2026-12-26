package app.lectrice.core.work

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Looper
import app.lectrice.core.data.CoreEngine
import app.lectrice.core.data.CoreExportRepository
import app.lectrice.core.data.EngineFactory
import app.lectrice.core.data.EngineHost
import app.lectrice.core.data.InstallerDevice
import app.lectrice.core.data.ModelInstaller
import app.lectrice.core.data.ModelStore
import app.lectrice.core.data.RustCore
import app.lectrice.core.model.AppSettings
import app.lectrice.core.model.DocumentSummary
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.ImportQueue
import app.lectrice.core.model.ImportResult
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.PdfInfo
import app.lectrice.core.model.PdfSource
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PrepareRequest
import app.lectrice.core.model.SettingsStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.io.File
import java.lang.reflect.Proxy
import java.time.Duration

/** A PDF that is added goes on when the app is swiped away: Android leaves an app with a foreground service alone. */
@RunWith(RobolectricTestRunner::class)
@Config(application = ImportWorkTest.App::class)
class ImportWorkTest {
    private val app = RuntimeEnvironment.getApplication() as App

    @After
    fun end() = app.scope.cancel()

    private fun until(what: String, isDone: () -> Boolean) {
        val deadline = System.nanoTime() + WAIT_NS
        while (!isDone()) {
            check(System.nanoTime() < deadline) { "no $what" }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            Thread.sleep(5)
        }
    }

    private fun startedService(): Intent? = shadowOf(app).nextStartedService

    @Test
    fun `nothing runs without an import`() {
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(app.workCenter.hasWork())
        assertNull(startedService())
    }

    @Test
    fun `an import holds the service from the start until its end`() {
        app.imports.enqueue(PdfSource("content://invented"))
        var intent: Intent? = null
        until("service") { startedService()?.also { intent = it } != null }
        assertEquals(BackgroundWorkService::class.java.name, intent?.component?.className)

        val controller = Robolectric.buildService(BackgroundWorkService::class.java, intent).create().startCommand(0, 1)
        val service = shadowOf(controller.get())
        val notification = service.lastForegroundNotification
        assertEquals("Adding a PDF", notification.extras.getString(Notification.EXTRA_TITLE))
        assertFalse("the file's name is private", notification.extras.keySet().any { "invented" in notification.extras.get(it).toString() })
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, controller.get().foregroundServiceType)

        controller.get().onTaskRemoved(Intent())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(30))
        assertFalse(service.isStoppedBySelf)

        app.library.finish.complete(Unit)
        until("end") { service.isStoppedBySelf }
        assertFalse(app.workCenter.hasWork())
        assertTrue(results().isEmpty())
    }

    /** Android closes an app whose service ends while a start of it is on its way; the number of the last one it saw prevents that. */
    @Test
    fun `the service ends by the number of its last start`() {
        app.imports.enqueue(PdfSource("content://invented"))
        val controller = Robolectric.buildService(BackgroundWorkService::class.java, Intent()).create().startCommand(0, 1).startCommand(0, 2)
        app.library.finish.complete(Unit)
        until("end") { shadowOf(controller.get()).isStoppedBySelf }
        assertEquals(2, shadowOf(controller.get()).stopSelfId)
    }

    private fun results(): List<Notification> =
        app.getSystemService(NotificationManager::class.java).activeNotifications.filter { it.notification.channelId == BackgroundWorkService.CHANNEL_RESULTS }.map { it.notification }

    private fun title(notification: Notification) = notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString()

    /** Adds one that can't be read, and waits until the app has noticed. */
    private fun failToImport() {
        Thread.sleep(SETTLE_MS)
        ShadowLog.clear()
        app.library.finish.completeExceptionally(LectriceError(ErrorName.PdfInvalid))
        app.imports.enqueue(PdfSource("content://invented"))
        until("failure") { ShadowLog.getLogs().any { "import failed PdfInvalid" in it.msg } }
    }

    @Test
    fun `an import that fails after the app was swiped away is told, without the file's name`() {
        app.workCenter.onAppInFront(true)
        app.workCenter.onAppInFront(false)
        failToImport()
        until("notification") { results().map(::title) == listOf("A PDF couldn’t be added") }
        val shown = results().single().extras
        assertFalse(shown.keySet().any { "invented" in shown.get(it).toString() })
        assertFalse(ShadowLog.getLogs().any { "invented" in it.msg })
        failToImport()
        until("one for both") { results().map(::title) == listOf("2 PDFs couldn’t be added") }
        app.workCenter.onImportFailureShown()
        assertTrue(results().isEmpty())
    }

    @Test
    fun `an import that fails while the app is in front is told by the library alone`() {
        app.workCenter.onAppInFront(true)
        failToImport()
        Thread.sleep(SETTLE_MS)
        assertTrue(results().isEmpty())
        // Neither is it told later.
        app.workCenter.onAppInFront(false)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
        assertTrue(results().isEmpty())
    }

    @Test
    fun `a cancelled import is no failure`() {
        Thread.sleep(SETTLE_MS)
        val told = app.scope.async(start = CoroutineStart.UNDISPATCHED) { app.imports.results.first() }
        app.imports.enqueue(PdfSource("content://invented"))
        until("import") { app.imports.jobs.value.singleOrNull()?.running == true }
        app.imports.cancel(app.imports.jobs.value.single().key)
        until("outcome") { told.isCompleted }
        Thread.sleep(SETTLE_MS)
        assertTrue(results().isEmpty())
    }

    class App : Application(), WorkHost {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val library = SlowLibrary()
        val imports = ImportQueue(library, scope)
        override lateinit var engineHost: EngineHost
        override lateinit var workCenter: WorkCenter

        override fun onCreate() {
            super.onCreate()
            val models = ModelStore(File(filesDir, "models"))
            val core = RustCore(this, debug = false)
            engineHost = EngineHost(notUsed<CoreEngine>(), models, EngineFactory(models), NoSettings, scope) { null }
            val exports = CoreExportRepository(this, core, core.dataDir, engineHost)
            val prepare = PrepareCenter(NoRequests, notUsed(), { false }, { false }, scope)
            workCenter = WorkCenter(this, ModelInstaller(models, notUsed<InstallerDevice>()), exports, prepare, imports, engineHost, Silence, NoSettings, scope)
        }

        override fun systemPauseCause() = null
        override fun launchIntent() = Intent(this as Context, App::class.java)
    }

    class SlowLibrary : LibraryRepository by notUsed() {
        val finish = CompletableDeferred<Unit>()
        override suspend fun describe(source: PdfSource) = PdfInfo("invented.pdf", null)
        override suspend fun importPdf(source: PdfSource, info: PdfInfo): ImportResult {
            finish.await()
            return ImportResult(DocumentSummary("a", "Invented", "invented.pdf", 1, 1, 0, 0, null), alreadyInLibrary = false)
        }
    }

    private object NoRequests : PrepareStore {
        override fun load() = emptyMap<String, PrepareRequest>()
        override fun save(requests: Map<String, PrepareRequest>) = Unit
    }

    private object NoSettings : SettingsStore by notUsed() {
        override val settings = MutableStateFlow(AppSettings())
    }

    private object Silence : PlaybackController by notUsed() {
        override val state = MutableStateFlow(PlaybackState())
    }

    private companion object {
        const val WAIT_NS = 5_000_000_000L
        /** For the listeners on other threads, which nothing tells about. */
        const val SETTLE_MS = 300L
    }
}

/** For the members a test never reaches. */
private inline fun <reified T : Any> notUsed(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> error("${method.name} is not used here") } as T
