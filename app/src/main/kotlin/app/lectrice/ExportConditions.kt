package app.lectrice

import app.lectrice.core.model.SystemPauseCause
import app.lectrice.core.playback.Conditions

/** File 10 §3.7: exports pause at thermal CRITICAL, and in battery saver or at ≤ 15 % while not charging. */
internal fun Conditions.exportPauseCause(): SystemPauseCause? = when {
    thermalStatus >= THERMAL_CRITICAL -> SystemPauseCause.Heat
    batterySaver || batteryLow(wasLow = false) -> SystemPauseCause.Battery
    else -> null
}

/** Cooler than an export's pause asks for, so that it doesn't start and stop at the edge. What was paused goes on after [CALM_MS] of it. */
internal fun Conditions.isCalm(): Boolean = exportPauseCause() == null && thermalStatus <= THERMAL_MODERATE

internal const val CALM_MS = 120_000L
private const val THERMAL_MODERATE = 2
private const val THERMAL_CRITICAL = 4
