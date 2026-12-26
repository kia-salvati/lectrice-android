package app.lectrice.core.model

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ImportQueueTest {
    private val library = ImportingLibrary()

    private fun TestScope.queue(): Pair<ImportQueue, List<ImportOutcome>> {
        val queue = ImportQueue(library, backgroundScope)
        val outcomes = mutableListOf<ImportOutcome>()
        backgroundScope.launch { queue.results.collect { outcomes += it } }
        runCurrent()
        return queue to outcomes
    }

    @Test
    fun `a cancelled import loses its row at once, and the next starts when it has ended`() = runTest {
        val (queue, outcomes) = queue()
        queue.enqueue(PdfSource("a"))
        queue.enqueue(PdfSource("a"))
        runCurrent()
        assertEquals(listOf(true, false), queue.jobs.value.map { it.running })

        queue.cancel(queue.jobs.value.first().key)

        assertEquals(1, queue.jobs.value.size)
        runCurrent()
        assertEquals("the first still cleans up", 1, library.started)
        advanceTimeBy(CLEAN_UP_MS + 1)
        assertEquals(2, library.started)
        assertEquals(listOf<ImportOutcome>(ImportOutcome.Cancelled), outcomes)
        library.finish.complete(Unit)
        runCurrent()
        assertTrue(outcomes.last() is ImportOutcome.Imported)
        assertTrue(queue.jobs.value.isEmpty())
    }

    @Test
    fun `an import that waits is cancelled without being started`() = runTest {
        val (queue, outcomes) = queue()
        queue.enqueue(PdfSource("a"))
        queue.enqueue(PdfSource("b"))
        runCurrent()

        queue.cancel(queue.jobs.value.last().key)
        library.finish.complete(Unit)
        runCurrent()

        assertEquals(1, library.started)
        assertTrue(outcomes.single() is ImportOutcome.Imported)
    }

    @Test
    fun `a cancel after the import is done, and a second one, change nothing`() = runTest {
        val (queue, outcomes) = queue()
        queue.enqueue(PdfSource("a"))
        runCurrent()
        val key = queue.jobs.value.single().key
        library.finish.complete(Unit)
        runCurrent()

        queue.cancel(key)
        queue.cancel(key)
        queue.enqueue(PdfSource("b"))
        runCurrent()

        assertEquals(2, outcomes.count { it is ImportOutcome.Imported })
    }

    @Test
    fun `an import given up in its last moment doesn't open its book`() = runTest {
        val (queue, outcomes) = queue()
        library.isCancellable = false
        queue.enqueue(PdfSource("a"))
        runCurrent()

        queue.cancel(queue.jobs.value.single().key)
        library.finish.complete(Unit)
        runCurrent()

        assertEquals(listOf<ImportOutcome>(ImportOutcome.Cancelled), outcomes)
    }

    @Test
    fun `an unforeseen error is told like any other, and the next import runs`() = runTest {
        val (queue, outcomes) = queue()
        library.finish.completeExceptionally(IllegalStateException("invented"))
        queue.enqueue(PdfSource("a"))
        queue.enqueue(PdfSource("b"))
        advanceTimeBy(CLEAN_UP_MS)
        runCurrent()

        assertEquals(listOf(ErrorName.Internal, ErrorName.Internal), outcomes.map { (it as ImportOutcome.Failed).error.name })
        assertTrue(queue.jobs.value.isEmpty())
    }

    private fun List<ImportOutcome>.wereAlone() = map { (it as ImportOutcome.Imported).wasAlone }

    @Test
    fun `an imported file says whether another app sent it`() = runTest {
        val (queue, outcomes) = queue()
        library.finish.complete(Unit)
        queue.enqueue(PdfSource("a"))
        queue.enqueue(PdfSource("b", fromAnotherApp = true))
        runCurrent()

        assertEquals(listOf(false, true), outcomes.map { (it as ImportOutcome.Imported).fromAnotherApp })
    }

    @Test
    fun `a file was alone unless another one was added before it was done`() = runTest {
        val (queue, outcomes) = queue()
        queue.enqueue(PdfSource("a"))
        runCurrent()
        queue.enqueue(PdfSource("b"))
        library.finish.complete(Unit)
        runCurrent()
        assertEquals("the last one of several isn't alone either", listOf(false, false), outcomes.wereAlone())

        queue.enqueue(PdfSource("c"))
        runCurrent()
        queue.enqueue(PdfSource("d"))
        runCurrent()
        assertEquals(listOf(true, true), outcomes.wereAlone().drop(2))
    }

    @Test
    fun `a file that was given up isn't company`() = runTest {
        val (queue, outcomes) = queue()
        queue.enqueue(PdfSource("a"))
        queue.enqueue(PdfSource("b"))
        runCurrent()
        queue.cancel(queue.jobs.value.last().key)
        queue.cancel(queue.jobs.value.first().key + 1)
        library.finish.complete(Unit)
        runCurrent()

        assertEquals(listOf(true), outcomes.wereAlone())
    }

    /** The library may not be there at that moment: another screen is, or none. */
    @Test
    fun `what couldn't be added is kept until somebody has heard of it`() = runTest {
        val (queue, _) = queue()
        library.finish.completeExceptionally(LectriceError(ErrorName.PdfEncrypted))
        queue.enqueue(PdfSource("a"))
        queue.enqueue(PdfSource("b"))
        advanceTimeBy(CLEAN_UP_MS)
        runCurrent()

        assertEquals(listOf("a.pdf", "b.pdf"), queue.failures.value.map { it.displayName })
        queue.forgetFailures()
        assertEquals(emptyList<ImportOutcome.Failed>(), queue.failures.value)
    }
}

private const val CLEAN_UP_MS = 100L

/** Imports until [finish]; a cancelled one takes a moment to clean up, as the core does. */
private class ImportingLibrary : LibraryRepository by NotUsed {
    val finish = CompletableDeferred<Unit>()
    var started = 0
    var isCancellable = true

    override suspend fun describe(source: PdfSource) = PdfInfo("${source.uri}.pdf", 1)

    override suspend fun importPdf(source: PdfSource, info: PdfInfo): ImportResult {
        started++
        if (isCancellable) {
            try {
                finish.await()
            } finally {
                withContext(NonCancellable) { delay(if (finish.isCompleted) 0 else CLEAN_UP_MS) }
            }
        } else {
            withContext(NonCancellable) { finish.await() }
        }
        return ImportResult(DocumentSummary("id", "Paper boats", info.displayName, 1, 1, 0, 0, null), alreadyInLibrary = false)
    }
}
