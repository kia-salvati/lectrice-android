package app.lectrice.core.data

import app.lectrice.core.model.AudiobookMode
import app.lectrice.core.model.AudiobookTimeline
import app.lectrice.core.model.TimedSentence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** After another cleaning a sentence can have the number that another one had, and the file would be heard some sentences off. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class AudiobookMapsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val timeline = AudiobookTimeline(AudiobookMode.Sentences, fileSpeedPercent = 150, durationMs = 9_000, listOf(TimedSentence(0, 0, 2_000), TimedSentence(2, 2_000, 9_000)))

    /** As the app finds them when it starts. */
    private fun maps() = AudiobookMaps(File(folder.root, "maps"))

    @Test
    fun `a map is for one text of its book`() {
        val before = maps().apply { write("a", timeline, cleanerVersion = 5) }
        for (maps in listOf(before, maps())) {
            assertEquals(timeline, maps.read("a", cleanerVersion = 5))
            assertNull(maps.read("a", cleanerVersion = 21))
            assertNull(maps.read("b", cleanerVersion = 5))
        }
        before.write("a", timeline.copy(durationMs = 1), cleanerVersion = 21)
        assertEquals(1L to null, before.read("a", 21)?.durationMs to before.read("a", 5))
        before.delete("a")
        for (maps in listOf(before, maps())) assertNull(maps.read("a", cleanerVersion = 21))
    }

    @Test
    fun `one of which nobody knows the text is made again`() {
        maps().write("a", timeline, cleanerVersion = null)
        assertNull(maps().read("a", cleanerVersion = 21))
        File(folder.root, "maps/b.json").writeText("""{"mode":"Sentences","fileSpeedPercent":100,"durationMs":1,"sentences":[[0,0,1]]}""")
        assertNull("as version 0.2 wrote it", maps().read("b", cleanerVersion = 21))
    }
}
