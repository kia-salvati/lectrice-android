package app.lectrice.feature.settings

import app.lectrice.core.model.AppSettings
import app.lectrice.core.model.DownloadInfo
import app.lectrice.core.model.DownloadNetwork
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.ModelImport
import app.lectrice.core.model.ModelInstallState
import app.lectrice.core.model.ModelStatus
import app.lectrice.core.model.SettingsStore
import app.lectrice.core.model.SpeechPace
import app.lectrice.core.model.VoiceModelInfo
import app.lectrice.core.model.VoiceModelRepository
import app.lectrice.core.model.VoiceSamplePlayer
import app.lectrice.core.model.VoiceSampleState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.lang.reflect.Proxy

@OptIn(ExperimentalCoroutinesApi::class)
class ModelImportTest {
    private val dispatcher = StandardTestDispatcher()
    private val models = FakeModels()
    private val navigation = RecordingNavigation()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.viewModel(): ModelSetupViewModel {
        val settings = object : SettingsStore by unused() {
            override val settings = MutableStateFlow(AppSettings())
            override fun update(change: (AppSettings) -> AppSettings) {
                settings.value = change(settings.value)
            }
        }
        val samples = object : VoiceSamplePlayer {
            override val state = MutableStateFlow(VoiceSampleState())
            override fun play(voiceId: String) = Unit
            override fun stop() = Unit
        }
        return ModelSetupViewModel(models, settings, samples, navigation).also { advanceUntilIdle() }
    }

    @Test
    fun `an imported model makes the voice ready, until a download starts`() = runTest(dispatcher) {
        val model = viewModel()

        model.importPicked("content://files/model")
        assertTrue(model.uiState.value.importing)
        assertFalse(model.uiState.value.canImport)
        models.answer.complete(ModelImport(MODEL, alreadyInstalled = false))
        advanceUntilIdle()

        assertEquals(listOf("imported"), navigation.calls)
        assertTrue(model.uiState.value.ready && model.uiState.value.canImport)

        models.download.value = download(ModelInstallState.Downloading(1, 10, paused = false, waitingForNetwork = false, waitingForWifi = false))
        model.download(MODEL.id)
        advanceUntilIdle()
        assertFalse(model.uiState.value.ready)
    }

    @Test
    fun `cards, a download, an import and the ready screen name the model`() = runTest(dispatcher) {
        val model = viewModel()
        assertEquals("Test Model v1 · our build", model.uiState.value.cards.single().buildLine)

        models.download.value = download(ModelInstallState.Downloading(1, 10, paused = true, waitingForNetwork = false, waitingForWifi = false))
        advanceUntilIdle()
        assertEquals("Fast · Test Model v1", model.uiState.value.download?.modelTitle)

        model.importPicked("content://files/model")
        advanceUntilIdle()
        assertEquals("not recognised yet", null, model.uiState.value.importingModel)
        models.recognized.complete(MODEL)
        assertEquals("Fast · Test Model v1", model.uiState.value.importingModel)
        models.answer.complete(ModelImport(MODEL, alreadyInstalled = false))
        advanceUntilIdle()
        assertEquals("Fast · Test Model v1", model.uiState.value.readyModel)
    }

    @Test
    fun `a refused file is explained and can be tried again`() = runTest(dispatcher) {
        val model = viewModel()

        model.importPicked("content://files/model")
        models.answer.completeExceptionally(LectriceError(ErrorName.ModelChecksumMismatch))
        advanceUntilIdle()

        assertEquals(SetupDialog.ImportFailed(ErrorName.ModelChecksumMismatch, null), model.uiState.value.dialog)
        assertFalse(model.uiState.value.ready)
        assertTrue(model.uiState.value.canImport)
        assertEquals(emptyList<String>(), navigation.calls)
    }

    @Test
    fun `a model that is already installed is named and nothing moves on`() = runTest(dispatcher) {
        val model = viewModel()

        model.importPicked("content://files/model")
        models.answer.complete(ModelImport(MODEL, alreadyInstalled = true))
        advanceUntilIdle()

        assertEquals(SetupDialog.AlreadyInstalled(MODEL.name, MODEL.modelName), model.uiState.value.dialog)
        assertFalse(model.uiState.value.ready)
        assertEquals(emptyList<String>(), navigation.calls)
    }

    @Test
    fun `a cancelled import stops at once and can be started again`() = runTest(dispatcher) {
        val model = viewModel()
        model.importPicked("content://files/model")
        advanceUntilIdle()

        model.cancelImport()
        advanceUntilIdle()

        assertTrue(models.cancelled)
        assertTrue(model.uiState.value.canImport)
        assertEquals(null, model.uiState.value.dialog)
        assertEquals(emptyList<String>(), navigation.calls)
    }

    /** The player's tip about a slow phone begins right above this number. */
    @Test
    fun `a card promises 1x only when the player has nothing to say about it`() = runTest(dispatcher) {
        for ((rtf, keepsUp) in listOf(0.95f to true, 0.97f to false, 1.27f to false)) {
            models.rtf = rtf
            assertEquals("$rtf", keepsUp, viewModel().uiState.value.cards.single().speedNote.startsWith("Fast enough"))
            assertEquals("$rtf", keepsUp, SpeechPace.keepsUp(rtf))
        }
    }

    /** A restart of the app leaves a card of its own for each model with a part file, whatever the one shown download is. */
    @Test
    fun `resume and cancel mean the model of their card`() = runTest(dispatcher) {
        val model = viewModel()
        for (shown in listOf(null, download(ModelInstallState.Downloading(1, 10, paused = false, waitingForNetwork = false, waitingForWifi = false)))) {
            models.download.value = shown
            advanceUntilIdle()
            models.asked.clear()
            model.resume("small")
            model.cancel("small")
            assertEquals(listOf("resume small", "cancel small"), models.asked)
        }
    }

    @Test
    fun `going on asks about mobile data when nobody did, and stays on its page`() = runTest(dispatcher) {
        val waiting = ModelInstallState.Downloading(4, 10, paused = true, waitingForNetwork = false, waitingForWifi = false)
        models.statuses.value = listOf(ModelStatus(MODEL, waiting, inUse = false))
        models.asks = true
        val model = viewModel()
        advanceUntilIdle()

        model.resume(MODEL.id)
        assertEquals(SetupDialog.MobileData(MODEL.id, MODEL.title, bytes = 6, resumes = true), model.uiState.value.dialog)
        assertEquals(emptyList<String>(), models.asked)

        model.confirmMobileData(DownloadNetwork.WifiOnly)
        assertEquals(listOf("start fast WifiOnly"), models.asked)
        assertEquals(emptyList<String>(), navigation.calls)
    }

    @Test
    fun `each card says how far its own download is`() = runTest(dispatcher) {
        val waiting = ModelInstallState.Downloading(25_000_000, 100_000_000, paused = true, waitingForNetwork = false, waitingForWifi = false)
        models.statuses.value = listOf(ModelStatus(MODEL, ModelInstallState.NotInstalled, inUse = false), ModelStatus(MODEL.copy(id = "small"), waiting, inUse = false))
        assertEquals(listOf(null, "25 MB of 100 MB · 25 %"), viewModel().uiState.value.cards.map { it.progressLine })
    }

    @Test
    fun `importing waits only for a download that is running`() = runTest(dispatcher) {
        val model = viewModel()
        fun canImport(state: ModelInstallState): Boolean {
            models.download.value = download(state)
            advanceUntilIdle()
            return model.uiState.value.canImport
        }

        assertFalse(canImport(ModelInstallState.Downloading(1, 10, paused = false, waitingForNetwork = false, waitingForWifi = false)))
        assertFalse(canImport(ModelInstallState.Installing))
        assertTrue(canImport(ModelInstallState.Downloading(1, 10, paused = true, waitingForNetwork = false, waitingForWifi = false)))
        assertTrue(canImport(ModelInstallState.Failed(ErrorName.ModelDownloadFailed)))
        assertTrue(canImport(ModelInstallState.Installed))
    }
}

private val MODEL = VoiceModelInfo("fast", "engine", "Fast", "Test Model v1", "our build", "Invented model", 10, 20)

private fun download(state: ModelInstallState) = DownloadInfo(MODEL.id, 1, 10, null, state)

/** Every call fails: the fakes override only what the tests use. */
private inline fun <reified T : Any> unused(): T =
    T::class.java.cast(Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> error("not used: ${method.name}") })!!

private class FakeModels : VoiceModelRepository by unused() {
    val answer = CompletableDeferred<ModelImport>()
    override val statuses = MutableStateFlow(listOf(ModelStatus(MODEL, ModelInstallState.NotInstalled, inUse = false)))
    override val download = MutableStateFlow<DownloadInfo?>(null)
    val asked = mutableListOf<String>()
    var asks = false
    override fun needsNetworkChoice(modelId: String) = asks
    override fun startDownload(modelId: String, network: DownloadNetwork?) {
        asked += "start $modelId $network"
    }
    override fun resumeDownload(modelId: String) {
        asked += "resume $modelId"
    }
    override fun cancelDownload(modelId: String) {
        asked += "cancel $modelId"
    }
    var cancelled = false
    val recognized = CompletableDeferred<VoiceModelInfo>()
    override suspend fun importArchive(uri: String, onRecognized: (VoiceModelInfo) -> Unit): ModelImport = try {
        recognized.invokeOnCompletion { error -> if (error == null) onRecognized(recognized.getCompleted()) }
        answer.await()
    } catch (error: kotlinx.coroutines.CancellationException) {
        cancelled = true
        throw error
    }
    override suspend fun freeBytes() = 1_000L
    override fun spaceNeeded(modelId: String) = 0L
    var rtf = 0.5f
    override fun rtf(modelId: String) = rtf
    override fun isSlowPhone() = false
}

private class RecordingNavigation : ModelSetupNavigation {
    val calls = mutableListOf<String>()
    override fun toLibrary() = Unit
    override fun toDownload() {
        calls += "download"
    }
    override fun imported() {
        calls += "imported"
    }
    override fun pickPdf() = Unit
}
