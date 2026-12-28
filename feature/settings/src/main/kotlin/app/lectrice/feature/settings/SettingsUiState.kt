package app.lectrice.feature.settings

import app.lectrice.core.model.AppSettings
import app.lectrice.core.model.PageLookActions
import app.lectrice.core.model.PauseStyle
import app.lectrice.core.model.PlaybackSpeed
import app.lectrice.core.model.ReadAheadMinutes
import app.lectrice.core.model.Voice
import app.lectrice.core.model.VoiceModelInfo
import app.lectrice.core.model.VoiceSampleState

/** T1 (file 11 §3.1). */
data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val voices: List<Voice> = emptyList(),
    /** "Heart · US · female" */
    val defaultVoiceSummary: String = "",
    /** "Full quality · 370 MB · in use", or "Not installed". */
    val modelSummary: String = "",
    val activeModel: VoiceModelInfo? = null,
    /** "1.2 GB used · 23.4 GB free"; null while loading ("…"). */
    val storageSummary: String? = null,
    /** "Version 0.2.0 · core 0.5.0" */
    val versionLine: String = "",
    val voiceSample: VoiceSampleState = VoiceSampleState(),
    /** File 24 §11.1: "Off" / "Sam's laptop · connected" / "Sam's laptop · not reachable". */
    val helperSummary: String = "Off",
)

interface SettingsActions : PageLookActions {
    fun setDefaultVoice(voiceId: String)
    fun playVoiceSample(voiceId: String)
    fun stopVoiceSample()
    fun setSpeed(speed: PlaybackSpeed)
    fun setPauses(pauses: PauseStyle)
    /** In the voice that reads. Pressed again while it is made or heard, it ends. */
    fun togglePausesSample(pauses: PauseStyle)
    fun setStepBack(on: Boolean)
    fun setReadSkipped(readSkipped: Boolean)
    fun setReadFootnotes(readFootnotes: Boolean)
    fun openWords()
    fun setReadAhead(minutes: ReadAheadMinutes)
    fun setSentenceOnLockScreen(on: Boolean)
    fun setListenOverLockScreen(on: Boolean)
    fun openModelPage()
    fun openStorage()
    fun openBatterySettings()
    fun openLicenses()
    fun openSourceCode()
    fun copyVersion()
    fun openComputerHelper()
}
