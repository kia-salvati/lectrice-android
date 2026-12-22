package app.lectrice.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkerProcessesTest {
    private val killed = mutableListOf<Int>()
    private var looks = 0

    /** Every process is still there for [looksUntilGone] looks after its kill. */
    private fun processes(running: List<Int>, looksUntilGone: Int) =
        WorkerProcesses({ running }, { killed += it }, { looks < looksUntilGone }, pause = { looks++ })

    @Test
    fun `every worker process is ended, also one an earlier app left behind`() {
        assertEquals(listOf(41, 42), processes(listOf(41, 42), looksUntilGone = 0).endAll())
        assertEquals(listOf(41, 42), killed)
    }

    @Test
    fun `the next job waits until the old process is gone`() {
        processes(listOf(41), looksUntilGone = 3).endAllAndWait()
        assertEquals(listOf(41), killed)
        assertEquals(3, looks)
    }

    @Test
    fun `a process that stays doesn't hold up the import for ever`() {
        processes(listOf(41), looksUntilGone = Int.MAX_VALUE).endAllAndWait()
        assertEquals(WorkerProcesses.MAX_LOOKS, looks)
    }

    @Test
    fun `nothing is waited for when no worker runs`() {
        processes(emptyList(), looksUntilGone = Int.MAX_VALUE).endAllAndWait()
        assertTrue(killed.isEmpty() && looks == 0)
    }
}
