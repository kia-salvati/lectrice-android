package app.lectrice.core.data

/**
 * The processes the PDF worker service runs in ([PdfWorkerService.PROCESS_SUFFIX]): one at most, unless an app that ended
 * during an import left one behind. [running] asks the system, [kill] ends one of them, [isAlive] looks at one.
 */
internal class WorkerProcesses(
    private val running: () -> List<Int>,
    private val kill: (Int) -> Unit,
    private val isAlive: (Int) -> Boolean,
    private val pause: (Long) -> Unit = Thread::sleep,
) {
    fun endAll(): List<Int> = running().onEach(kill)

    /** Also waits until they are gone: a job bound right after would still land in the dying process. */
    fun endAllAndWait() {
        val ended = endAll()
        repeat(MAX_LOOKS) {
            if (ended.none(isAlive)) return
            pause(LOOK_MS)
        }
    }

    internal companion object {
        const val LOOK_MS = 10L
        const val MAX_LOOKS = 100
    }
}
