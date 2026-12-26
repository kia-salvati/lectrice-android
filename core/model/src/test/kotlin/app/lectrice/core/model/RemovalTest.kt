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

    private var onStopFor: suspend (String) -> Unit = {}

    private val settings = object : SettingsStore by unused() {
        override val settings = MutableStateFlow(AppSettings())
        override fun update(change: (AppSettings) -> AppSettings) {
            settings.value = change(settings.value)
        }
        override fun forgetBook(documentId: String) = Unit
    }

    private fun TestScope.controller(): RemovalController {
        val playback = object : PlaybackController by unused() {
            override suspend fun stopFor(documentId: String) = onStopFor(documentId)
        }
        return RemovalController(library, playback, settings, backgroundScope) { purged += it }
    }

    private fun RemovalController.ids() = pending.value.map { it.documentId }

    @Test
    fun `the core removes a book only when the player has written its place`() = runTest {
        val written = CompletableDeferred<Unit>()
        onStopFor = { written.await() }
        val remove = launch { controller().remove("kite", "The Kite", deleteExports = false) }
        runCurrent()
        assertEquals(emptyList<String>(), calls)
        written.complete(Unit)
        remove.join()
        assertEquals(listOf("remove kite"), calls)
    }

    /** A button on a headset, for instance, brings the book back that was played last. */
    @Test
    fun `the player lets go also of a book that came back while the core removed it`() = runTest {
        onStopFor = { calls += "stop $it" }
        val removal = controller()
        removal.remove("kite", "The Kite", deleteExports = false)
        assertEquals(listOf("stop kite", "remove kite", "stop kite"), calls)
        assertEquals(listOf("kite"), removal.ids())
    }

    /** Its PDF can be added again, and nobody has listened to that one. */
    @Test
    fun `a restart doesn't bring back a book that was deleted`() = runTest {
        settings.update { it.copy(lastPlayedDocumentId = "kite") }
        val removal = controller()
        removal.remove("lamp", "The Lamp", deleteExports = false)
        removal.purgeNow()
        assertEquals("another one was deleted", "kite", settings.settings.value.lastPlayedDocumentId)
        removal.remove("kite", "The Kite", deleteExports = false)
        assertEquals("there is still a way back", "kite", settings.settings.value.lastPlayedDocumentId)
        removal.purgeNow()
        assertEquals(null, settings.settings.value.lastPlayedDocumentId)
    }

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
    fun `a removal without undo is deleted at once`() = runTest {
        val removal = controller()
        removal.removeForGood("kite", "The Kite")
        assertEquals(listOf("remove kite", "purge, exports of ") to listOf("kite"), calls to purged)
        assertTrue(removal.ids().isEmpty())
    }

    /** The core deletes all removed books together. */
    @Test
    fun `it leaves the books their way back that were removed with undo, and their time as it was`() = runTest {
        val removal = controller()
        removal.remove("kite", "The Kite", deleteExports = true)
        advanceTimeBy(RemovalController.UNDO_WINDOW_MS - 1_000)
        removal.removeForGood("lamp", "The Lamp")
        assertEquals(listOf("kite" to true, "lamp" to false), removal.pending.value.map { it.documentId to it.canComeBack })
        advanceTimeBy(999)
        assertEquals(emptyList<String>(), purged)
        advanceTimeBy(2)
        assertEquals("purge, exports of kite", calls.last())
        assertEquals(listOf("kite", "lamp"), purged)
    }

    @Test
    fun `an undo doesn't bring it back, it is deleted then`() = runTest {
        val removal = controller()
        removal.remove("kite", "The Kite", deleteExports = false)
        removal.removeForGood("lamp", "The Lamp")
        removal.undo()
        assertEquals(listOf("remove kite", "remove lamp", "restore kite", "purge, exports of "), calls)
        assertEquals(listOf("lamp"), purged)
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
