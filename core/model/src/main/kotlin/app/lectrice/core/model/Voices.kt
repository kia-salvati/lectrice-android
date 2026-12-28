package app.lectrice.core.model

import kotlinx.coroutines.flow.StateFlow

enum class VoiceLanguage { EnUs, EnGb }

enum class VoiceGender { Female, Male }

data class Voice(val id: String, val name: String, val language: VoiceLanguage, val gender: VoiceGender) {
    /** "Heart · US · female" */
    val summary: String
        get() = "$name · ${if (language == VoiceLanguage.EnUs) "US" else "UK"} · ${gender.name.lowercase()}"

    /** "American English · female" */
    val longSummary: String
        get() = "${if (language == VoiceLanguage.EnUs) "American" else "British"} English · ${gender.name.lowercase()}"
}

object Voices {
    const val DEFAULT_VOICE_ID = "af_heart"

    /**
     * [pickedId], or the default voice when the model in use (whose voices are [available]) doesn't have it. An empty
     * list says nothing.
     */
    fun usable(pickedId: String, available: List<Voice>): String =
        if (available.isEmpty() || available.any { it.id == pickedId }) pickedId else DEFAULT_VOICE_ID
}

/** Plays the fixed samples (file 16); the book's playback pauses meanwhile and resumes after. */
interface VoiceSamplePlayer {
    /** Which sample is being made or playing, for the row's spinner and equaliser (file 16). */
    val state: StateFlow<VoiceSampleState>

    /** One sentence, to hear the voice; with [pauses] a title and three sentences, to hear those. */
    fun play(voiceId: String, pauses: PauseStyle? = null)

    /** The place where it was asked for is left. Nothing when no sample is made or plays. */
    fun stop()
}

/** One row's sample: [Phase.Loading] while the clip is made (a spinner), [Phase.Playing] while it plays (an equaliser). */
data class VoiceSampleState(val voiceId: String? = null, val phase: Phase = Phase.Idle, val pauses: PauseStyle? = null) {
    enum class Phase { Idle, Loading, Playing }

    /** Of the voice's own sample. */
    fun phaseOf(voiceId: String): Phase = if (voiceId == this.voiceId && pauses == null) phase else Phase.Idle

    fun phaseOf(pauses: PauseStyle): Phase = if (pauses == this.pauses) phase else Phase.Idle
}
