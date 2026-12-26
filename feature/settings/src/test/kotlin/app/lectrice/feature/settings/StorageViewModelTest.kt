package app.lectrice.feature.settings

import app.lectrice.core.model.AudioExport
import app.lectrice.core.model.ExportRepository
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.ModelStatus
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.RemovalController
import app.lectrice.core.model.VoiceModelRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.lang.reflect.Proxy

@OptIn(ExperimentalCoroutinesApi::class)
class StorageViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val player = MutableStateFlow(PlaybackState())
    private val playback = object : PlaybackController by unused() {
        override val state = player
    }

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `the question knows whose voice a removal stops`() = runTest(dispatcher) {
        val library = unused<LibraryRepository>()
        val exports = object : ExportRepository by unused() {
            override val exports = MutableStateFlow<List<AudioExport>>(emptyList())
        }
        val models = object : VoiceModelRepository by unused() {
            override val statuses = MutableStateFlow<List<ModelStatus>>(emptyList())
        }
        val removal = RemovalController(library, playback, unused(), backgroundScope)
        val model = StorageViewModel(library, exports, unused(), models, removal, playback, unused(), unused(), requestedBytes = null)
        val plays = PlaybackState(documentId = "a", status = PlaybackStatus.Playing, wasPlayed = true)
        val rests = plays.copy(status = PlaybackStatus.Paused)
        for ((state, listenedTo) in listOf(plays to "a", rests to null, rests.copy(isWaiting = true) to "a", plays.copy(documentId = "b") to "b", PlaybackState() to null)) {
            player.value = state
            advanceUntilIdle()
            assertEquals("$state", listenedTo, model.uiState.value.listenedToId)
        }
    }
}

/** Every call fails: the fakes override only what the test uses. */
private inline fun <reified T : Any> unused(): T =
    T::class.java.cast(Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> error("not used: ${method.name}") })!!
