package app.lectrice.core.work

import android.app.Application
import app.lectrice.core.data.CoreEngine
import app.lectrice.core.data.CoreExportRepository
import app.lectrice.core.data.EngineFactory
import app.lectrice.core.data.EngineHost
import app.lectrice.core.data.InstallerDevice
import app.lectrice.core.data.ModelInstaller
import app.lectrice.core.data.ModelSpec
import app.lectrice.core.data.ModelStore
import app.lectrice.core.data.RustCore
import app.lectrice.core.model.AppSettings
import app.lectrice.core.model.ImportQueue
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PrepareRequest
import app.lectrice.core.model.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import uniffi.lectrice_ffi.EngineConfig
import uniffi.lectrice_ffi.EngineStatus
import java.io.File
import java.lang.reflect.Proxy

/** How fast each voice model is on this phone, as the reading tells it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MeasuredSpeedTest {
    private val app = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val store = ModelStore(File(app.filesDir, "models")).apply { ModelSpec.entries.forEach { dir(it).mkdirs(); markInstalled(it) } }
    private val settings = object : SettingsStore by notUsed() {
        override val settings = MutableStateFlow(AppSettings(activeModelId = ModelSpec.Full.info.id))
        override fun update(change: (AppSettings) -> AppSettings) = settings.update(change)
    }
    private val playback = object : PlaybackController by notUsed() {
        override val state = MutableStateFlow(PlaybackState(documentId = "a", currentSentenceId = 1))
    }
    private val engine = EngineHost(AnyEngine, store, EngineFactory(store), settings, scope) { null }
    private val models = models()

    private fun models(): AndroidVoiceModels {
        val core = RustCore(app, debug = false)
        val installer = ModelInstaller(store, notUsed<InstallerDevice>())
        val requests = object : PrepareStore {
            override fun load() = emptyMap<String, PrepareRequest>()
            override fun save(requests: Map<String, PrepareRequest>) = Unit
        }
        val work = WorkCenter(app, installer, CoreExportRepository(app, core, core.dataDir, engine), PrepareCenter(requests, notUsed(), { false }, { false }, scope), ImportQueue(notUsed<LibraryRepository>(), scope), engine, playback, settings, scope)
        return AndroidVoiceModels(app, store, installer, work, engine, settings, playback, onModelChanged = { runBlocking { engine.modelChanged() } }, scope)
    }

    @After
    fun end() = scope.cancel()

    private fun load() = runBlocking { engine.ensureLoaded() }

    private fun nextSentence() = playback.state.update { it.copy(currentSentenceId = checkNotNull(it.currentSentenceId) + 1) }

    private fun measure(rtf: Float?) = playback.state.update { it.copy(rtf = rtf) }

    private fun speeds() = listOf(ModelSpec.Full, ModelSpec.Fast).map { models.rtf(it.info.id) }

    @Test
    fun `another model isn't as fast as the one before it was`() {
        val unknown = speeds().last()
        load()
        measure(1.76f)
        assertEquals(listOf(1.76f, unknown), speeds())

        models.use(ModelSpec.Fast.info.id)
        load()
        nextSentence()
        assertEquals("nothing is measured yet", listOf(1.76f, unknown), speeds())
        measure(null)
        measure(0.4f)
        assertEquals(listOf(1.76f, 0.4f), speeds())
    }

    private object AnyEngine : CoreEngine {
        override fun reload(config: EngineConfig): EngineStatus = EngineStatus.Ready("fake", loadMs = 1uL)
        override fun unload() = Unit
    }
}

/** For the members a test never reaches. */
private inline fun <reified T : Any> notUsed(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> error("${method.name} is not used here") } as T
