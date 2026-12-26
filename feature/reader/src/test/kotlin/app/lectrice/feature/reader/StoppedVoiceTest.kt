package app.lectrice.feature.reader

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.model.BlockKind
import app.lectrice.core.model.Paper
import app.lectrice.core.model.PlaybackSpeed
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.SleepTimer
import app.lectrice.core.model.StatusPart
import app.lectrice.core.model.VoiceStop
import org.json.JSONObject
import org.junit.Assert.assertEquals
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
    private val actions = object : ReaderActions by (Proxy.newProxyInstance(ReaderActions::class.java.classLoader, arrayOf(ReaderActions::class.java)) { _, _, _ -> null } as ReaderActions) {}

    private fun show() = compose.setContent { LectriceTheme(Paper.Light) { ReaderScreen(state, actions, onBack = {}, listenOverLockScreen = false, onOnlyListening = {}, exportPage = {}) } }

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

    private companion object {
        const val OPEN_LISTEN = "Page 1 of 3. Open the Listen view"
        val BUTTONS = listOf("Play", "Previous sentence", "Next sentence")
    }
}
