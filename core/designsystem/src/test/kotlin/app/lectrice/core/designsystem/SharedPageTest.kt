package app.lectrice.core.designsystem

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import app.lectrice.core.model.Letters
import app.lectrice.core.model.Lines
import app.lectrice.core.model.Paper
import app.lectrice.core.model.Spacing
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

/** The colours and letters that phone and computer share: the web page runs the same file. */
@RunWith(RobolectricTestRunner::class)
class SharedPageTest {
    private val file = shared("page-look.json")
    private val papers = file.getJSONObject("papers")

    private fun shared(name: String): JSONObject {
        val folder = checkNotNull(System.getProperty("lectrice.sharedCases")) { "run through Gradle, which knows where the core's shared-cases are" }
        return JSONObject(File(folder, name).readText())
    }

    private fun JSONArray.objects(): List<JSONObject> = List(length(), ::getJSONObject)

    /** With the names of the shared file. */
    private fun coloursOf(set: TokenSet): Map<String, Long> = mapOf(
        "background" to set.bg, "second" to set.bg2, "text" to set.fg, "muted" to set.fg2, "accent" to set.accent,
        "sentence" to set.hl, "sentenceText" to set.hlFg, "quiet" to set.quiet,
    )

    @Test
    fun `each paper has the shared colours, and they can be read on it`() {
        val pairs = papers.getJSONArray("pairs").run { List(length()) { getJSONArray(it).getString(0) to getJSONArray(it).getString(1) } }
        for (paper in papers.getJSONArray("values").objects()) {
            val name = paper.getString("id")
            // The phone's own light or dark.
            val expected = paper.optJSONObject("colours") ?: continue
            val colours = coloursOf(Tokens.of(checkNotNull(Paper.byId(name)), isSystemDark = false))
            assertEquals(name, expected.keys().asSequence().associateWith(expected::getString), colours.mapValues { hex(it.value) })
            for ((text, background) in pairs) {
                val ratio = contrast(colours.getValue(text), colours.getValue(background))
                assertTrue("$name: $text on $background is $ratio", ratio >= paper.getDouble("least"))
            }
        }
    }

    @Test
    fun `contrast is counted as on the computer`() {
        for (case in papers.getJSONArray("contrastCases").objects()) {
            val colour = { name: String -> case.getString(name).removePrefix("#").toLong(16) }
            assertEquals(case.getDouble("is"), contrast(colour("a"), colour("b")), 0.006)
        }
    }

    /** A line's height is told in letter sizes, so smaller letters have lower lines. */
    @Test
    fun `letters, lines and spacing come out at the shared sizes`() {
        val usual = TextStyle(fontSize = 100.sp, lineHeight = (100 * Lines.Usual.height).sp)
        for (letters in file.getJSONArray("letters").objects()) for (lines in file.getJSONArray("lines").objects()) for (spacing in file.getJSONArray("spacing").objects()) {
            val name = listOf(letters, lines, spacing).joinToString { it.getString("id") }
            val shown = ReadingLetters(
                checkNotNull(Letters.byId(letters.getString("id"))),
                checkNotNull(Lines.byId(lines.getString("id"))),
                checkNotNull(Spacing.byId(spacing.getString("id"))),
                family = null,
            )
            val style = shown.of(usual)
            val size = 100 * letters.getDouble("size")
            assertEquals(name, size, style.fontSize.value.toDouble(), 0.01)
            assertEquals(name, size * lines.getDouble("phone") * letters.getDouble("lineHeight"), style.lineHeight.value.toDouble(), 0.01)
            assertEquals(name, spacing.getDouble("letters"), style.letterSpacing.takeIf { it.isEm }?.value?.toDouble() ?: 0.0, 0.0001)
            // Each space has the room between letters, too.
            assertEquals(name, spacing.getDouble("letters") + spacing.getDouble("words"), shown.wordSpacing?.value?.toDouble() ?: 0.0, 0.0001)
        }
    }

    @Test
    fun `messages have the words of the computer`() {
        val resources = RuntimeEnvironment.getApplication().resources
        val said = { id: Int -> resources.getString(id).replace('’', '\'') }
        assertEquals(shared("audio-errors.json").getJSONObject("messages").getJSONObject("sentenceLeftOut").getString("text"), said(R.string.message_sentence_left_out))
        val timer = shared("sleep-timer.json").getJSONArray("books").objects().mapNotNull { if (it.isNull("says")) null else it.getString("says") }
        assertEquals(timer.distinct(), listOf(said(R.string.message_no_chapters)))
    }
}
