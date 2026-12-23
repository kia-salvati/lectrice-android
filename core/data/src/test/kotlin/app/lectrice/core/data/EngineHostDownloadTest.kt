package app.lectrice.core.data

import android.content.ContextWrapper
import app.lectrice.core.model.AppSettings
import app.lectrice.core.model.AudioSource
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What the app is told about a voice that isn't there yet. */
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

    private fun shown(percent: Int, paused: Boolean = false) = VoiceState.Downloading(percent, spec.info.title, paused)

    @Test
    fun `the voice's state has the real percentage from the first report to the installation`() = runTest {
        val host = host()
        assertEquals(VoiceState.NotInstalled, host.state.value)
        for (percent in listOf(38, 39, 70)) {
            report(percent)
            assertEquals(shown(percent), host.state.value)
        }
        report(70, downloading(paused = true))
        assertEquals(shown(70, paused = true), host.state.value)
        report(99, ModelInstallState.Installing)
        assertEquals(shown(99), host.state.value)

        models.dir(spec).mkdirs()
        models.markInstalled(spec)
        report(99, ModelInstallState.Installed)
        assertEquals(VoiceState.Installed, host.state.value)
    }

    /** Each start of the app sets up the computer helper, and that makes the engine new. */
    @Test
    fun `a paused download is still shown when the engine is made new or something asks for the voice`() = runTest {
        val host = host()
        report(38, downloading(paused = true))
        host.modelChanged()
        assertEquals(shown(38, paused = true), host.state.value)
        assertEquals(null, host.ensureLoaded())
        assertEquals(shown(38, paused = true), host.state.value)

        progress.value = null
        host.modelChanged()
        assertEquals(VoiceState.NotInstalled, host.state.value)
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

    /** What keeps the work service from asking for a voice that isn't there every second. */
    @Test
    fun `no voice can be loaded until one is installed, and that is told`() = runTest {
        models.dir(spec).mkdirs()
        models.markInstalled(spec)
        val host = host()
        assertTrue(host.canLoad())

        models.delete(spec)
        assertEquals(null, host.ensureLoadedForExport())
        assertFalse(host.canLoad())
        assertEquals(VoiceState.NotInstalled, host.state.value)

        val before = host.voiceChanges.value
        models.dir(spec).mkdirs()
        models.markInstalled(spec)
        host.modelChanged()
        assertTrue(host.canLoad())
        assertEquals(before + 1, host.voiceChanges.value)
    }

    private object NoSettings : SettingsStore {
        override val settings = MutableStateFlow(AppSettings())
        override fun update(change: (AppSettings) -> AppSettings) = Unit
        override fun audioSource(documentId: String) = AudioSource.Generated
        override fun setAudioSource(documentId: String, source: AudioSource) = Unit
        override fun isSlowTipShown(documentId: String) = true
        override fun setSlowTipShown(documentId: String) = Unit
        override fun forgetBook(documentId: String) = Unit
    }
}
