package app.lectrice.feature.reader

import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.model.Paper
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.TocEntry
import app.lectrice.core.model.UnsavedNotes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/** The screen with its view model, opened while another book is listened to: what each press does. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h800dp-xhdpi")
class TwoBooksScreenTest {
    @get:Rule val compose = createComposeRule()
    private val appScope = CoroutineScope(Dispatchers.Main)
    private val shown = inventedDocument().copy(toc = listOf(TocEntry(0, "1. First", 1, 0, 1), TocEntry(1, "2. Second", 1, 4, 3)), lastSentenceId = 1)
    private val another = PlaybackState(documentId = "another", currentSentenceId = 3, status = PlaybackStatus.Playing, wasPlayed = true, title = "Another Book")
    private val playback = BooksPlayback(appScope).apply { state.value = another }

    @Before
    fun open() {
        val settings = FakeSettings()
        val bookmarks = FakeBookmarks()
        val helper = FakeHelper()
        val model = ReaderViewModel(
            shown.id, FakeLibrary(shown), playback, settings, FakeVoices(), NoSamples, FakeVoice(), FakeModels(), RecordingNavigation(),
            PreparePresenter(shown.id, FakePrepares(), FakeModels(), helper) { 0L },
            AudiobookSourcePresenter(shown.id, FakeAudiobooks(), playback, settings),
            helper, bookmarks, FakeSearch(total = 1), FakePages(), UnsavedNotes(bookmarks, FakeNotesFile(), appScope, Dispatchers.Main) {}, appScope, MutableStateFlow(null),
            computation = Dispatchers.Main,
        )
        model.open(ReaderWish.Look)
        compose.setContent {
            val state by model.uiState.collectAsStateWithLifecycle()
            LectriceTheme(Paper.Light) { ReaderScreen(state, model, onBack = {}, listenOverLockScreen = false, onOnlyListening = {}, exportPage = {}) }
        }
        settle()
    }

    @After
    fun leave() = appScope.cancel()

    /** The view model waits by Android's clock, the screen by its own. */
    private fun settle() = repeat(3) {
        ShadowLooper.idleMainLooper(400, TimeUnit.MILLISECONDS)
        compose.waitForIdle()
    }

    private fun press(description: String) {
        compose.onNodeWithContentDescription(description).performSemanticsAction(SemanticsActions.OnClick)
        settle()
    }

    private fun count(description: String) = compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().size

    private fun hold(words: String) {
        compose.onNodeWithText(words, substring = true).performTouchInput { longClick(center) }
        settle()
    }

    @Test
    fun `Listen to takes over, and nothing before that touches the voice`() {
        assertEquals(another to 0, playback.state.value to playback.asked)
        press(LISTEN)
        assertEquals(listOf(shown.id to null), playback.listened.toList())
        assertEquals("its own pill is there", listOf(0, 1, 1), listOf(LISTEN, "Pause", "Player and settings").map(::count))
    }

    @Test
    fun `a held sentence offers to listen from there, and a bookmark whose note makes the heard book wait`() {
        hold("sentence number 4")
        compose.onNodeWithText("Bookmark this sentence").performClick()
        settle()
        assertEquals(another, playback.state.value)
        compose.onNodeWithText("Add a note").performClick()
        settle()
        compose.onNode(hasSetTextAction()).performSemanticsAction(SemanticsActions.RequestFocus)
        settle()
        assertEquals("wait", playback.noted.last())
        compose.onNodeWithText("Done").performClick()
        settle()
        assertEquals("go on" to another, playback.noted.last() to playback.state.value)

        hold("sentence number 2")
        compose.onNodeWithText("Play from here").performClick()
        settle()
        assertEquals("the held one, or the next one in its paragraph", shown.id, playback.listened.single().first)
        assertEquals(1, count("Pause"))
    }

    @Test
    fun `chapters, places that were found and pages are looked at, and the other book reads on`() {
        press("Chapters and find")
        press("2. Second, page 3")
        press("Chapters and find")
        compose.onNodeWithContentDescription("Find a word or a chapter").performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("lamp")) }
        settle()
        press("the lamp again, page 1")
        assertEquals("the list has closed", 0, count("Find a word or a chapter"))
        assertEquals(Triple(another, 0, 0), Triple(playback.state.value, playback.asked, playback.listened.size))
        assertEquals(1, count(LISTEN))
    }

    private companion object {
        const val LISTEN = "Listen to \u2068The Invented Book\u2069"
    }
}
