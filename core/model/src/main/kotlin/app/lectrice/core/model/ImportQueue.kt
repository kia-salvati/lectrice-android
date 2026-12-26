package app.lectrice.core.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One file in the import queue (file 03 §3.2). */
data class ImportJob(val key: Long, val displayName: String, val running: Boolean)

sealed interface ImportOutcome {
    /** [wasAlone]: no other file was added at the same time. */
    data class Imported(val result: ImportResult, val fromAnotherApp: Boolean, val wasAlone: Boolean) : ImportOutcome

    data class Failed(val displayName: String, val error: LectriceError) : ImportOutcome

    /** The user gave it up, and it has ended by now. Given up in the last moment, the book can be in the library after all. */
    data object Cancelled : ImportOutcome
}

/**
 * Imports run one at a time, first in first out (file 03 §3.2). App-scoped: the picker and "Open with" both feed it,
 * and an import keeps going while the user moves around the app, until [cancel].
 */
class ImportQueue(private val library: LibraryRepository, private val scope: CoroutineScope) {
    private val pending = Channel<Pair<Long, PdfSource>>(Channel.UNLIMITED)
    private val jobsState = MutableStateFlow<List<ImportJob>>(emptyList())
    private val outcomes = MutableSharedFlow<ImportOutcome>(extraBufferCapacity = OUTCOME_BUFFER)
    private val notAdded = MutableStateFlow<List<ImportOutcome.Failed>>(emptyList())
    private var nextKey = 0L

    /** How many files came since none was left, without those that were given up. */
    private var together = 0
    private var running: Pair<Long, Job>? = null

    val jobs: StateFlow<List<ImportJob>> = jobsState.asStateFlow()

    /** Imported books, failures and cancelled imports, each delivered once. */
    val results: SharedFlow<ImportOutcome> = outcomes.asSharedFlow()

    /** What couldn't be added, until [forgetFailures]. The library says why, and it may not be there when it happens. */
    val failures: StateFlow<List<ImportOutcome.Failed>> = notAdded.asStateFlow()

    init {
        scope.launch {
            for ((key, source) in pending) {
                val import = start(key, source) ?: continue
                import.join()
                val outcome = if (finish(key)) import.await() else ImportOutcome.Cancelled
                if (outcome is ImportOutcome.Failed) notAdded.update { it + outcome }
                outcomes.emit(outcome)
            }
        }
    }

    fun forgetFailures() {
        notAdded.value = emptyList()
    }

    /** False when [MAX_JOBS] imports are running or waiting already: the file is not taken. */
    fun enqueue(source: PdfSource): Boolean {
        val key = synchronized(this) {
            if (jobsState.value.size >= MAX_JOBS) return false
            if (jobsState.value.isEmpty()) together = 0
            together++
            val key = nextKey++
            jobsState.update { it + ImportJob(key, displayName = "", running = false) }
            key
        }
        scope.launch {
            val name = suspendRunCatching { library.describe(source).displayName }.getOrDefault("")
            jobsState.update { jobs -> jobs.map { if (it.key == key && it.displayName.isEmpty()) it.copy(displayName = name) else it } }
            pending.send(key to source)
        }
        return true
    }

    /** Its row is gone at once; the next import starts when this one has ended. Nothing happens for one that is done. */
    fun cancel(key: Long) = synchronized(this) {
        if (!finish(key)) return@synchronized
        together--
        running?.takeIf { it.first == key }?.second?.cancel()
    }

    /** Null when it was cancelled while it waited. */
    private fun start(key: Long, source: PdfSource): Deferred<ImportOutcome>? = synchronized(this) {
        if (jobsState.value.none { it.key == key }) return null
        scope.async { run(key, source) }.also { running = key to it }
    }

    /** Takes the row away. False when it was gone: of a cancel and the end of the import, the first one counts. */
    private fun finish(key: Long): Boolean = synchronized(this) {
        val listed = jobsState.value.any { it.key == key }
        jobsState.update { jobs -> jobs.filterNot { it.key == key } }
        listed
    }

    private suspend fun run(key: Long, source: PdfSource): ImportOutcome {
        jobsState.update { jobs -> jobs.map { if (it.key == key) it.copy(running = true) else it } }
        return try {
            val result = library.importPdf(source, library.describe(source))
            ImportOutcome.Imported(result, source.fromAnotherApp, wasAlone = synchronized(this) { together == 1 })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // Anything unforeseen is told, too: uncaught here, it would close the app.
            val known = error as? LectriceError ?: LectriceError(ErrorName.Internal, error)
            ImportOutcome.Failed(jobsState.value.firstOrNull { it.key == key }?.displayName.orEmpty(), known)
        }
    }

    companion object {
        /** Each waiting import can hold a 200 MB file open for copying; nobody picks more than this at once. */
        const val MAX_JOBS = 20
        private const val OUTCOME_BUFFER = 8
    }
}
