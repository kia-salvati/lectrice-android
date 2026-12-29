package app.lectrice.core.data

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager

/** The battery as Android tells it now. What it doesn't tell counts as full and not plugged in. */
data class Battery(val percent: Int, val isPluggedIn: Boolean) {
    /** So low that Lectrice does no work of its own accord without the charger. */
    val isLow: Boolean get() = percent <= LOW_PERCENT

    companion object {
        private const val LOW_PERCENT = 15
        private const val FULL = 100

        fun now(context: Context): Battery = of(context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)))

        /** [changed]: an [Intent.ACTION_BATTERY_CHANGED]. */
        fun of(changed: Intent?): Battery {
            val level = changed?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = changed?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            return Battery(if (level >= 0 && scale > 0) level * FULL / scale else FULL, (changed?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0)
        }
    }
}
