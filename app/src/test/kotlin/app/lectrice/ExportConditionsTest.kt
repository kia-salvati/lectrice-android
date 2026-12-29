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
}
