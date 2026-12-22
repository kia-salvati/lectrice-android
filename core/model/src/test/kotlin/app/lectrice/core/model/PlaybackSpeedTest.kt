package app.lectrice.core.model

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.roundToInt

/** The web page runs the same cases. */
class PlaybackSpeedTest {
    private val cases = sharedCases("speed-grid.json")

    @Suppress("UNCHECKED_CAST")
    private fun rows(name: String) = cases.getValue(name) as List<Map<String, Any?>>

    private fun Any?.percent(): Int = (this as Double).roundToInt()

    private fun check(name: String, actual: (Map<String, Any?>) -> PlaybackSpeed) =
        rows(name).forEach { row -> assertEquals("$name $row", row["becomes"].percent(), actual(row).percent) }

    @Test
    fun `the grid, its ends and the known speeds`() {
        val expected = cases["min"].percent()..cases["max"].percent() step cases["step"].percent()
        assertEquals(expected.toList(), PlaybackSpeed.ALL.map { it.percent })
        assertEquals(listOf(PlaybackSpeed.ALL.first(), PlaybackSpeed.ALL.last()), listOf(PlaybackSpeed.MIN, PlaybackSpeed.MAX))
        assertEquals(cases["default"].percent(), PlaybackSpeed.DEFAULT.percent)
        assertEquals((cases["shortcuts"] as List<*>).map { it.percent() }, PlaybackSpeed.SHORTCUTS.map { it.percent })
    }

    @Test
    fun `a percent off the grid becomes the nearest speed`() = check("toGrid") { PlaybackSpeed.fromPercent(it["percent"].percent()) }

    @Test
    fun `one step slower and faster stop at the ends`() {
        check("slower") { PlaybackSpeed.fromPercent(it["percent"].percent()).slower() }
        check("faster") { PlaybackSpeed.fromPercent(it["percent"].percent()).faster() }
    }

    /** The page stores text, the phone a number: what isn't a whole number was never stored here. */
    @Test
    fun `what an earlier start saved`() = check("stored") { PlaybackSpeed.fromStored((it["text"] as String?)?.toIntOrNull()) }

    @Test
    fun `labels have no trailing zeros`() {
        rows("labels").forEach { row -> assertEquals(row["label"], PlaybackSpeed.fromPercent(row["percent"].percent()).label) }
        assertEquals("the speed of an audiobook file can lie off the grid", listOf("0.5×", "1.12×", "3×"), listOf(50, 112, 300).map(PlaybackSpeed::labelOf))
    }
}
