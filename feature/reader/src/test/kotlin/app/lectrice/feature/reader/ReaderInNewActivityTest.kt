package app.lectrice.feature.reader

import android.content.res.Configuration
import android.os.Bundle
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.model.Paper
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.UnsavedNotes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Another font size or language: Android makes a new Activity, and the reader's view model stays. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h800dp-xhdpi")
class ReaderInNewActivityTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun waitUntil(isSo: () -> Boolean) = compose.waitUntil(5_000) {
        shadowOf(Looper.getMainLooper()).idle()
        isSo()
    }

    @Test
    fun `a note stays open with what was typed, and the reading waits for it as before`() {
        val activity = Robolectric.buildActivity(ReaderActivity::class.java).setup()
        val model = activity.get().model
        val playback = activity.get().playback
        playback.state.value = PlaybackState(inventedDocument().id, currentSentenceId = 2, status = PlaybackStatus.Playing, wasPlayed = true)
        waitUntil { model.uiState.value.currentSentenceId == 2 }
        model.openNote(2)
        waitUntil { model.uiState.value.note != null }
        compose.onNodeWithContentDescription("Note").performTextInput("An unfinished tho")
        compose.waitForIdle()
        val before = activity.get()
        activity.configurationChange(Configuration(before.resources.configuration).apply { fontScale += 0.3f }).visible()
        compose.waitForIdle()

        assertNotSame(before, activity.get())
        assertEquals(model, activity.get().model)
        compose.onNodeWithContentDescription("Note").assertTextEquals("An unfinished tho")
        assertEquals("nobody told the player to go on, or that the note is out of sight", emptyList<String>(), playback.noted - setOf("wait", "in sight"))

        compose.onNodeWithContentDescription("Note").performTextInput("ught")
        model.closeNote()
        waitUntil { model.uiState.value.note == null }
        assertEquals("An unfinished thought" to "go on", activity.get().bookmarks.stored[2]?.note to playback.noted.last())
    }
}

class ReaderActivity : ComponentActivity() {
    private val stays by lazy { ViewModelProvider(this, viewModelFactory { initializer { Stays() } })[Stays::class] }
    internal val playback get() = stays.playback
    internal val bookmarks get() = stays.bookmarks
    val model get() = stays.model

    private class Stays : ViewModel() {
        private val scope = CoroutineScope(Dispatchers.Main)
        private val settings = FakeSettings()
        val playback = BooksPlayback(scope, settings)
        val bookmarks = FakeBookmarks()
        private val book = inventedDocument()
        val model = ReaderViewModel(
            book.id, FakeLibrary(book), playback, settings, FakeVoices(), NoSamples, FakeVoice(), FakeModels(), RecordingNavigation(),
            PreparePresenter(book.id, FakePrepares(), FakeModels(), FakeHelper()) { 0L }, AudiobookSourcePresenter(book.id, FakeAudiobooks(), playback, settings),
            FakeHelper(), bookmarks, FakeSearch(), FakePages(), UnsavedNotes(bookmarks, FakeNotesFile(), scope, Dispatchers.Main) {}, scope, MutableStateFlow(null),
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val state by model.uiState.collectAsState()
            LectriceTheme(Paper.Light) { ReaderScreen(state, model, onBack = {}, listenOverLockScreen = false, onOnlyListening = {}, exportPage = {}) }
        }
    }
}
