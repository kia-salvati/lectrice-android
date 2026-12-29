package app.lectrice.core.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import app.lectrice.core.data.Battery
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Battery saver, battery level/charging and the thermal status, as one observable value (file 08 §3.3 rules 5–7). */
data class Conditions(val batterySaver: Boolean, val battery: Battery, val thermalStatus: Int) {
    /** Low ([Battery.isLow]) and not charging; once low, it stays low until > 20 % or charging. */
    fun batteryLow(wasLow: Boolean): Boolean = !battery.isPluggedIn && (battery.isLow || (wasLow && battery.percent <= OKAY_PERCENT))

    private companion object {
        const val OKAY_PERCENT = 20
    }
}

class DeviceConditions(private val context: Context) {
    private val power = context.getSystemService(PowerManager::class.java)
    private val state = MutableStateFlow(read(null))
    val conditions: StateFlow<Conditions> = state.asStateFlow()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            state.value = read(if (intent.action == Intent.ACTION_BATTERY_CHANGED) intent else null)
        }
    }

    fun start() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        context.registerReceiver(receiver, filter)
        power.addThermalStatusListener(context.mainExecutor) { state.value = state.value.copy(thermalStatus = it) }
    }

    private fun read(battery: Intent?): Conditions =
        Conditions(power.isPowerSaveMode, battery?.let(Battery::of) ?: Battery.now(context), power.currentThermalStatus)
}
