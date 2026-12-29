package app.lectrice.core.playback

import app.lectrice.core.data.Log
import app.lectrice.core.data.RustCore
import app.lectrice.core.model.SettingsStore
import app.lectrice.core.model.ShortPause
import app.lectrice.core.model.suspendRunCatching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** What the core is told about making speech ahead. */
interface ReadAheadCalls {
    suspend fun setMinutes(minutes: UInt)

    /** Drops what is still to be made ahead for this book. The sentence that is being made is kept. */
    suspend fun stop(documentId: String)
}

class CoreReadAhead(private val core: RustCore) : ReadAheadCalls {
    override suspend fun setMinutes(minutes: UInt) = core.call("set_read_ahead_minutes") { it.setReadAheadMinutes(minutes) }

    override suspend fun stop(documentId: String) {
        core.call("stop_read_ahead") { it.stopReadAhead(documentId) }
        // The link to the computer stays open for a chapter that is prepared there, and the computer would go on with this, too.
        core.call("helper_stop_document") { it.helperStopDocument(documentId) }
    }
}

/**
 * Applies [ReadAheadGovernor]'s mode to the core (file 08 §3.3): Full = the setting's minutes, Reduced = 2, Off =
 * `stop_read_ahead` once and `plan_ahead = false` until the mode leaves Off. Every input change re-decides at once; a
 * pause re-decides again after 60 s, a cool-down after 2 minutes. Nothing here ends exports or a chapter that is prepared.
 *
 * Computer helper (file 24 §3.10): the mode is published in [modes]; the helper runs in Full and Reduced and stops in
 * Off. While the computer is lost, Full uses the helper's "lost" length ([onHelperLostMinutes]) instead of the setting.
 *
 * The core keeps the minutes with its speech services, which only exist once an engine is assembled ([engineAssembled])
 * and are rebuilt on every engine load: the minutes are sent then, never before.
 */
class ReadAheadController(
    private val calls: ReadAheadCalls,
    private val settings: SettingsStore,
    private val engineAssembled: StateFlow<Long?>,
    private val scope: CoroutineScope,
    private val elapsedMs: () -> Long,
    /** Asks for the current sentence again, so that the core plans from it. Must return at once. */
    private val planAgain: () -> Unit,
) {
    private val mutableModes = MutableStateFlow(AheadMode.Off)
    val modes: StateFlow<AheadMode> = mutableModes.asStateFlow()
    private val isSomebodyThere = MutableStateFlow(false)
    private var helperLostMinutes: UInt? = null
    private var documentId: String? = null
    private var reading = Reading.Stopped
    private var isAppInFront = false
    private var pausedSinceMs: Long? = null
    private var sleepTimerFired = false
    private var lowMemory = false
    private var heat = Heat.None
    private var coolSinceMs: Long? = null
    private var batteryWasLow = false
    private var conditions: Conditions? = null
    private var mode: AheadMode? = null

    /** The plan went with the mode Off. After that the player asks for its next sentence only when its own 15 s run low: late for a slow phone. */
    private var isPlanDropped = false
    private var appliedMinutes: UInt? = null
    private var recheck: Job? = null

    init {
        scope.launch { engineAssembled.filterNotNull().collect { onEngineAssembled() } }
    }

    @Synchronized
    private fun onEngineAssembled() {
        appliedMinutes = null
        update()
    }

    @Synchronized
    fun onBook(documentId: String?) {
        if (documentId != this.documentId) this.documentId?.let { old -> stopFor(old) }
        this.documentId = documentId
        sleepTimerFired = false
        update()
    }

    @Synchronized
    fun onReading(next: Reading) {
        if (next == Reading.UnderWay) {
            sleepTimerFired = false
            lowMemory = false
            pausedSinceMs = null
        } else if (reading == Reading.UnderWay) {
            pausedSinceMs = elapsedMs()
        }
        reading = next
        update()
    }

    @Synchronized
    fun onAppInFront(isInFront: Boolean) {
        isAppInFront = isInFront
        update()
    }

    /** Returns once somebody waits for speech ([ReadAheadGovernor.isSomebodyThere]). Blocks a thread that may be interrupted. */
    fun awaitSomebody() = runBlocking { isSomebodyThere.first { it } }

    /**
     * One [request] for speech, which plans ahead or doesn't. It can plan after the stop that came while it was on its way (it waits for the
     * computer, for instance), so that stop is repeated then. Blocks; any thread.
     */
    fun <T> speak(documentId: String, request: (planAhead: Boolean) -> T): T {
        val planAhead = plansFor(documentId)
        try {
            return request(planAhead)
        } finally {
            if (planAhead && !plansFor(documentId)) stopFor(documentId)
        }
    }

    @Synchronized
    private fun plansFor(documentId: String): Boolean = mode != AheadMode.Off && documentId == this.documentId

    @Synchronized
    fun onSleepTimerFired() {
        sleepTimerFired = true
        update()
    }

    @Synchronized
    fun onLowMemory() {
        if (reading == Reading.UnderWay) return
        lowMemory = true
        update()
    }

    @Synchronized
    fun onConditions(next: Conditions) {
        val now = elapsedMs()
        coolSinceMs = if (next.thermalStatus >= THERMAL_SEVERE) null else coolSinceMs ?: now
        heat = ReadAheadGovernor.nextHeat(heat, next.thermalStatus, coolSinceMs, now)
        batteryWasLow = next.batteryLow(batteryWasLow)
        conditions = next
        update()
    }

    /** The setting changed: Full mode applies the new minutes from the next sentence. */
    @Synchronized
    fun onSettingChanged() {
        appliedMinutes = null
        update()
    }

    /** The computer helper went away (`minutes`: the local read-ahead's length until it is back) or is back (`null`). */
    @Synchronized
    fun onHelperLostMinutes(minutes: UInt?) {
        if (minutes == helperLostMinutes) return
        helperLostMinutes = minutes
        update()
    }

    private fun update() {
        val now = elapsedMs()
        isSomebodyThere.value = ReadAheadGovernor.isSomebodyThere(reading, isAppInFront)
        val decision = ReadAheadGovernor.decide(
            GovernorInputs(
                hasBook = documentId != null,
                reading = reading,
                isAppInFront = isAppInFront,
                pausedSinceMs = pausedSinceMs,
                sleepTimerFired = sleepTimerFired,
                lowMemoryWhileStopped = lowMemory,
                heat = heat,
                batterySaver = conditions?.batterySaver == true,
                batteryLowNotCharging = batteryWasLow,
                nowMs = now,
            ),
        )
        if (decision.mode != mode) {
            Log.i(SCOPE, "read_ahead_mode from=$mode to=${decision.mode} reason=${decision.reason}")
            mode = decision.mode
            mutableModes.value = decision.mode
            if (decision.mode == AheadMode.Off) documentId?.let(::stopFor)
        }
        if (decision.mode == AheadMode.Off) {
            isPlanDropped = documentId != null
        } else if (isPlanDropped && reading == Reading.UnderWay) {
            isPlanDropped = false
            planAgain()
        }
        val minutes = when (decision.mode) {
            AheadMode.Full -> helperLostMinutes ?: settings.settings.value.readAhead.minutes.toUInt()
            AheadMode.Reduced -> ReadAheadGovernor.REDUCED_MINUTES
            AheadMode.Off -> null
        }
        if (minutes != null && minutes != appliedMinutes && engineAssembled.value != null) {
            appliedMinutes = minutes
            scope.launch {
                suspendRunCatching { calls.setMinutes(minutes) }
                    .onFailure { synchronized(this@ReadAheadController) { if (appliedMinutes == minutes) appliedMinutes = null } }
            }
        }
        scheduleRecheck(now)
    }

    /** The pause rule and the cool-down are timed: look again when they could flip. */
    private fun scheduleRecheck(now: Long) {
        recheck?.cancel()
        val waits = listOfNotNull(
            pausedSinceMs?.let { ShortPause.MS - (now - it) }?.takeIf { it > 0 },
            coolSinceMs?.takeIf { heat != Heat.None }?.let { ReadAheadGovernor.COOL_DOWN_MS - (now - it) }?.takeIf { it > 0 },
        )
        val wait = waits.minOrNull() ?: return
        recheck = scope.launch {
            delay(wait + 1)
            synchronized(this@ReadAheadController) {
                conditions?.let { c ->
                    heat = ReadAheadGovernor.nextHeat(heat, c.thermalStatus, coolSinceMs, elapsedMs())
                }
                update()
            }
        }
    }

    private fun stopFor(documentId: String) {
        scope.launch { suspendRunCatching { calls.stop(documentId) } }
    }

    private companion object {
        const val SCOPE = "ReadAhead"
        const val THERMAL_SEVERE = 3
    }
}
