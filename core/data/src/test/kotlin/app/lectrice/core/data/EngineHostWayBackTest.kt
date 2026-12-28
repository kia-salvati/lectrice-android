package app.lectrice.core.data

import app.lectrice.core.data.ModelSpec.Fast
import app.lectrice.core.data.ModelSpec.Full
import app.lectrice.core.data.ModelSpec.Small
import app.lectrice.core.model.VoiceState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A model that somebody has chosen can't be loaded: the one that spoke before is used again, and that is told. */
@OptIn(ExperimentalCoroutinesApi::class)
class EngineHostWayBackTest {
    @get:Rule val folder = TemporaryFolder()
    private val engine = FakeEngine()
    private val settings = ChosenModel()
    private val models by lazy { ModelStore(folder.root) }
    private var freeBytes: Long? = null
    private val told = mutableListOf<ModelGivenUp>()

    private fun TestScope.host(vararg installed: ModelSpec): EngineHost {
        installed.forEach {
            models.dir(it).mkdirs()
            models.markInstalled(it)
        }
        val host = EngineHost(engine, models, EngineFactory(models), settings, backgroundScope, StandardTestDispatcher(testScheduler)) { freeBytes }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { host.givenUp.collect(told::add) }
        return host
    }

    private suspend fun EngineHost.choose(spec: ModelSpec) {
        settings.choose(spec)
        modelChosen()
    }

    @Test
    fun `the one before is loaded again and stays chosen`() = runTest {
        val host = host(Fast, Full)
        host.ensureLoaded()
        engine.broken = setOf(Full)
        host.choose(Full)
        assertEquals(Fast.info.engineId, host.ensureLoaded())
        assertEquals(listOf(Fast, Full, Fast), engine.loads)
        assertEquals(listOf(Fast, Fast), listOf(host.activeModel(), host.loadedModel()))
        assertEquals(VoiceState.Installed, host.state.value)
        assertEquals(listOf(ModelGivenUp(wanted = Full, used = Fast, lowMemory = false)), told)
    }

    /** It was refused before the one in memory had to go. */
    @Test
    fun `without the memory for it the one before just goes on`() = runTest {
        val host = host(Fast, Full)
        host.ensureLoaded()
        // Enough for Fast, not for Full.
        freeBytes = 300_000_000
        host.choose(Full)
        assertEquals(Fast.info.engineId, host.ensureLoaded())
        assertEquals("nothing was loaded", listOf(Fast), engine.loads)
        assertEquals(listOf(Fast, Fast), listOf(host.activeModel(), host.loadedModel()))
        assertEquals(listOf(ModelGivenUp(wanted = Full, used = Fast, lowMemory = true)), told)
    }

    @Test
    fun `there is no way back to a model that was never used, was deleted or doesn't load either`() = runTest {
        val host = host(Fast, Full, Small)
        engine.broken = setOf(Full)
        host.choose(Full)
        assertEquals("never used", null, host.ensureLoaded())

        host.choose(Small)
        host.ensureLoaded()
        models.delete(Small)
        host.choose(Full)
        assertEquals("deleted", null, host.ensureLoaded())

        host.choose(Fast)
        host.ensureLoaded()
        engine.broken = setOf(Full, Fast)
        host.choose(Full)
        assertEquals("doesn't load either", null, host.ensureLoaded())
        assertEquals(VoiceState.Failed(), host.state.value)
        assertEquals(Full, host.activeModel())
        assertEquals(emptyList<ModelGivenUp>(), told)
    }

    /** Nobody has chosen another one: it was unloaded in a long pause, and now there is no room. */
    @Test
    fun `a model that has been in use isn't given up`() = runTest {
        val host = host(Fast, Full)
        host.ensureLoaded()
        host.choose(Full)
        host.ensureLoaded()
        host.unload("test")
        freeBytes = 0
        assertEquals(null, host.ensureLoaded())
        assertEquals(Full, host.activeModel())
        assertEquals(VoiceState.Failed(lowMemory = true), host.state.value)
        assertEquals(emptyList<ModelGivenUp>(), told)
    }

    @Test
    fun `a third one that is chosen while the second one fails is the one that is used`() = runTest {
        val host = host(Fast, Full, Small)
        host.ensureLoaded()
        engine.broken = setOf(Full)
        host.choose(Full)
        engine.whileLoading = { settings.choose(Small) }
        assertEquals(Small.info.engineId, host.ensureLoaded())
        assertEquals(listOf(Fast, Full, Small), engine.loads)
        assertEquals(Small, host.activeModel())
        assertEquals(emptyList<ModelGivenUp>(), told)
    }

    @Test
    fun `a third one that is chosen while the first one is loaded again stays chosen`() = runTest {
        val host = host(Fast, Full, Small)
        host.ensureLoaded()
        engine.broken = setOf(Full)
        host.choose(Full)
        engine.whileLoading = { if (engine.loads.last() == Fast) settings.choose(Small) }
        host.ensureLoaded()
        assertEquals(Small, host.activeModel())
        assertEquals(Small.info.engineId, host.ensureLoaded())
    }

    /** The reader's screen would show "Try again" for the seconds that loading takes. */
    @Test
    fun `nothing has failed as long as the one before is loaded again`() = runTest {
        val host = host(Fast, Full)
        host.ensureLoaded()
        engine.broken = setOf(Full)
        host.choose(Full)
        val seen = mutableListOf<VoiceState>()
        engine.whileLoading = { seen += host.state.value }
        host.ensureLoaded()
        assertEquals(listOf(VoiceState.Installed, VoiceState.Installed), seen)
    }

    @Test
    fun `an export's model that can't be loaded changes nothing for the listener`() = runTest {
        val host = host(Fast, Full)
        host.ensureLoaded()
        engine.broken = setOf(Full)
        assertEquals(ExportVoice.Gone, host.loadForExport(Full.info.engineId))
        assertEquals("his own voice hasn't failed", VoiceState.Installed, host.state.value)
        assertEquals(Fast, host.activeModel())
        assertEquals(Fast.info.engineId, host.ensureLoaded())
        assertEquals(emptyList<ModelGivenUp>(), told)
    }

    /** An export can be cancelled or go on also when the voice in use doesn't work. */
    @Test
    fun `for an export any model will do, the one in use first`() = runTest {
        val host = host(Fast, Full)
        suspend fun loadsFor(exportOf: ModelSpec?, vararg broken: ModelSpec): Pair<Boolean, List<ModelSpec>> {
            host.unload("test")
            engine.loads.clear()
            engine.broken = broken.toSet()
            return host.ensureAnyForExport(exportOf?.info?.engineId) to engine.loads.toList()
        }
        assertEquals(true to listOf(Fast), loadsFor(Full))
        assertEquals("nothing is loaded when there is one", true, host.ensureAnyForExport(Full.info.engineId) && engine.loads == listOf(Fast))
        assertEquals(true to listOf(Fast, Full), loadsFor(Full, Fast))
        assertEquals("tried once", false to listOf(Fast), loadsFor(Fast, Fast))
        assertEquals("not installed", false to listOf(Fast), loadsFor(Small, Fast))
        assertEquals(false to listOf(Fast), loadsFor(null, Fast))
    }
}
