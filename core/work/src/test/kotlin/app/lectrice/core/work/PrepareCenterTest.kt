package app.lectrice.core.work

import app.lectrice.core.model.PrepareRequest
import app.lectrice.core.model.PrepareState
import app.lectrice.core.model.ReadAloud
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the work service may run for a range: [run] is its loop, one look a second. */
class PrepareCenterTest {
    private val request = PrepareRequest("book", "af_heart", ReadAloud(), fromSentence = 0, toSentence = 9, upToLabel = "Ch. 1", createdAtEpochMs = 0)
    private var charging = true
    private var voice = true
    private val jobs = FakeJobs()
    private var nowMs = 0L

    private fun TestScope.center(vararg requests: PrepareRequest) = PrepareCenter(KeptRequests(requests.toList()), jobs, { charging }, { voice }, backgroundScope)

    /** Seconds until the service has nothing left to do; [HOURS] when it never ends. */
    private suspend fun run(center: PrepareCenter): Int {
        repeat(HOURS) { second ->
            if (!center.hasWork()) return second
            center.tick(nowMs, PrepareVoice.Own)
            nowMs += 1_000
        }
        return HOURS
    }

    @Test
    fun `without a voice the service doesn't run, and it goes on when one is there`() = runTest {
        voice = false
        jobs.engine = false
        val center = center(request)

        assertEquals(0, run(center))
        assertEquals(PrepareState.WaitingForVoice, center.states.value["book"])
        assertTrue(center.needsVoice())

        voice = true
        jobs.engine = true
        center.tryAgain()

        assertTrue(run(center) < HOURS)
        assertEquals(PrepareState.Ready("Ch. 1"), center.states.value["book"])
    }

    @Test
    fun `a voice that fails while the service runs ends it after one try`() = runTest {
        val center = center(request)
        assertTrue(center.hasWork())
        voice = false
        jobs.engine = false
        center.tick(nowMs, PrepareVoice.Own)

        assertEquals(0, run(center))
        assertEquals(PrepareState.WaitingForVoice, center.states.value["book"])
        assertEquals(0, jobs.starts)
    }

    @Test
    fun `an engine that is being built is waited for`() = runTest {
        jobs.engine = false
        val center = center(request)
        repeat(10) { center.tick(nowMs, PrepareVoice.Own) }
        assertEquals(PrepareState.Running(0), center.states.value["book"])

        jobs.engine = true
        assertTrue(run(center) < HOURS)
        assertEquals(PrepareState.Ready("Ch. 1"), center.states.value["book"])
    }

    @Test
    fun `a range that never starts stops after some tries, until something changes`() = runTest {
        jobs.engine = false
        val center = center(request)

        assertTrue("ran for ${run(center)} s", run(center) < HOURS)
        assertEquals(PrepareState.Stopped to Tries.MAX, center.states.value["book"] to jobs.starts)

        jobs.engine = true
        center.tryAgain()
        run(center)
        assertEquals(PrepareState.Ready("Ch. 1"), center.states.value["book"])
    }

    @Test
    fun `a full disk stops the range, and what was made before counts`() = runTest {
        jobs.room = 4
        val center = center(request)

        assertTrue(run(center) < HOURS)
        assertEquals(PrepareState.Stopped, center.states.value["book"])

        jobs.room = 100
        center.tryAgain()
        run(center)
        assertEquals(PrepareState.Ready("Ch. 1"), center.states.value["book"])
    }

    @Test
    fun `a range that gets on is started as often as it takes`() = runTest {
        jobs.sentencesPerStart = 1
        val center = center(request.copy(toSentence = 4 * Tries.MAX))

        assertTrue(run(center) < HOURS)
        assertEquals(PrepareState.Ready("Ch. 1"), center.states.value["book"])
    }

    @Test
    fun `one book that can't be made doesn't hold up another`() = runTest {
        jobs.broken += "book"
        val center = center(request, request.copy(documentId = "other", toSentence = 99))

        assertTrue(run(center) < HOURS)
        assertEquals(mapOf("book" to PrepareState.Stopped, "other" to PrepareState.Ready("Ch. 1")), center.states.value)
    }

    @Test
    fun `without the charger it waits for that`() = runTest {
        charging = false
        val center = center(request)

        assertEquals(0, run(center))
        assertEquals(PrepareState.WaitingForCharger, center.states.value["book"])
        assertFalse(center.needsVoice())
    }

    @Test
    fun `what waits says for what as soon as the voice comes or goes`() = runTest {
        charging = false
        val center = center(request)
        voice = false
        center.showWhatIsMissing()
        assertEquals(PrepareState.WaitingForVoice, center.states.value["book"])
        voice = true
        center.showWhatIsMissing()
        assertEquals(PrepareState.WaitingForCharger, center.states.value["book"])
    }

    @Test
    fun `the computer that refuses is asked again every half minute, however often`() = runTest {
        charging = false
        jobs.room = 0
        val center = center(request).apply { helperConnected = { true } }

        val anHour = 60 * 60
        repeat(anHour) {
            assertTrue(center.hasWork())
            center.tick(nowMs, PrepareVoice.Own)
            nowMs += 1_000
        }
        assertTrue("asked ${jobs.starts} times", jobs.starts in 60..121)
    }

    /** Leaving the paused book ends what the computer makes for the listener, and the link with it unless a range needs it. */
    @Test
    fun `the computer is needed from the request on until the range is ready`() = runTest {
        charging = false
        val center = center().apply { helperConnected = { true } }
        assertFalse(center.needsHelper())

        center.prepare(request)
        assertTrue(center.needsHelper())
        center.tick(nowMs, PrepareVoice.Own)
        assertTrue(center.needsHelper())
        run(center)

        assertEquals(PrepareState.Ready("Ch. 1"), center.states.value["book"])
        assertFalse(center.needsHelper())
    }

    /** `helper_stop_document` drops the book's range, too. */
    @Test
    fun `a range that ended with the listener's plan is asked for again at once`() = runTest {
        charging = false
        val center = center(request).apply { helperConnected = { true } }
        repeat(3) { center.tick(nowMs, PrepareVoice.Own) }
        jobs.stop("book")

        center.tick(nowMs, PrepareVoice.Own)

        assertEquals(2, jobs.starts)
        run(center)
        assertEquals(PrepareState.Ready("Ch. 1"), center.states.value["book"])
    }

    private class KeptRequests(private val requests: List<PrepareRequest>) : PrepareStore {
        override fun load() = requests.associateBy { it.documentId }

        override fun save(requests: Map<String, PrepareRequest>) = Unit
    }

    /** The core: it answers only with an engine, and makes one sentence between two looks while there is [room]. */
    private class FakeJobs : PrepareJobs {
        var engine = true
        var room = Int.MAX_VALUE
        var sentencesPerStart = Int.MAX_VALUE
        var starts = 0
        val broken = mutableSetOf<String>()
        private val made = mutableMapOf<String, Int>()
        private val jobs = mutableMapOf<String, Job>()

        private class Job(val total: Int, val onHelper: Boolean, var left: Int)

        override suspend fun status(documentId: String): PrepareProgress? {
            if (!engine) return null
            val job = jobs[documentId] ?: return PrepareProgress(0, 0, running = false)
            val before = made[documentId] ?: 0
            if (job.left > 0 && before < minOf(job.total, room)) {
                made[documentId] = before + 1
                job.left--
            }
            val ready = made[documentId] ?: 0
            return PrepareProgress(ready, job.total, running = job.left > 0 && ready < minOf(job.total, room))
        }

        override suspend fun isOnHelper(documentId: String) = jobs[documentId]?.onHelper == true

        override suspend fun start(request: PrepareRequest, onHelper: Boolean): PrepareProgress? {
            starts++
            if (!engine || request.documentId in broken) return null
            val job = Job(request.toSentence - request.fromSentence + 1, onHelper, sentencesPerStart)
            jobs[request.documentId] = job
            return PrepareProgress(0, job.total, running = true)
        }

        override suspend fun stop(documentId: String) {
            jobs.remove(documentId)
        }

        override suspend fun cancel(documentId: String) = stop(documentId)
    }

    private companion object {
        const val HOURS = 2 * 60 * 60
    }
}
