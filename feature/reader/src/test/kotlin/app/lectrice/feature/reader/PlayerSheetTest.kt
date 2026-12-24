package app.lectrice.feature.reader

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** P15-1: after a turn the sheet opened with the half height of the phone on its side. */
class PlayerSheetTest {
    @Test
    fun `the half stop follows the room, and hides nothing on a phone on its side`() {
        assertEquals(600.dp, halfHeight(869.dp))
        assertEquals(532.dp, halfHeight(760.dp))
        assertTrue("higher than the room, so all of the sheet", halfHeight(411.dp) > 411.dp)
    }
}
