package app.lectrice.core.work

import android.app.Application
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Looper
import app.lectrice.core.data.BackgroundExports
import app.lectrice.core.data.CoreEngine
import app.lectrice.core.data.EngineFactory
import app.lectrice.core.data.EngineHost
import app.lectrice.core.data.InstallerDevice
import app.lectrice.core.data.ModelInstaller
import app.lectrice.core.data.ModelSpec
import app.lectrice.core.data.ModelStore
import app.lectrice.core.model.AppSettings
import app.lectrice.core.model.AudioExport
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.ExportRepository
import app.lectrice.core.model.ExportStatus
import app.lectrice.core.model.ImportQueue
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.PauseReason
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PrepareRequest
import app.lectrice.core.model.SettingsStore
import app.lectrice.core.model.SystemPauseCause
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import uniffi.lectrice_ffi.EngineConfig
import uniffi.lectrice_ffi.EngineStatus
import java.io.File
import java.time.Duration
import java.util.concurrent.CountDownLatch

/** Exports in the work service: what ends it, what is said then, and what brings an export back. */
@RunWith(RobolectricTestRunner::class)
@Config(application = ExportWorkTest.App::class)
class ExportWorkTest {
    private val app = RuntimeEnvironment.getApplication() as App
    private val exports get() = app.exports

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

    /** The service runs until its last export is no longer being made. */
    private fun work(end: (AudioExport) -> AudioExport) {
        val controller = Robolectric.buildService(BackgroundWorkService::class.java, Intent()).create().startCommand(0, 1)
        until("progress") { exports.looks > 1 }
        exports.change(end)
        until("end") { shadowOf(controller.get()).isStoppedBySelf }
    }

    private fun result(): Pair<String, String?>? =
        app.getSystemService(NotificationManager::class.java).activeNotifications.map { it.notification }.singleOrNull { it.channelId == BackgroundWorkService.CHANNEL_RESULTS }
            ?.extras?.run { getCharSequence(Notification.EXTRA_TITLE).toString() to getCharSequence(Notification.EXTRA_TEXT)?.toString() }

    private fun voiceIsGone(export: AudioExport) = export.copy(status = ExportStatus.Paused, pausedBy = PauseReason.EngineSwitch, error = ErrorName.SpeechEngineUnavailable)

    @Test
    fun `an export whose voice stopped says so, and goes on when a voice is loaded again`() {
        work(::voiceIsGone)
        assertEquals("Export paused · Invented" to "The voice stopped or can’t be loaded. It continues by itself when a voice works again.", result())
        shadowOf(app).clearStartedServices()

        app.engineHost.retry()

        until("service") { startedService() != null }
        assertEquals(ExportStatus.Running, exports.exports.value.single().status)
    }

    @Test
    fun `it goes on when the app comes to the front`() {
        work(::voiceIsGone)
        shadowOf(app).clearStartedServices()
        app.workCenter.onAppForeground()
        until("service") { startedService() != null }
        assertEquals(1, exports.wentOn)
    }

    @Test
    fun `it goes on when another voice model is chosen`() {
        work(::voiceIsGone)
        shadowOf(app).clearStartedServices()
        runBlocking { app.engineHost.modelChosen() }
        until("service") { startedService() != null }
        assertEquals(1, exports.wentOn)
    }

    @Test
    fun `an export that its user paused stays paused, whatever happens`() {
        work { it.copy(status = ExportStatus.Paused, pausedBy = PauseReason.User) }
        assertEquals("Export paused · Invented" to null, result())
        shadowOf(app).clearStartedServices()

        val looks = exports.looks
        app.engineHost.retry()
        app.workCenter.onAppForeground()
        app.workCenter.onPhoneCalm()
        until("look") { exports.looks >= looks + 3 }
        assertNull(startedService())
        assertEquals(0, exports.wentOn)
    }

    @Test
    fun `three sentences that can't be read are told, and stay with the user`() {
        work { it.copy(status = ExportStatus.Paused, pausedBy = PauseReason.User, error = ErrorName.SpeechSynthesisFailed) }
        assertEquals("Export paused · Invented" to "The voice could not read three sentences in a row. The finished parts are kept. Continue it in Lectrice.", result())
    }

    @Test
    fun `a finished audiobook says how many sentences are missing`() {
        work { it.copy(status = ExportStatus.Done, pausedBy = null, sentencesLeftOut = 1) }
        assertEquals("Audiobook ready · Invented" to "1 sentence could not be read.", result())
    }

    @Test
    fun `a finished audiobook with every sentence says no more than that`() {
        work { it.copy(status = ExportStatus.Done, pausedBy = null) }
        assertEquals("Audiobook ready · Invented" to null, result())
    }

    /** Android ends the service; no progress may stay behind that doesn't move any more. */
    @Test
    fun `the time limit is told, and no progress is left behind`() {
        val controller = Robolectric.buildService(BackgroundWorkService::class.java, Intent()).create().startCommand(0, 1)
        until("progress") { exports.looks > 1 }
        controller.get().onTimeout(1, 0)
        until("end") { shadowOf(controller.get()).isStoppedBySelf }
        assertEquals("Export paused · Invented" to "It continues when you open Lectrice.", result())
        assertTrue(shadowOf(controller.get()).notificationShouldRemoved)

        shadowOf(app).clearStartedServices()
        app.workCenter.onAppForeground()
        until("service") { startedService() != null }
        assertNotNull(exports.exports.value.single { it.status == ExportStatus.Running })
    }

    /** A listener presses Play: he gets the engine with more threads, or another model. */
    @Test
    fun `an export goes on after an engine was loaded for a listener, however long that takes`() {
        val controller = Robolectric.buildService(BackgroundWorkService::class.java, Intent()).create().startCommand(0, 1)
        until("progress") { exports.looks > 1 }
        val isLoaded = CountDownLatch(1)
        app.engine.isLoaded = isLoaded

        app.engineHost.retry()
        until("load") { exports.exports.value.single().status == ExportStatus.Paused }
        letTimePass()
        isLoaded.countDown()

        until("export") { exports.exports.value.single().status == ExportStatus.Running }
        assertFalse("the service goes on", shadowOf(controller.get()).isStoppedBySelf)
        assertNull(result())
    }

    @Test
    fun `nothing says any more that an export is paused when it is made again`() {
        work(::voiceIsGone)
        assertNotNull(result())
        app.engineHost.retry()
        until("export") { exports.exports.value.single().status == ExportStatus.Running }

        val looks = exports.looks
        Robolectric.buildService(BackgroundWorkService::class.java, Intent()).create().startCommand(0, 1)
        until("progress") { exports.looks > looks + 1 }
        assertNull(result())
    }

    /** It would be made without anybody who looks after heat and battery, for as long as Android lets the app live. */
    @Test
    fun `an export stays paused while Android refuses the service, until the app is opened`() {
        work { it.copy(status = ExportStatus.Paused, pausedBy = PauseReason.System) }
        exports.systemPauseCause.value = mapOf("a" to SystemPauseCause.Battery)
        shadowOf(app).clearStartedServices()

        app.refusesServices = true
        app.workCenter.onPhoneCalm()
        letTimePass()
        assertEquals(ExportStatus.Paused, exports.exports.value.single().status)

        app.refusesServices = false
        app.workCenter.onAppForeground()
        until("service") { startedService() != null }
        until("export") { exports.exports.value.single().status == ExportStatus.Running }
    }

    /** Else it would start for a moment, and be told as paused again, each time that the app is opened. */
    @Test
    fun `an export that waits for the charger isn't tried before it is there`() {
        work { it.copy(status = ExportStatus.Paused, pausedBy = PauseReason.System) }
        exports.systemPauseCause.value = mapOf("a" to SystemPauseCause.Battery)
        app.cause = SystemPauseCause.Battery
        shadowOf(app).clearStartedServices()

        app.workCenter.onAppForeground()
        letTimePass()
        assertNull(startedService())
        assertEquals(0, exports.wentOn)

        app.cause = null
        app.workCenter.onAppForeground()
        until("service") { startedService() != null }
        until("export") { exports.wentOn == 1 }
    }

    /** Some looks of the service. */
    private fun letTimePass() = repeat(60) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        Thread.sleep(5)
    }

    /** Its voice is loaded first, which takes seconds. */
    @Test
    fun `the service stays while an export is about to go on`() {
        work(::voiceIsGone)
        val isLoaded = CompletableDeferred<Unit>()
        exports.isLoaded = isLoaded
        app.workCenter.onAppForeground()
        until("service") { startedService() != null }

        val controller = Robolectric.buildService(BackgroundWorkService::class.java, Intent()).create().startCommand(0, 1)
        letTimePass()
        assertFalse("before", shadowOf(controller.get()).isStoppedBySelf)
        isLoaded.complete(Unit)
        until("export") { exports.exports.value.single().status == ExportStatus.Running }
        letTimePass()
        assertFalse("after", shadowOf(controller.get()).isStoppedBySelf)
    }

    /** Who allows Lectrice unrestricted battery can have the service started in the background, also when the six hours of the day are used up. */
    @Test
    fun `a service that Android starts and refuses to keep ends, and the exports wait for the app`() {
        val controller = Robolectric.buildService(BackgroundWorkService::class.java, Intent()).create()
        shadowOf(controller.get()).setThrowInStartForeground(ForegroundServiceStartNotAllowedException("Time limit already exhausted"))
        controller.startCommand(0, 1)
        until("end") { shadowOf(controller.get()).isStoppedBySelf }
        assertEquals(PauseReason.System to SystemPauseCause.TimeLimit, exports.exports.value.single().pausedBy to exports.systemPauseCause.value["a"])
    }

    class App : Application(), WorkHost {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val exports = FakeExports()
        val engine = LikeTheCore(exports)
        var cause: SystemPauseCause? = null
        /** Android does that while the app is closed. */
        @Volatile var refusesServices = false
        override lateinit var engineHost: EngineHost
        override lateinit var workCenter: WorkCenter

        override fun onCreate() {
            super.onCreate()
            val models = ModelStore(File(filesDir, "models")).apply { ModelSpec.entries.forEach { dir(it).mkdirs(); markInstalled(it) } }
            engineHost = EngineHost(engine, models, EngineFactory(models), Settings, scope) { null }
            val prepare = PrepareCenter(NoRequests, notUsed(), { false }, { false }, scope)
            workCenter = WorkCenter(this, ModelInstaller(models, notUsed<InstallerDevice>()), exports, prepare, ImportQueue(notUsed<LibraryRepository>(), scope), engineHost, Silence, Settings, { cause }, scope)
        }

        override fun launchIntent() = Intent(this as Context, App::class.java)
        override fun startForegroundService(service: Intent): ComponentName? = if (refusesServices) error("not from the background") else super.startForegroundService(service)
    }

    class FakeExports : BackgroundExports, ExportRepository by notUsed() {
        override val exports = MutableStateFlow(listOf(pausedExport("a", PauseReason.System).copy(status = ExportStatus.Running, pausedBy = null)))
        override val systemPauseCause = MutableStateFlow<Map<String, SystemPauseCause>>(emptyMap())
        @Volatile var looks = 0
        @Volatile var wentOn = 0
        @Volatile var isLoaded: CompletableDeferred<Unit>? = null

        fun change(by: (AudioExport) -> AudioExport) = exports.update { it.map(by) }

        override suspend fun refresh() {
            looks++
        }

        override suspend fun pauseAllForSystem(cause: SystemPauseCause) {
            systemPauseCause.value = exports.value.associate { it.id to cause }
            change { it.copy(status = ExportStatus.Paused, pausedBy = PauseReason.System) }
        }

        override suspend fun goOn(exportId: String) {
            isLoaded?.await()
            wentOn++
            change { it.copy(status = ExportStatus.Running, pausedBy = null, error = null) }
        }
    }

    /** While it loads an engine it has no exports under way: it says that the system has paused them, and nothing else about it. */
    class LikeTheCore(private val exports: FakeExports) : CoreEngine {
        @Volatile var isLoaded: CountDownLatch? = null

        override fun reload(config: EngineConfig): EngineStatus {
            exports.change { if (it.status == ExportStatus.Running) it.copy(status = ExportStatus.Paused, pausedBy = PauseReason.System) else it }
            isLoaded?.await()
            return EngineStatus.Ready("fake", loadMs = 1uL)
        }

        override fun unload() = Unit
    }

    private object NoRequests : PrepareStore {
        override fun load() = emptyMap<String, PrepareRequest>()
        override fun save(requests: Map<String, PrepareRequest>) = Unit
    }

    private object Settings : SettingsStore by notUsed() {
        override val settings = MutableStateFlow(AppSettings())
    }

    private object Silence : PlaybackController by notUsed() {
        override val state = MutableStateFlow(PlaybackState())
    }

    private companion object {
        const val WAIT_NS = 5_000_000_000L
    }
}
