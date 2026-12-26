package app.lectrice.feature.reader

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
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
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

/** The whole screen of a book that is heard, and then isn't. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h800dp-xhdpi")
class ReaderStandScreenTest {
    @get:Rule val compose = createComposeRule()

    private val onlyShown = ReaderUiState(ReaderContent.Ready("The Invented Book", testBlocks, emptyList(), pageCount = 3, pageLabels = emptyMap()), stand = Stand.OnlyShown, startAt = LookAt(0, 1))
    private val heard = onlyShown.copy(
        stand = Stand.Heard,
        currentSentenceId = 1,
        currentBlockIndex = 0,
        currentPage = 1,
        back = BackUi("3", isOffered = true),
        player = PlayerInfo(
            PlaybackStatus.Paused, error = null, isPlaying = false, isInterrupted = false, listOf(StatusPart("p. 1")), "Page 1 of 3. Open the Listen view", PlaybackSpeed.X1, SleepTimer.Off,
            sleepShort = null, sleepSummary = "Off", bookPercent = 0, bookTimeLeft = "5 min left", bookFraction = 0f, bufferedFraction = 0f, chapterTicks = emptyList(), sliderCaption = "0 %",
            chapterLineTitle = "p. 1", chapterLineDetail = "", hasToc = false, canPreviousSection = false, canNextSection = false, voice = null, ReadAloud(),
        ),
        listen = ListenInfo("The Invented Book", "p. 1", previous = null, current = "A sentence.", next = null, BlockKind.Paragraph, currentBoxText = null, "0 %", "5 min left", chapterFraction = 0f, sectionTicks = emptyList()),
        banner = ReaderBanner.VoiceFailed(),
        helper = HelperLineUi("Making audio on Laptop · 12 min ready", needsAttention = false, pillMark = true, pillSpoken = null),
    )
    private var state by mutableStateOf(onlyShown)

    /** Nothing that matters is asked of them here. An object of its own, because a proxy doesn't know that it equals itself. */
    private val actions = object : ReaderActions by (Proxy.newProxyInstance(ReaderActions::class.java.classLoader, arrayOf(ReaderActions::class.java)) { _, _, _ -> null } as ReaderActions) {}

    private fun picture(name: String) = compose.onRoot().picture("stand-$name")

    private fun show() = compose.setContent { LectriceTheme(Paper.Light) { ReaderScreen(state, actions, onBack = {}, listenOverLockScreen = false, onOnlyListening = {}, exportPage = {}) } }

    @Test
    fun `when another book takes over, the screen looks as if this one had never been heard, also with the Listen view open`() {
        show()
        val neverHeard = picture("never-heard")
        state = heard
        assertEquals("the yellow sentence, the pill and the banner", false, neverHeard.sameAs(picture("heard")))
        state = onlyShown
        assertEquals(true, neverHeard.sameAs(picture("not-any-more")))

        state = heard
        // Without a finger, whose mark would go on shining in the picture.
        compose.onNodeWithContentDescription("Page 1 of 3. Open the Listen view").performSemanticsAction(SemanticsActions.OnClick)
        picture("listen")
        state = onlyShown
        assertEquals(true, neverHeard.sameAs(picture("not-any-more-after-listen")))
    }

    @Test
    fun `the player's sheet lives without the voice`() {
        state = heard
        show()
        compose.onNodeWithContentDescription("Player and settings").performClick()
        state = onlyShown
        picture("sheet-without-voice")
    }
}
