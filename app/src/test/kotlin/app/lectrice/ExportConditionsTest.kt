package app.lectrice

import app.lectrice.core.data.Battery
import app.lectrice.core.model.SystemPauseCause
import app.lectrice.core.playback.Conditions
import org.junit.Assert.assertEquals
import org.junit.Test

class ExportConditionsTest {
    private val good = Conditions(batterySaver = false, Battery(percent = 80, isPluggedIn = false), thermalStatus = 0)

    @Test
    fun `heat and an empty battery pause exports, and they go on only when it is over for sure`() {
        val cases = listOf(
            good to (null to true),
            good.copy(thermalStatus = 2) to (null to true),
            good.copy(thermalStatus = 3) to (null to false),
            good.copy(thermalStatus = 4) to (SystemPauseCause.Heat to false),
            good.copy(batterySaver = true) to (SystemPauseCause.Battery to false),
            good.copy(battery = Battery(15, isPluggedIn = false)) to (SystemPauseCause.Battery to false),
            good.copy(battery = Battery(15, isPluggedIn = true)) to (null to true),
        )
        for ((now, expected) in cases) assertEquals("$now", expected, now.exportPauseCause() to now.isCalm())
    }

    @Test
    fun `heat comes before the battery, and has its own end`() {
        val saving = good.copy(batterySaver = true)
        assertEquals(SystemPauseCause.Heat to false, saving.copy(thermalStatus = 4).run { exportPauseCause() to isCool() })
        assertEquals(SystemPauseCause.Battery to false, saving.copy(thermalStatus = 3).run { exportPauseCause() to isCool() })
        assertEquals(true, saving.copy(thermalStatus = 2).isCool())
        val low = good.copy(battery = Battery(15, isPluggedIn = false))
        assertEquals(listOf(true, true, true, false), listOf(saving, saving.copy(thermalStatus = 4), low, good).map { it.savesBattery() })
    }
}
