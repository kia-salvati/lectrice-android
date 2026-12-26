package app.lectrice.core.data

import app.lectrice.core.model.AppSettings
import app.lectrice.core.model.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Speech is asked for on the player's own thread, and another model can be chosen at any moment. */
class EngineHostSpeakTest {
    @get:Rule val folder = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val engine = FakeEngine()
    private val settings = object : SettingsStore by NoSettings {
        override val settings = MutableStateFlow(AppSettings())
    }
    private val models by lazy { ModelStore(folder.root) }
    private val host by lazy { EngineHost(engine, models, EngineFactory(models), settings, scope) { null } }

    @After
    fun end() = scope.cancel()

    private fun install(vararg specs: ModelSpec) = specs.forEach {
        models.dir(it).mkdirs()
        models.markInstalled(it)
    }

    private fun choose(spec: ModelSpec) {
        settings.settings.value = AppSettings(activeModelId = spec.info.id)
        runBlocking { host.modelChanged() }
    }

    private fun modelInUse(): ModelSpec = checkNotNull(host.loadedModel())

    @Test
    fun `without a voice nothing is asked for`() {
        assertEquals(null, host.speak { error("asked") })
    }

    @Test
    fun `it is said with the model that is chosen, which is loaded for it`() {
        install(ModelSpec.Fast, ModelSpec.Full)
        assertEquals(ModelSpec.Fast, host.speak(::modelInUse))
        choose(ModelSpec.Full)
        assertEquals(ModelSpec.Full, host.speak(::modelInUse))
    }

    @Test
    fun `a model that is chosen while the one before still loads is the one that speaks`() {
        install(ModelSpec.Fast, ModelSpec.Full)
        val change = CountDownLatch(1)
        engine.whileLoading = {
            engine.whileLoading = {}
            settings.settings.value = AppSettings(activeModelId = ModelSpec.Full.info.id)
            // It waits for this load to end.
            CompletableFuture.runAsync {
                change.countDown()
                runBlocking { host.modelChanged() }
            }
            change.await()
            Thread.sleep(50)
        }
        assertEquals(ModelSpec.Full, host.speak(::modelInUse))
    }

    @Test
    fun `another model is loaded only after the sentence that is being made`() {
        install(ModelSpec.Fast, ModelSpec.Full)
        val begun = CountDownLatch(1)
        val made = CountDownLatch(1)
        val sentence = CompletableFuture.supplyAsync {
            host.speak {
                begun.countDown()
                made.await()
            }
        }
        begun.await()
        choose(ModelSpec.Full)
        val loads = engine.loads
        val next = CompletableFuture.supplyAsync { host.speak(::modelInUse) }
        Thread.sleep(100)
        assertEquals("loaded beside the old one", loads, engine.loads)
        assertFalse(next.isDone)
        made.countDown()
        sentence.get(WAIT_S, TimeUnit.SECONDS)
        assertEquals(ModelSpec.Full, next.get(WAIT_S, TimeUnit.SECONDS))
        assertTrue(engine.isLoaded)
    }

    @Test
    fun `two sentences are made at the same time`() {
        install(ModelSpec.Fast)
        val both = CountDownLatch(2)
        val sentences = List(2) {
            CompletableFuture.supplyAsync {
                host.speak {
                    both.countDown()
                    both.await(WAIT_S, TimeUnit.SECONDS)
                }
            }
        }
        assertEquals(listOf(true, true), sentences.map { it.get(WAIT_S, TimeUnit.SECONDS) })
    }

    private companion object {
        const val WAIT_S = 10L
    }
}
