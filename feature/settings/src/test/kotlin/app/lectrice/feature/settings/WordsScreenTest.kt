package app.lectrice.feature.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.model.Correction
import app.lectrice.core.model.CorrectionExample
import app.lectrice.core.model.CorrectionKind
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.FakeCorrections
import app.lectrice.core.model.Paper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The page "Words". Pictures are left in `build/screens/`, to be looked at. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h640dp-xhdpi")
class WordsScreenTest {
    @get:Rule val compose = createComposeRule()
    private val corrections = FakeCorrections().apply { entries = CORES }
    private val words = LectriceWords(corrections, CoroutineScope(Dispatchers.Main.immediate))
    private var fontScale by mutableStateOf(1f)
    private var paper by mutableStateOf(Paper.Light)

    private fun show() = compose.setContent {
        val state by words.state.collectAsState()
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            LectriceTheme(paper) { WordsScreen(state, words, onBack = {}) }
        }
    }

    private fun entry(name: String) = compose.onNode(hasText(name) and isToggleable())

    private fun wordsOf(name: String) = entry(name).fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }

    @Test
    fun `the list has a heading of its own, and says how each is read`() {
        words.load()
        show()
        compose.onNode(hasText("Words") and isHeading()).assertIsDisplayed()
        compose.onNode(hasText("Words from Lectrice") and isHeading()).assertIsDisplayed()
        assertEquals("a rule does more than its examples show", listOf(KINGS, "The Roman numeral after a ruler’s name is read as “the Eighth”.", "For example:", "Henry VIII is read as Henry the Eighth.", "Elizabeth II is read as Elizabeth the Second."), wordsOf(KINGS))
        assertEquals("words are just these", listOf("Approximately", "The short form is read as the whole word.", "approx. is read as approximately."), wordsOf("Approximately"))
        assertEquals(Role.Switch, entry(KINGS).fetchSemanticsNode().config[SemanticsProperties.Role])
    }

    @Test
    fun `a switch is pressed anywhere on its row, and shows at once`() {
        words.load()
        show()
        corrections.answers = CompletableDeferred()
        entry(KINGS).assertIsOn().performClick()
        entry(KINGS).assertIsOff()
        entry("Approximately").assertIsOn()
        corrections.answers?.complete(Unit)
        entry(KINGS).assertIsOff()
        assertEquals(false, corrections.entries.first { it.name == KINGS }.isOn)
    }

    @Test
    fun `a refused switch says so where it stands`() {
        words.load()
        show()
        for ((reason, words) in listOf(
            ErrorName.CorrectionNotFound to "This couldn’t be changed. Try again.",
            ErrorName.StorageFull to "This couldn’t be changed. Your phone is out of space. Free up space and try again.",
        )) {
            corrections.failure = reason
            entry(KINGS).performScrollTo().performClick()
            entry(KINGS).assertIsOn()
            val message = compose.onNodeWithText(words).assertIsDisplayed().fetchSemanticsNode()
            assertEquals("TalkBack says it at once", LiveRegionMode.Assertive, message.config[SemanticsProperties.LiveRegion])
            assertEquals("right below its row", entry(KINGS).fetchSemanticsNode().boundsInRoot.bottom, message.boundsInRoot.top)
            compose.picture("words-refused-${reason.name}")
        }
    }

    @Test
    fun `before the list is there, and when it can't be read`() {
        show()
        compose.onNodeWithText("…").assertIsDisplayed()
        corrections.failure = ErrorName.StorageFailed
        words.load()
        compose.onNodeWithText("The list couldn’t be read.").assertIsDisplayed()
        compose.picture("words-failed")
        corrections.failure = null
        compose.onNodeWithText("Try again").performClick()
        entry(KINGS).assertIsDisplayed()
        compose.onNodeWithText("The list couldn’t be read.").assertDoesNotExist()
    }

    @Test
    fun `nothing is cut off, and all can be pressed`() {
        words.load()
        words.switch("money", false)
        show()
        for ((scale, name) in listOf(1f to "100", 2f to "200")) for (look in Paper.entries) {
            fontScale = scale
            paper = look
            entry(CORES.first().name).performScrollTo()
            compose.onNodeWithText("Words").performScrollTo()
            compose.picture("words-$name-${look.id}")
            for (entry in CORES) entry(entry.name).performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            compose.picture("words-$name-${look.id}-end")
        }
    }
}

private const val KINGS = "Kings, queens and popes"

/** The list of core 0.6. */
private val CORES = listOf(
    rule("titles", "Titles before a name", "Mr., Mrs., Ms., Dr. and Prof. are read in full, without a stop after the dot.", "Dr. Smith" to "Doctor Smith", "Mr. Brown" to "Mister Brown"),
    rule("rulers", KINGS, "The Roman numeral after a ruler’s name is read as “the Eighth”.", "Henry VIII" to "Henry the Eighth", "Elizabeth II" to "Elizabeth the Second"),
    rule("chapters", "Numbered chapters and parts", "A Roman numeral after a word like Chapter, Part or World War is read as a number.", "Chapter IV" to "Chapter 4", "World War I" to "World War One"),
    rule("money", "Amounts of money", "The currency is read after the number, as people say it.", "$3.5 million" to "3.5 million dollars", "£19.99" to "19 pounds and 99 pence"),
    rule("saints-and-streets", "Saints and streets", "St. is read as Saint before a name and as Street after one.", "St. Paul" to "Saint Paul", "Baker St., London" to "Baker Street, London"),
    rule("before-numbers", "Short forms before a number", "No., Fig., Vol. and p. are read in full when a number follows.", "See No. 5" to "See Number 5", "Fig. 3" to "Figure 3"),
    rule("comparisons", "Less than and greater than", "The signs < and > are read between numbers and single letters. In menus and code they stay silent.", "n < 10" to "n less than 10", "a > b" to "a greater than b"),
    rule("versus", "Versus", "The short form is read as the whole word.", "vs." to "versus", "vs" to "versus").copy(kind = CorrectionKind.Word),
    rule("approximately", "Approximately", "The short form is read as the whole word.", "approx." to "approximately").copy(kind = CorrectionKind.Word),
)

private fun rule(id: String, name: String, explanation: String, vararg cases: Pair<String, String>) =
    Correction(id, CorrectionKind.Rule, name, explanation, cases.map { (written, spoken) -> CorrectionExample(written, spoken) }, isOn = true)
