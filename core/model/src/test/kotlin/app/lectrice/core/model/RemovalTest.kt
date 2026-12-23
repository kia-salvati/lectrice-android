package app.lectrice.core.model

import java.lang.reflect.Proxy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemovalTest {
    private val calls = mutableListOf<String>()
    private val purged = mutableListOf<String>()
    private var failing: String? = null
    /** While it isn't completed the library works on. */
    private var slow: CompletableDeferred<Unit>? = null

    private val library = object : LibraryRepository by unused() {
        override suspend fun removeDocument(documentId: String) {
            slow?.await()
            call("remove", documentId)
        }
        override suspend fun restoreDocument(documentId: String): DocumentSummary {
            slow?.await()
            call("restore", documentId)
            return DocumentSummary(documentId, documentId, "$documentId.pdf", 1, 1, 0, 0, null, documentId)
        }
        override suspend fun purgeRemoved(deleteExportsFor: List<String>) {
            slow?.await()
            call("purge, exports of", deleteExportsFor.joinToString())
        }
    }

    private fun call(what: String, documentId: String) {
        calls += "$what $documentId"
        if (documentId == failing) throw LectriceError(ErrorName.StorageFull)
    }

    private fun TestScope.controller(): RemovalController {
        val playback = object : PlaybackController by unused() {
            override val state = MutableStateFlow(PlaybackState())
        }
        val settings = object : SettingsStore by unused() {
            override fun forgetBook(documentId: String) = Unit
        }
        return RemovalController(library, playback, settings, backgroundScope) { purged += it }
    }

    private fun RemovalController.ids() = pending.value.map { it.documentId }

    @Test
    fun `a second book removed within seconds leaves the first its way back`() = runTest {
        val removal = controller()
        removal.remove("kite", "The Kite", deleteExports = false)
        advanceTimeBy(RemovalController.UNDO_WINDOW_MS - 1)
        removal.remove("lamp", "The Lamp", deleteExports = false)
        advanceTimeBy(RemovalController.UNDO_WINDOW_MS - 1)
        assertEquals("both have their time", listOf("kite", "lamp"), removal.ids())

        removal.undo()
        advanceTimeBy(RemovalController.UNDO_WINDOW_MS * 2)
        assertEquals(listOf("remove kite", "remove lamp", "restore kite", "restore lamp"), calls)
        assertTrue(removal.ids().isEmpty() && purged.isEmpty())
    }

    @Test
    fun `when the time is over the books are deleted, each with the answer about its audiobooks`() = runTest {
        val removal = controller()
        removal.remove("kite", "The Kite", deleteExports = true)
        removal.remove("lamp", "The Lamp", deleteExports = false)
        advanceTimeBy(RemovalController.UNDO_WINDOW_MS + 1)
        runCurrent()
        assertEquals("purge, exports of kite", calls.last())
        assertEquals(listOf("kite", "lamp"), purged)
    }

    @Test
    fun `a book whose PDF was added again stays, and the other one still has its way back`() = runTest {
        val removal = controller()
        removal.remove("kite", "The Kite", deleteExports = true)
        removal.remove("lamp", "The Lamp", deleteExports = false)
        removal.restoredByImport("kite")
        assertEquals(listOf("lamp"), removal.ids())
        removal.purgeNow()
        assertEquals("purge, exports of ", calls.last())
        assertEquals(listOf("lamp"), purged)
    }

    @Test
    fun `leaving the screen right after a removal or its undo ends neither`() = runTest {
        val removal = controller()
        slow = CompletableDeferred()
        val remove = launch { removal.remove("kite", "The Kite", deleteExports = true) }
        runCurrent()
        remove.cancel()
        slow?.complete(Unit)
        runCurrent()
        assertEquals(listOf("kite"), removal.ids())

        slow = CompletableDeferred()
        val purge = launch { removal.purgeNow() }
        runCurrent()
        purge.cancel()
        slow?.complete(Unit)
        runCurrent()
        assertEquals(listOf("kite"), purged)

        removal.remove("lamp", "The Lamp", deleteExports = false)
        removal.remove("moth", "The Moth", deleteExports = false)
        slow = CompletableDeferred()
        val undo = launch { removal.undo() }
        runCurrent()
        undo.cancel()
        slow?.complete(Unit)
        runCurrent()
        assertEquals(listOf("restore lamp", "restore moth"), calls.takeLast(2))
    }

    @Test
    fun `a removal that fails takes nothing from the books before it`() = runTest {
        val removal = controller()
        removal.remove("kite", "The Kite", deleteExports = false)
        failing = "lamp"
        assertThrows(LectriceError::class.java) { kotlinx.coroutines.runBlocking { removal.remove("lamp", "The Lamp", deleteExports = false) } }
        assertEquals(listOf("kite"), removal.ids())
        advanceTimeBy(RemovalController.UNDO_WINDOW_MS + 1)
        runCurrent()
        assertEquals(listOf("kite"), purged)
    }
}

/** Every call fails: the fakes override only what the tests use. */
private inline fun <reified T : Any> unused(): T =
    T::class.java.cast(Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> error("not used: ${method.name}") })!!
