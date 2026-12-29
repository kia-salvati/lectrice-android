package app.lectrice.core.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class ForegroundStayTest {
    @Test
    fun `a minute, but on Android 12 as long as Media3 lets it`() {
        assertEquals(listOf(60_000L, 600_000L, 600_000L, 60_000L, 60_000L), listOf(30, 31, 32, 33, 36).map(ForegroundStay::afterPauseMs))
    }
}
