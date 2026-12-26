package app.lectrice.core.data

import app.lectrice.core.model.AppSettings
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import uniffi.lectrice_ffi.EngineConfig
import uniffi.lectrice_ffi.EngineStatus

internal class FakeEngine : CoreEngine {
    var isLoaded = false
        private set

    @Volatile var whileLoading: () -> Unit = {}

    @Volatile var loads = 0
        private set

    override fun reload(config: EngineConfig): EngineStatus {
        loads++
        whileLoading()
        isLoaded = true
        return EngineStatus.Ready("fake", loadMs = 1uL)
    }

    override fun unload() {
        isLoaded = false
    }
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
