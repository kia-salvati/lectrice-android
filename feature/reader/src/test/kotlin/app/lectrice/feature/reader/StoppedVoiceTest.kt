package app.lectrice.feature.reader

import androidx.annotation.StringRes
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.model.BlockKind
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.Paper
import app.lectrice.core.model.PlaybackSpeed
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.SleepTimer
import app.lectrice.core.model.StatusPart
import app.lectrice.core.model.VoiceStop
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.lang.reflect.Proxy

/** The voice has stopped by itself: why, and what can be pressed. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h800dp-xhdpi")
class StoppedVoiceTest {
    @get:Rule val compose = createComposeRule()

    private val paused = PlayerInfo(
        PlaybackStatus.Paused, error = null, isPlaying = false, isInterrupted = false, listOf(StatusPart("p. 1")), OPEN_LISTEN, PlaybackSpeed.X1, SleepTimer.Off,
        sleepShort = null, sleepSummary = "Off", bookPercent = 0, bookTimeLeft = "5 min left", bookFraction = 0f, bufferedFraction = 0f, chapterTicks = emptyList(), sliderCaption = "0 %",
        chapterLineTitle = "p. 1", chapterLineDetail = "", hasToc = false, canPreviousSection = false, canNextSection = false, voice = null, ReadAloud(),
    )
    private var state by mutableStateOf(
        ReaderUiState(ReaderContent.Ready("The Invented Book", testBlocks, emptyList(), pageCount = 3, pageLabels = emptyMap()), stand = Stand.Heard, startAt = LookAt(0, 1)).copy(
            currentSentenceId = 1,
            currentBlockIndex = 0,
            currentPage = 1,
            player = paused,
            listen = ListenInfo("The Invented Book", "p. 1", previous = null, current = "A sentence.", next = null, BlockKind.Paragraph, currentBoxText = null, "0 %", "5 min left", chapterFraction = 0f, sectionTicks = emptyList()),
        ),
    )
    private val asked = mutableListOf<String>()
    private val actions = object : ReaderActions by (Proxy.newProxyInstance(ReaderActions::class.java.classLoader, arrayOf(ReaderActions::class.java)) { _, call, _ -> null.also { asked += call.name } } as ReaderActions) {}
    private var fontScale by mutableFloatStateOf(1f)

    private fun show() = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            LectriceTheme(Paper.Light) { ReaderScreen(state, actions, onBack = { asked += "back" }, listenOverLockScreen = false, onOnlyListening = {}, exportPage = {}) }
        }
    }

    private fun openListenView() {
        show()
        compose.onNodeWithContentDescription(OPEN_LISTEN).performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithContentDescription("Back to reading").assertExists()
    }

    private fun stop(banner: ReaderBanner) {
        state = state.copy(banner = banner, player = paused.copy(status = PlaybackStatus.VoiceFailed))
        compose.waitForIdle()
    }

    private fun withWords(@StringRes text: Int) = compose.onNodeWithText(RuntimeEnvironment.getApplication().resources.getString(text))

    private fun reasonOf(banner: ReaderBanner) = withWords(checkNotNull(banner.problem).text)

    private fun buttonOf(banner: ReaderBanner) = withWords(checkNotNull(banner.problem).action)

    /** Of the button that lies on top. */
    private fun canPress(name: String) = SemanticsProperties.Disabled !in compose.onAllNodesWithContentDescription(name).fetchSemanticsNodes().last().config

    private fun buttonsAt(status: PlaybackStatus): List<String> {
        state = state.copy(player = paused.copy(status = status))
        compose.waitForIdle()
        return BUTTONS.filter(::canPress)
    }

    /** Play tries again, and a move leaves the place that can't be read. Without a model neither helps. */
    @Test
    fun `everything can be pressed in the Listen view, but not without a model`() {
        show()
        compose.onNodeWithContentDescription(OPEN_LISTEN).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(BUTTONS, buttonsAt(PlaybackStatus.Paused))
        assertEquals(BUTTONS, buttonsAt(PlaybackStatus.VoiceFailed))
        assertEquals(emptyList<String>(), buttonsAt(PlaybackStatus.VoiceMissing))
    }

    @Test
    fun `the same in the player's sheet, where Play always answers`() {
        show()
        compose.onNodeWithContentDescription("Player and settings").performClick()
        assertEquals(BUTTONS, buttonsAt(PlaybackStatus.Paused))
        assertEquals(BUTTONS, buttonsAt(PlaybackStatus.VoiceFailed))
        assertEquals(listOf("Play"), buttonsAt(PlaybackStatus.VoiceMissing))
    }

    @Test
    fun `each reason has its words, and three in a row those of the computer`() {
        val resources = RuntimeEnvironment.getApplication().resources
        val words = VoiceStop.entries.associateWith { resources.getString(ReaderBanner.VoiceFailed(why = it).text) }
        assertEquals(VoiceStop.entries.size, words.values.toSet().size)
        val folder = checkNotNull(System.getProperty("lectrice.sharedCases")) { "run through Gradle, which knows where the core's shared-cases are" }
        val shared = JSONObject(File(folder, "audio-errors.json").readText()).getJSONObject("messages").getJSONObject("voiceStopped").getString("text")
        assertEquals(shared, words.getValue(VoiceStop.SentencesFailed).replace('’', '\''))
    }

    @Test
    fun `the screen says why`() {
        val resources = RuntimeEnvironment.getApplication().resources
        show()
        VoiceStop.entries.forEach { why ->
            val banner = ReaderBanner.VoiceFailed(why = why)
            state = state.copy(banner = banner)
            compose.onNodeWithText(resources.getString(banner.text)).assertIsDisplayed()
        }
    }

    // ===== in the Listen view, which lies over the reader's banner =====

    private val everyReason = VoiceStop.entries.map { ReaderBanner.VoiceFailed(why = it) } + ReaderBanner.VoiceFailed(lowMemory = true) + ReaderBanner.AudiobookMissing

    @Test
    fun `the open Listen view says why, too, and has the button that helps`() {
        openListenView()
        for (banner in everyReason) {
            stop(banner)
            reasonOf(banner).assertIsDisplayed()
            compose.onNodeWithContentDescription(RuntimeEnvironment.getApplication().resources.getString(checkNotNull(banner.problem).text)).assertExists("TalkBack says it, $banner")
            asked.clear()
            buttonOf(banner).performClick()
            assertEquals("$banner", listOf("bannerAction"), asked)
        }
        state = state.copy(banner = null)
        compose.onNodeWithText("Try again").assertDoesNotExist()
    }

    @Test
    fun `closed there it stays closed, and is there again when the voice stops once more`() {
        openListenView()
        stop(ReaderBanner.VoiceFailed(why = VoiceStop.SentencesFailed))
        compose.onNodeWithContentDescription("Dismiss tip").performClick()
        compose.onNodeWithText("Try again").assertDoesNotExist()
        state = state.copy(banner = null)
        compose.waitForIdle()
        stop(ReaderBanner.VoiceFailed(why = VoiceStop.SentencesFailed))
        compose.onNodeWithText("Try again").assertIsDisplayed()
    }

    @Test
    fun `it covers neither the sentence nor the title, and the sentences around give their room`() {
        state = state.copy(listen = state.listen?.copy(previous = "The one before."))
        openListenView()
        compose.onNodeWithText("The one before.", useUnmergedTree = true).assertExists()
        for (banner in everyReason) {
            stop(banner)
            compose.onNodeWithText("The one before.", useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithContentDescription("Back to reading").assertIsDisplayed()
            assertTrue("$banner", buttonOf(banner).getUnclippedBoundsInRoot().bottom <= compose.onNodeWithText("A sentence.", useUnmergedTree = true).getUnclippedBoundsInRoot().top)
            assertTrue("$banner", reasonOf(banner).getUnclippedBoundsInRoot().top >= compose.onNodeWithContentDescription("Back to reading").getUnclippedBoundsInRoot().bottom)
        }
    }

    /** There isn't room for everything. */
    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun `with large letters on a small phone it leaves every button free, and its own are always there`() {
        fontScale = 2f
        openListenView()
        for (banner in everyReason) {
            stop(banner)
            buttonOf(banner).assertIsDisplayed()
            compose.onNodeWithContentDescription("Dismiss tip").assertIsDisplayed().assertWidthIsAtLeast(40.dp)
            assertTrue("$banner", buttonOf(banner).getUnclippedBoundsInRoot().bottom <= compose.onNodeWithContentDescription("Chapter progress").getUnclippedBoundsInRoot().top)
        }
    }

    // ===== a book that couldn't be opened =====

    @Test
    fun `Try again on a book that couldn't be opened tries again and doesn't leave`() {
        state = state.copy(content = ReaderContent.Failed(ErrorName.Internal), player = null, listen = null)
        show()
        asked.clear()
        compose.onNodeWithText("Try again").performClick()
        assertEquals(listOf("tryAgain"), asked)
    }

    private companion object {
        const val OPEN_LISTEN = "Page 1 of 3. Open the Listen view"
        val BUTTONS = listOf("Play", "Previous sentence", "Next sentence")
    }
}
