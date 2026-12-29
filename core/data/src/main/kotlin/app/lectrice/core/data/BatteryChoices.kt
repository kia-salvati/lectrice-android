package app.lectrice.core.data

import android.content.Context
import app.lectrice.core.model.SystemPauseCause

/**
 * The exports that their user continued while they were paused to save battery: that is no reason to pause them any more, up to their end or to his own
 * pause. Kept over the end of the app.
 */
class BatteryChoices(context: Context) {
    private val prefs = context.getSharedPreferences("exports", Context.MODE_PRIVATE)
    private val ids: Set<String> get() = prefs.getStringSet(CONTINUED, null).orEmpty()

    operator fun contains(exportId: String): Boolean = exportId in ids

    /** [pausedFor]: what it was paused for until now. */
    fun onContinued(exportId: String, pausedFor: SystemPauseCause?) {
        if (pausedFor == SystemPauseCause.Battery) change { it + exportId }
    }

    fun onPausedByUser(exportId: String) = change { it - exportId }

    fun keepOnly(unfinished: Set<String>) = change { it intersect unfinished }

    /** The service looks after the exports each second, also while somebody presses a button. */
    @Synchronized
    private fun change(by: (Set<String>) -> Set<String>) {
        val next = by(ids)
        if (next != ids) prefs.edit().putStringSet(CONTINUED, next).apply()
    }

    private companion object {
        const val CONTINUED = "continued-on-low-battery"
    }
}
