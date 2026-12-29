package app.lectrice.core.data

import android.content.Context

/**
 * The exports that their user continued while the phone saved battery: that is no reason to pause them any more, up to their end or to his own pause.
 * Kept over the end of the app. [savesBattery]: the phone does so now, whether it is hot as well or not.
 */
class BatteryChoices(context: Context, private val savesBattery: () -> Boolean) {
    private val prefs = context.getSharedPreferences("exports", Context.MODE_PRIVATE)
    private val ids: Set<String> get() = prefs.getStringSet(CONTINUED, null).orEmpty()

    operator fun contains(exportId: String): Boolean = exportId in ids

    /** Whatever it was paused for: the phone's state now would pause it again. */
    fun onContinued(exportId: String) {
        if (savesBattery()) change { it + exportId }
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
