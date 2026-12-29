package app.lectrice.core.data

import app.lectrice.core.model.VoiceState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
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
    private val settings = ChosenModel()
    private var freeMemory: Long? = null
    private val models by lazy { ModelStore(folder.root) }
    private val host by lazy { EngineHost(engine, models, EngineFactory(models), settings, scope) { freeMemory } }

    @After
    fun end() = scope.cancel()

    private fun install(vararg specs: ModelSpec) = specs.forEach {
        models.dir(it).mkdirs()
        models.markInstalled(it)
    }

    private fun choose(spec: ModelSpec) {
        settings.choose(spec)
        runBlocking { host.modelChosen() }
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
            settings.choose(ModelSpec.Full)
            // It waits for this load to end.
            CompletableFuture.runAsync {
                change.countDown()
                runBlocking { host.modelChosen() }
            }
            change.await()
            Thread.sleep(50)
        }
        assertEquals(ModelSpec.Full, host.speak(::modelInUse))
    }

    @Test
    fun `a model that a sentence has loaded before the choice is told isn't loaded once more`() {
        install(ModelSpec.Fast, ModelSpec.Full)
        host.speak {}
        settings.choose(ModelSpec.Full)
        host.speak {}
        runBlocking { host.modelChosen() }
        assertEquals(ModelSpec.Full, host.speak(::modelInUse))
        assertEquals(listOf(ModelSpec.Fast, ModelSpec.Full), engine.loads)
    }

    @Test
    fun `nothing is loaded while another model takes the place of the one before`() {
        install(ModelSpec.Fast, ModelSpec.Full)
        host.speak {}
        settings.choose(ModelSpec.Full)
        val meanwhile = mutableListOf<ModelSpec?>()
        engine.whileLoading = { meanwhile += host.loadedModel() }
        host.speak {}
        assertEquals(listOf<ModelSpec?>(null), meanwhile)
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
        val next = CompletableFuture.supplyAsync { host.speak(::modelInUse) }
        Thread.sleep(100)
        assertEquals("loaded beside the old one", listOf(ModelSpec.Fast), engine.loads)
        assertFalse(next.isDone)
        made.countDown()
        sentence.get(WAIT_S, TimeUnit.SECONDS)
        assertEquals(ModelSpec.Full, next.get(WAIT_S, TimeUnit.SECONDS))
        assertTrue(engine.isLoaded)
    }

    /** The core keeps the link to a computer with its engine. */
    @Test
    fun `for another computer the same model is loaded anew, once, and after the sentence that is being made`() {
        install(ModelSpec.Fast)
        val begun = CountDownLatch(1)
        val made = CountDownLatch(1)
        val sentence = CompletableFuture.supplyAsync {
            host.speak {
                begun.countDown()
                made.await()
            }
        }
        begun.await()
        runBlocking { host.computerChanged(withComputer = true) }
        val next = List(2) { CompletableFuture.supplyAsync { host.speak(::modelInUse) } }
        Thread.sleep(100)
        assertEquals("the engine that speaks was taken away", listOf(ModelSpec.Fast), engine.loads)
        made.countDown()
        sentence.get(WAIT_S, TimeUnit.SECONDS)
        assertEquals(listOf(ModelSpec.Fast, ModelSpec.Fast), next.map { it.get(WAIT_S, TimeUnit.SECONDS) })
        assertEquals(listOf(ModelSpec.Fast, ModelSpec.Fast), engine.loads)
    }

    /** Loading takes seconds, and that would be heard. */
    @Test
    fun `a model that is installed beside the one in use doesn't have that one loaded again`() {
        install(ModelSpec.Fast)
        host.speak(::modelInUse)
        val before = host.voiceChanges.value
        install(ModelSpec.Small)
        runBlocking { host.modelInstalled(ModelSpec.Small) }
        assertEquals(ModelSpec.Fast, host.speak(::modelInUse))
        assertEquals(listOf(ModelSpec.Fast), engine.loads)
        assertEquals("who waits for a voice is told", before + 1, host.voiceChanges.value)
    }

    @Test
    fun `a sentence that is asked for right after Try again gets a new engine`() {
        install(ModelSpec.Fast)
        val host = EngineHost(engine, models, EngineFactory(models), settings, CoroutineScope(StandardTestDispatcher())) { null }
        host.speak {}
        host.retry()
        host.speak {}
        assertEquals(listOf(ModelSpec.Fast, ModelSpec.Fast), engine.loads)
    }

    @Test
    fun `the model in use is loaded again when it is installed anew`() {
        install(ModelSpec.Fast)
        host.speak(::modelInUse)
        runBlocking { host.modelInstalled(ModelSpec.Fast) }
        host.speak(::modelInUse)
        assertEquals(listOf(ModelSpec.Fast, ModelSpec.Fast), engine.loads)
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

    /** It speaks for the phone, which loads nothing. */
    @Test
    fun `with a computer that helps little memory is no reason not to read`() {
        install(ModelSpec.Fast)
        freeMemory = 100_000_000
        assertEquals(null, host.speak(::modelInUse))
        assertEquals(VoiceState.Failed(lowMemory = true), host.state.value)

        runBlocking { host.computerChanged(withComputer = true) }
        assertEquals(ModelSpec.Fast, host.speak(::modelInUse))
        assertEquals(VoiceState.Installed, host.state.value)
        assertFalse("the core may not load the phone's own voice", host.sparesMemory())
        freeMemory = 600_000_000
        assertTrue(host.sparesMemory())

        freeMemory = 100_000_000
        runBlocking { host.computerChanged(withComputer = false) }
        assertEquals(null, host.speak(::modelInUse))
    }

    /** The reading is paused and the app closed while a sentence is waited for: the computer is let go, and the core would make it with this voice. */
    @Test
    fun `the phone's own voice isn't loaded for nobody`() {
        install(ModelSpec.Fast)
        runBlocking { host.computerChanged(withComputer = true) }
        host.speak {}
        host.onSomebodyThere(false)
        assertFalse(host.sparesMemory())
        host.ownVoiceFailed()
        assertEquals("nothing has failed", VoiceState.Installed, host.state.value)

        host.acquire()
        assertTrue("an export, or a chapter that is prepared", host.sparesMemory())
        host.release()
        host.onSomebodyThere(true)
        assertTrue(host.sparesMemory())
    }

    @Test
    fun `the phone's own voice that the core couldn't load says why, and is tried again`() {
        install(ModelSpec.Fast)
        host.speak {}
        host.ownVoiceFailed()
        assertEquals("the core has loaded this one itself", VoiceState.Installed, host.state.value)

        runBlocking { host.computerChanged(withComputer = true) }
        freeMemory = 100_000_000
        host.speak {}
        host.ownVoiceFailed()
        assertEquals(VoiceState.Failed(lowMemory = true), host.state.value)
        assertTrue(host.canLoad())
        assertEquals(ModelSpec.Fast, host.speak(::modelInUse))
        assertEquals(VoiceState.Installed, host.state.value)

        freeMemory = null
        host.ownVoiceFailed()
        assertEquals(VoiceState.Failed(lowMemory = false), host.state.value)
    }

    private companion object {
        const val WAIT_S = 10L
    }
}
