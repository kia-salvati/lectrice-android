package app.lectrice.core.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** How long the voice (about 600 MB) stays in memory. */
@OptIn(ExperimentalCoroutinesApi::class)
class EngineHostIdleTest {
    @get:Rule val folder = TemporaryFolder()
    private val engine = FakeEngine()

    private fun TestScope.host(): EngineHost {
        val models = ModelStore(folder.root)
        models.dir(ModelSpec.Fast).mkdirs()
        models.markInstalled(ModelSpec.Fast)
        return EngineHost(engine, models, EngineFactory(models), NoSettings, backgroundScope, StandardTestDispatcher(testScheduler)) { null }
    }

    private fun TestScope.after(minutes: Int) {
        advanceTimeBy(minutes * 60_000L)
        runCurrent()
    }

    @Test
    fun `it goes five minutes after the last one who held it`() = runTest {
        val host = host()
        host.acquire()
        host.ensureLoaded()
        after(60)
        assertTrue(engine.isLoaded)
        host.release()
        after(4)
        assertTrue(engine.isLoaded)
        after(1)
        assertFalse(engine.isLoaded)
    }

    /** A voice sample, the computer helper, a jump while paused. */
    @Test
    fun `loaded without being held, it goes five minutes after the last use`() = runTest {
        val host = host()
        host.ensureLoaded()
        after(4)
        host.ensureLoaded()
        after(4)
        assertTrue(engine.isLoaded)
        after(1)
        assertFalse(engine.isLoaded)
    }

    @Test
    fun `asked to go at once, it stays only for the one who holds it`() = runTest {
        val host = host()
        host.acquire()
        host.ensureLoaded()
        host.unload("test")
        assertTrue(engine.isLoaded)
        host.release()
        host.unload("test")
        assertFalse(engine.isLoaded)
    }
}
