package app.lectrice.core.model

import kotlinx.coroutines.flow.StateFlow

enum class ThemeSetting { System, Light, Dark, Black }

/** Reader text sizes (file 04 §3.8): paragraph sp; line height × 1.68; headings scale by the same factor. */
enum class TextSize(val paragraphSp: Int) {
    S(15), M(17), L(19), XL(22), XXL(26);

    /** Relative to the default L, for headings and other reader text. */
    val scale: Float get() = paragraphSp / L.paragraphSp.toFloat()

    companion object {
        val DEFAULT = L

        fun nearest(sp: Int): TextSize = entries.minBy { kotlin.math.abs(it.paragraphSp - sp) }
    }
}

/** Read-ahead choices in listening-minutes (file 08). */
enum class ReadAheadMinutes(val minutes: Int) {
    Five(5), Ten(10), Twenty(20);

    companion object {
        val DEFAULT = Ten

        fun fromMinutes(minutes: Int): ReadAheadMinutes = entries.firstOrNull { it.minutes == minutes } ?: DEFAULT
    }
}

/** What playback reads besides the text: code, tables and captions instead of their cue, and footnotes. */
data class ReadAloud(val skippedBlocks: Boolean = false, val footnotes: Boolean = false)

/** The computer's own switches from a backup; null: none has told. */
data class ComputerSettings(val stayAwake: Boolean? = null, val letterKeys: Boolean? = null)

data class AppSettings(
    val theme: ThemeSetting = ThemeSetting.System,
    val textSize: TextSize = TextSize.DEFAULT,
    /**
     * The voice the user picked last, in the reader or in Settings: every book is read in it. Kept also while the model
     * in use lacks it ([Voices.usable]).
     */
    val voiceId: String = Voices.DEFAULT_VOICE_ID,
    /** The speed the user set last, in the reader or in Settings: every book is read at it. */
    val speed: PlaybackSpeed = PlaybackSpeed.DEFAULT,
    val readAloud: ReadAloud = ReadAloud(),
    /** After a pause of 5 minutes or more, Play starts a sentence earlier. */
    val stepBack: Boolean = true,
    val readAhead: ReadAheadMinutes = ReadAheadMinutes.DEFAULT,
    val sentenceOnLockScreen: Boolean = true,
    val listenOverLockScreen: Boolean = false,
    /** The model the user listens with (file 01); null before the first run picked one. */
    val activeModelId: String? = null,
    /** Speech threads; null = the phone-class default. */
    val threadsOverride: Int? = null,
    val firstRunDone: Boolean = false,
    /** For media resumption after process death (file 09 §3.9). */
    val lastPlayedDocumentId: String? = null,
    val pillHintSeen: Boolean = false,
    val listenHintSeen: Boolean = false,
    /** The notification permission was asked once (file 17 §3.2); never again. */
    val notificationAsked: Boolean = false,
    /** Of no use on the phone. They go on into its own backups, so a computer finds them there again. */
    val ofComputer: ComputerSettings = ComputerSettings(),
)

interface SettingsStore {
    val settings: StateFlow<AppSettings>

    fun update(change: (AppSettings) -> AppSettings)

    /** Where the book's audio comes from (file 23); [AudioSource.Generated] until the user picks the audiobook. */
    fun audioSource(documentId: String): AudioSource

    fun setAudioSource(documentId: String, source: AudioSource)

    fun isSlowTipShown(documentId: String): Boolean

    fun setSlowTipShown(documentId: String)

    /** Forgets everything stored for a removed book. */
    fun forgetBook(documentId: String)
}
