package app.lectrice.core.work

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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

    class App : Application(), WorkHost {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val exports = FakeExports()
        override lateinit var engineHost: EngineHost
        override lateinit var workCenter: WorkCenter

        override fun onCreate() {
            super.onCreate()
            val models = ModelStore(File(filesDir, "models")).apply { ModelSpec.entries.forEach { dir(it).mkdirs(); markInstalled(it) } }
            engineHost = EngineHost(AnyEngine, models, EngineFactory(models), Settings, scope) { null }
            val prepare = PrepareCenter(NoRequests, notUsed(), { false }, { false }, scope)
            workCenter = WorkCenter(this, ModelInstaller(models, notUsed<InstallerDevice>()), exports, prepare, ImportQueue(notUsed<LibraryRepository>(), scope), engineHost, Silence, Settings, scope)
        }

        override fun systemPauseCause() = null
        override fun launchIntent() = Intent(this as Context, App::class.java)
    }

    class FakeExports : BackgroundExports, ExportRepository by notUsed() {
        override val exports = MutableStateFlow(listOf(pausedExport("a", PauseReason.System).copy(status = ExportStatus.Running, pausedBy = null)))
        override val systemPauseCause = MutableStateFlow<Map<String, SystemPauseCause>>(emptyMap())
        @Volatile var looks = 0
        @Volatile var wentOn = 0

        fun change(by: (AudioExport) -> AudioExport) = exports.update { it.map(by) }

        override suspend fun refresh() {
            looks++
        }

        override suspend fun pauseAllForSystem(cause: SystemPauseCause) {
            systemPauseCause.value = exports.value.associate { it.id to cause }
            change { it.copy(status = ExportStatus.Paused, pausedBy = PauseReason.System) }
        }

        override suspend fun goOn(exportId: String) {
            wentOn++
            change { it.copy(status = ExportStatus.Running, pausedBy = null, error = null) }
        }
    }

    private object AnyEngine : CoreEngine {
        override fun reload(config: EngineConfig): EngineStatus = EngineStatus.Ready("fake", loadMs = 1uL)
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
