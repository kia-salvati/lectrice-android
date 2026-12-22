package app.lectrice.core.data

import android.content.ContextWrapper
import app.lectrice.core.model.AppSettings
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.BookListening
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.ModelInstallState
import app.lectrice.core.model.SettingsStore
import app.lectrice.core.model.VoiceState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What the library banner is told about a model download. */
@OptIn(ExperimentalCoroutinesApi::class)
class EngineHostDownloadTest {
    @get:Rule val folder = TemporaryFolder()
    private val spec = ModelSpec.Fast
    private val total = spec.info.downloadBytes
    private val progress = MutableStateFlow<DownloadProgress?>(null)
    private val models by lazy { ModelStore(folder.root) }

    private fun TestScope.host(): EngineHost {
        val host = EngineHost(RustCore(ContextWrapper(null), debug = false), models, EngineFactory(models), NoSettings, backgroundScope) { null }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { host.followDownload(progress) }
        return host
    }

    private fun report(percent: Int, state: ModelInstallState = downloading()) {
        progress.value = DownloadProgress(spec, total * percent / 100 + 1, total, null, state, wifiOnly = false)
    }

    private fun downloading(paused: Boolean = false) = ModelInstallState.Downloading(0, total, paused, waitingForNetwork = false, waitingForWifi = false)

    private fun shown(percent: Int) = VoiceState.Downloading(percent, spec.info.title)

    @Test
    fun `the voice's state has the real percentage from the first report to the installation`() = runTest {
        val host = host()
        assertEquals(VoiceState.NotInstalled, host.state.value)
        for (percent in listOf(38, 39, 70)) {
            report(percent)
            assertEquals(shown(percent), host.state.value)
        }
        report(70, downloading(paused = true))
        assertEquals(shown(70), host.state.value)
        report(99, ModelInstallState.Installing)
        assertEquals(shown(99), host.state.value)

        models.dir(spec).mkdirs()
        models.markInstalled(spec)
        report(99, ModelInstallState.Installed)
        assertEquals(VoiceState.Installed, host.state.value)
    }

    @Test
    fun `a failed or cancelled download is no longer shown`() = runTest {
        val host = host()
        report(38)
        report(38, ModelInstallState.Failed(ErrorName.ModelDownloadFailed))
        assertEquals(VoiceState.NotInstalled, host.state.value)
        report(40)
        progress.value = null
        assertEquals(VoiceState.NotInstalled, host.state.value)
    }

    @Test
    fun `the download of another model says nothing about the installed voice`() = runTest {
        models.dir(ModelSpec.Full).mkdirs()
        models.markInstalled(ModelSpec.Full)
        val host = host()
        report(38)
        assertEquals(VoiceState.Installed, host.state.value)
    }

    private object NoSettings : SettingsStore {
        override val settings = MutableStateFlow(AppSettings())
        override fun update(change: (AppSettings) -> AppSettings) = Unit
        override fun bookListening(documentId: String) = error("not used")
        override fun setBookListening(documentId: String, listening: BookListening) = Unit
        override fun audioSource(documentId: String) = AudioSource.Generated
        override fun setAudioSource(documentId: String, source: AudioSource) = Unit
        override fun isSlowTipShown(documentId: String) = true
        override fun setSlowTipShown(documentId: String) = Unit
        override fun forgetBook(documentId: String) = Unit
    }
}
