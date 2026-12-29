package app.lectrice

import app.lectrice.core.model.SystemPauseCause
import app.lectrice.core.playback.Conditions

/** File 10 §3.7: exports pause at thermal CRITICAL, and in battery saver or at ≤ 15 % while not charging. */
internal fun Conditions.exportPauseCause(): SystemPauseCause? = when {
    thermalStatus >= THERMAL_CRITICAL -> SystemPauseCause.Heat
    savesBattery() -> SystemPauseCause.Battery
    else -> null
}

/** Battery saver, or low without the charger. Beside heat, too. */
internal fun Conditions.savesBattery(): Boolean = batterySaver || batteryLow(wasLow = false)

/** Cooler than an export's pause asks for, so that it doesn't start and stop at the edge. After [CALM_MS] of it those go on that may use the battery. */
internal fun Conditions.isCool(): Boolean = thermalStatus <= THERMAL_MODERATE

/** The same for all the others. */
internal fun Conditions.isCalm(): Boolean = exportPauseCause() == null && isCool()

internal const val CALM_MS = 120_000L
private const val THERMAL_MODERATE = 2
private const val THERMAL_CRITICAL = 4
