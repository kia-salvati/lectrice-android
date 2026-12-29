package app.lectrice.core.work

import app.lectrice.core.data.Log
import app.lectrice.core.model.PrepareController
import app.lectrice.core.model.PrepareRequest
import app.lectrice.core.model.PrepareState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/** Whether the listener's own model is loaded. */
enum class PrepareVoice {
    Own,

    /** Exports are to be made first, with another one. */
    AfterExports,

    /** It couldn't be loaded just now. */
    Missing,
}

/**
 * Prepare jobs (file 14): the requests are kept in [store], run by [BackgroundWorkService] only while the phone charges
 * and the battery isn't low, and lifted after 14 days or when the user turns them off.
 *
 * A range that can't be made isn't work ([hasWork]), so the service ends: without a voice that can load, and after [Tries].
 * [tryAgain] brings it back.
 */
class PrepareCenter(
    private val store: PrepareStore,
    private val jobs: PrepareJobs,
    private val isCharging: () -> Boolean,
    private val canLoadVoice: () -> Boolean,
    private val scope: CoroutineScope,
) : PrepareController {
    private val requests = MutableStateFlow(store.load())
    private val mutableStates = MutableStateFlow<Map<String, PrepareState>>(requests.value.mapValues { waiting() })
    override val states: StateFlow<Map<String, PrepareState>> = mutableStates.asStateFlow()

    /** Set by [prepare]; the work service starts when there's something to run. */
    var onWork: () -> Unit = {}

    /** Set by the app: the paired computer makes audio now (file 24 §3.13), so a range runs there without a charger. */
    var helperConnected: () -> Boolean = { false }

    /** When a range the computer stopped short of its end is sent again (only touched by [tick]). */
    private val computerRetryAt = mutableMapOf<String, Long>()

    /** The starts of each range that made no new sentence. */
    private val tries = ConcurrentHashMap<String, Tries>()

    override fun prepare(request: PrepareRequest) {
        requests.update { it + (request.documentId to request) }
        store.save(requests.value)
        tries.remove(request.documentId)
        mutableStates.update { it + (request.documentId to waiting()) }
        onWork()
    }

    override fun cancel(documentId: String) {
        requests.update { it - documentId }
        store.save(requests.value)
        tries.remove(documentId)
        mutableStates.update { it - documentId }
        scope.launch { jobs.cancel(documentId) }
    }

    fun hasWork(): Boolean = canLoadVoice() && isPowered() && requests.value.keys.any { id -> mutableStates.value[id].let { it !is PrepareState.Ready && it != PrepareState.Stopped } }

    /** A range could be made now, but no voice can load. */
    fun needsVoice(): Boolean = !canLoadVoice() && isPowered() && mutableStates.value.values.any { it == PrepareState.WaitingForVoice }

    /** Something changed (a voice, the charger, the computer, the app came to the front): what waited or stopped may run again. */
    fun tryAgain() {
        tries.clear()
        mutableStates.update { states -> states.mapValues { (_, state) -> if (state == PrepareState.Stopped) waiting() else state } }
        showWhatIsMissing()
    }

    /** The voice came or went: what waits says for what. */
    fun showWhatIsMissing() = mutableStates.update { states ->
        states.mapValues { (_, state) -> if (state in WAITS) waiting() else state }
    }

    private fun waiting(): PrepareState = if (canLoadVoice()) PrepareState.WaitingForCharger else PrepareState.WaitingForVoice

    /** A range is made on the computer, or will be in a moment: the helper must stay connected for it, also when nobody listens. */
    fun needsHelper(): Boolean = mutableStates.value.values.any { it is PrepareState.Running && it.onComputer } || (helperConnected() && hasWork())

    /** Charging and not low (file 14 §3), or the computer makes it. */
    private fun isPowered(): Boolean = helperConnected() || isCharging()

    /** One step of the service loop: start, watch or stop each request. */
    suspend fun tick(nowMs: Long, voice: PrepareVoice) {
        val onComputer = helperConnected()
        val runnable = canLoadVoice() && isPowered()
        val looks = requests.value.values.mapNotNull { request ->
            if (nowMs - request.createdAtEpochMs > PIN_DAYS_MS) {
                cancel(request.documentId)
                return@mapNotNull null
            }
            val status = jobs.status(request.documentId)
            status?.let { tries[request.documentId]?.saw(it.ready) }
            Look(request, status, onHelper = status?.running == true && jobs.isOnHelper(request.documentId))
        }
        // The computer makes one range at a time: a second start replaces the first, so two books would take turns
        // restarting each other and neither would finish.
        var computerTaken = looks.any { it.onHelper }
        for ((request, status, onHelper) in looks) {
            val documentId = request.documentId
            // The job runs where it should: on the computer while it is there, else on the phone (charging only).
            val misplaced = status?.running == true && onHelper != onComputer
            val before = mutableStates.value[documentId]
            val state = when {
                status?.done == true -> PrepareState.Ready(request.upToLabel)
                // Made on the computer, which has moved on to another book's range since (its progress is gone).
                before is PrepareState.Ready && status?.running != true -> before
                before == PrepareState.Stopped && status?.running != true -> before
                !runnable || misplaced -> {
                    if (status?.running == true) jobs.stop(documentId)
                    waiting()
                }
                voice == PrepareVoice.AfterExports -> {
                    // It was begun with the model that the listener has just changed.
                    if (status?.running == true) jobs.stop(documentId)
                    PrepareState.WaitingForExport
                }
                status?.running == true -> running(status, onComputer)
                // The computer refused some sentences (busy, security S15): ask it again a little later, not every tick.
                status != null && onComputer && endedShort(documentId, status, nowMs) -> running(status, onComputer = true)
                onComputer && computerTaken -> PrepareState.Running(0, onComputer = true)
                tries.getOrPut(documentId, ::Tries).isOver() -> {
                    Log.w(SCOPE, "prepare stopped, nothing new after ${Tries.MAX} starts doc=$documentId")
                    PrepareState.Stopped
                }
                else -> {
                    val started = if (voice == PrepareVoice.Own) jobs.start(request, onComputer) else null
                    when {
                        // The engine is being built, or the computer has just gone.
                        started == null -> PrepareState.Running((before as? PrepareState.Running)?.percent ?: 0)
                        started.done -> PrepareState.Ready(request.upToLabel)
                        onComputer -> {
                            computerTaken = true
                            // What the computer refuses has a pause of its own ([endedShort]).
                            tries.remove(documentId)
                            running(started, onComputer = true)
                        }
                        else -> running(started, onComputer = false)
                    }
                }
            }
            mutableStates.update { it + (documentId to state) }
        }
    }

    /** The document's range on the computer stopped before its end; true while the retry pause after that runs. */
    private fun endedShort(documentId: String, status: PrepareProgress, nowMs: Long): Boolean {
        if (status.running || status.total == 0 || status.done) return false
        val retryAt = computerRetryAt.getOrPut(documentId) { nowMs + COMPUTER_RETRY_MS }
        if (nowMs < retryAt) return true
        computerRetryAt.remove(documentId)
        return false
    }

    private fun running(progress: PrepareProgress, onComputer: Boolean) =
        PrepareState.Running((progress.ready.toLong() * PERCENT / progress.total.coerceAtLeast(1)).toInt(), onComputer)

    /** One request as the core sees it now; [onHelper]: its range is being made on the computer. */
    private data class Look(val request: PrepareRequest, val status: PrepareProgress?, val onHelper: Boolean)

    private companion object {
        const val SCOPE = "Prepare"
        const val PERCENT = 100
        const val PIN_DAYS_MS = 14L * 24 * 60 * 60 * 1000
        const val COMPUTER_RETRY_MS = 30_000L
        val WAITS = setOf(PrepareState.WaitingForCharger, PrepareState.WaitingForVoice, PrepareState.WaitingForExport)
    }
}
