package app.lectrice.core.work

import android.app.Application
import android.content.Intent
import android.os.BatteryManager
import app.lectrice.core.playback.DeviceConditions
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Making speech ahead, exports and preparing call the same battery low. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LowBatteryTest {
    private val app = RuntimeEnvironment.getApplication()

    @Suppress("DEPRECATION")
    private fun batteryIs(level: Int, of: Int, isPluggedIn: Boolean) = app.sendStickyBroadcast(
        Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_LEVEL, level).putExtra(BatteryManager.EXTRA_SCALE, of)
            .putExtra(BatteryManager.EXTRA_PLUGGED, if (isPluggedIn) BatteryManager.BATTERY_PLUGGED_USB else 0),
    )

    @Test
    fun `it is low up to 15 percent`() {
        for ((level, scale, isLow) in listOf(Triple(15, 100, true), Triple(16, 100, false), Triple(30, 200, true), Triple(32, 200, false))) {
            batteryIs(level, scale, isPluggedIn = true)
            assertEquals("$level of $scale", !isLow, Charger(app).isCharging())
            batteryIs(level, scale, isPluggedIn = false)
            assertEquals("$level of $scale", isLow, DeviceConditions(app).conditions.value.batteryLow(wasLow = false))
        }
    }
}
