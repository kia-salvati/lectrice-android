package app.lectrice.core.data

import app.lectrice.core.model.AppSettings
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import uniffi.lectrice_ffi.CoreErrorInfo
import uniffi.lectrice_ffi.EngineConfig
import uniffi.lectrice_ffi.EngineStatus
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

internal class FakeEngine : CoreEngine {
    var isLoaded = false
        private set

    @Volatile var whileLoading: () -> Unit = {}

    /** What was loaded or tried, in that order. */
    val loads = CopyOnWriteArrayList<ModelSpec>()

    /** They are there, and can't be loaded. */
    @Volatile var broken: Set<ModelSpec> = emptySet()

    override fun reload(config: EngineConfig): EngineStatus {
        val spec = checkNotNull(ModelSpec.byId(File((config as EngineConfig.Kokoro).modelDir).name))
        isLoaded = false
        loads += spec
        whileLoading()
        if (spec in broken) return EngineStatus.Failed(CoreErrorInfo("SpeechEngineUnavailable", code = 2002u, operational = true, message = ""))
        isLoaded = true
        return EngineStatus.Ready(spec.info.engineId, loadMs = 1uL)
    }

    var whileUnloading: () -> Unit = {}

    override fun unload() {
        whileUnloading()
        isLoaded = false
    }
}

/** Settings in which only a model is chosen. */
internal class ChosenModel : SettingsStore by NoSettings {
    override val settings = MutableStateFlow(AppSettings())

    override fun update(change: (AppSettings) -> AppSettings) = settings.update(change)

    fun choose(spec: ModelSpec) = update { it.copy(activeModelId = spec.info.id) }
}

internal object NoSettings : SettingsStore {
    override val settings = MutableStateFlow(AppSettings())
    override fun update(change: (AppSettings) -> AppSettings) = Unit
    override fun audioSource(documentId: String) = AudioSource.Generated
    override fun setAudioSource(documentId: String, source: AudioSource) = Unit
    override fun isSlowTipShown(documentId: String) = true
    override fun setSlowTipShown(documentId: String) = Unit
    override fun forgetBook(documentId: String) = Unit
}
