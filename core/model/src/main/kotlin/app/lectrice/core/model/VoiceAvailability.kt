package app.lectrice.core.model

import kotlinx.coroutines.flow.StateFlow

/** Whether listening is possible (drives the L5 banner, the pill's "Voice not installed", R9). */
sealed interface VoiceState {
    data object NotInstalled : VoiceState

    /** [modelTitle]: "Fast · Kokoro 82M v1.0". */
    data class Downloading(val percent: Int, val modelTitle: String, val paused: Boolean) : VoiceState

    /** Installed; the engine loads on the first play. */
    data object Installed : VoiceState

    /** [lowMemory]: the phone hadn't enough free memory, so the engine wasn't loaded. */
    data class Failed(val lowMemory: Boolean = false) : VoiceState
}

interface VoiceAvailability {
    val state: StateFlow<VoiceState>

    /** "Try again" after a failed engine load. */
    fun retry()
}
