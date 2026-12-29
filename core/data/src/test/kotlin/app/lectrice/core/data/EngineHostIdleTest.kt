package app.lectrice.core.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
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

    @Test
    fun `when the app is closed it goes within seconds`() = runTest {
        val host = host()
        host.ensureLoaded()
        host.unloadSoon()
        afterSeconds(4)
        assertFalse(engine.isLoaded)
    }

    /** The work service holds it for as long as there is an export or a chapter to prepare. */
    @Test
    fun `an export under way keeps it when the app is closed, until five minutes after its end`() = runTest {
        val host = host()
        host.acquire()
        host.ensureLoaded()
        host.unloadSoon()
        after(60)
        assertTrue(engine.isLoaded)
        host.release()
        after(4)
        assertTrue(engine.isLoaded)
        after(1)
        assertFalse(engine.isLoaded)
    }

    @Test
    fun `a load for an export that is under way when the app is closed keeps its engine`() = runTest {
        val host = host()
        host.acquire()
        engine.whileLoading = { host.unloadSoon() }
        host.ensureLoaded()
        after(60)
        assertTrue(engine.isLoaded)
    }

    /** Asked for with the last touch before the swipe, it holds the engine only a moment later. */
    @Test
    fun `an export that begins right after the app was closed finds its engine`() = runTest {
        val host = host()
        host.ensureLoaded()
        host.unloadSoon()
        afterSeconds(1)
        host.acquire()
        after(60)
        assertTrue(engine.isLoaded)
    }

    /** Another voice was picked while the book was paused: the old one waits in memory for a load that may never come. */
    @Test
    fun `a voice that is to be replaced goes five minutes after its last use, too`() = runTest {
        val host = host()
        host.acquire()
        host.ensureLoaded()
        host.release()
        host.computerChanged(withComputer = false)
        after(4)
        assertTrue(engine.isLoaded)
        after(1)
        assertFalse(engine.isLoaded)
    }

    @Test
    fun `a voice that is to be replaced goes when the app is closed, but not while something holds it`() = runTest {
        val host = host()
        host.acquire()
        host.ensureLoaded()
        host.computerChanged(withComputer = false)
        host.unload("test")
        assertTrue(engine.isLoaded)
        host.release()
        host.unloadSoon()
        afterSeconds(4)
        assertFalse(engine.isLoaded)
    }

    @Test
    fun `a minute after nobody listens or has the app open any more it goes`() = runTest {
        val host = host()
        host.acquire()
        host.ensureLoaded()
        host.release()
        after(3)
        host.onSomebodyThere(false)
        afterSeconds(55)
        assertTrue(engine.isLoaded)
        afterSeconds(5)
        assertFalse(engine.isLoaded)
    }

    @Test
    fun `back within that minute, it has its five minutes again`() = runTest {
        val host = host()
        host.ensureLoaded()
        host.onSomebodyThere(false)
        afterSeconds(50)
        host.onSomebodyThere(true)
        after(4)
        assertTrue(engine.isLoaded)
        after(1)
        assertFalse(engine.isLoaded)
    }

    @Test
    fun `an export that ends after everybody has left lets go of it a minute later`() = runTest {
        val host = host()
        host.acquire()
        host.ensureLoaded()
        host.onSomebodyThere(false)
        after(60)
        assertTrue(engine.isLoaded)
        host.release()
        after(1)
        assertFalse(engine.isLoaded)
    }

    /** Play while it is being let go: the engine can't be kept any more, and one more load is enough. */
    @Test
    fun `asked for while it goes, it is loaded once`() = runTest {
        val host = host()
        host.ensureLoaded()
        host.onSomebodyThere(false)
        engine.whileUnloading = {
            host.onSomebodyThere(true)
            host.acquire()
            repeat(2) { backgroundScope.launch { host.ensureLoaded() } }
        }
        after(60)
        assertTrue(engine.isLoaded)
        assertEquals(2, engine.loads.size)
    }

    private fun TestScope.afterSeconds(seconds: Int) {
        advanceTimeBy(seconds * 1_000L)
        runCurrent()
    }
}
