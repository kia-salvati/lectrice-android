package app.lectrice.core.model

import kotlinx.coroutines.flow.StateFlow

/**
 * How fast a book is read: a whole percent on the grid from [MIN] to [MAX] in steps of 5, because 1.1 has no exact binary
 * number and adding 0.05 drifts. The web page has the same rule; the core's `shared-cases/speed-grid.json` holds both to it.
 */
@JvmInline
value class PlaybackSpeed private constructor(val percent: Int) : Comparable<PlaybackSpeed> {
    val rate: Float get() = percent / 100f

    /** "0.75", "1", "1.1" */
    val number: String get() = numberOf(percent)

    /** "0.75×", "1×", "1.1×" */
    val label: String get() = labelOf(percent)

    /** One step down; the slowest speed stays. */
    fun slower(): PlaybackSpeed = fromPercent(percent - STEP_PERCENT)

    /** One step up; the fastest speed stays. */
    fun faster(): PlaybackSpeed = fromPercent(percent + STEP_PERCENT)

    override fun compareTo(other: PlaybackSpeed): Int = percent.compareTo(other.percent)

    companion object {
        private const val STEP_PERCENT = 5
        val MIN = PlaybackSpeed(75)
        val MAX = PlaybackSpeed(200)
        val X1 = PlaybackSpeed(100)
        val DEFAULT = X1

        /** Every speed there is, slowest first. */
        val ALL: List<PlaybackSpeed> = (MIN.percent..MAX.percent step STEP_PERCENT).map(::PlaybackSpeed)

        /** The speeds that are one tap away. */
        val SHORTCUTS: List<PlaybackSpeed> = listOf(75, 100, 125, 150, 175, 200).map(::PlaybackSpeed)

        /** The nearest speed on the grid. */
        fun fromPercent(percent: Int): PlaybackSpeed =
            PlaybackSpeed((percent.coerceIn(MIN.percent, MAX.percent) + STEP_PERCENT / 2) / STEP_PERCENT * STEP_PERCENT)

        /** What an earlier start saved. A number that is no speed at all (0, negative) counts as nothing saved. */
        fun fromStored(percent: Int?): PlaybackSpeed = if (percent == null || percent <= 0) DEFAULT else fromPercent(percent)

        /** For any percent, also one off the grid: an audiobook file can be made at 0.5× or 3×. */
        fun labelOf(percent: Int): String = numberOf(percent) + "×"

        private fun numberOf(percent: Int): String = if (percent % 100 == 0) "${percent / 100}" else "${percent / 100.0}"
    }
}

/** File 05 §3.8. */
enum class PlaybackStatus { Idle, VoiceMissing, Paused, Preparing, Playing, CatchingUp, Finished, VoiceFailed }

/** The sleep timer (file 15). */
sealed interface SleepTimer {
    data object Off : SleepTimer

    /** Stops after [remainingMs] of playing (pausing doesn't count down). */
    data class Minutes(val totalMinutes: Int, val remainingMs: Long) : SleepTimer

    /** Stops before the next chapter's first sentence. */
    data object EndOfChapter : SleepTimer
}

data class PlaybackState(
    val documentId: String? = null,
    val currentSentenceId: Int? = null,
    val status: PlaybackStatus = PlaybackStatus.Idle,
    val speed: PlaybackSpeed = PlaybackSpeed.DEFAULT,
    val voiceId: String = Voices.DEFAULT_VOICE_ID,
    val readAloud: ReadAloud = ReadAloud(),
    val sleep: SleepTimer = SleepTimer.Off,
    /** Estimated 1× audio already made after the current sentence (core C25). */
    val readyAheadMs: Long = 0,
    val error: ErrorName? = null,
    /** Sustained real-time factor of the loaded engine (median of the last 50 sentences); null until measured. */
    val rtf: Float? = null,
    /** Counts sentences skipped after failing twice (file 09 §3.5); the reader shows a snackbar when it grows. */
    val skippedCount: Int = 0,
    /** File 23: where this book's audio comes from. */
    val source: AudioSource = AudioSource.Generated,
    /** The book is set to its audiobook but the file can't be read. */
    val audiobookMissing: Boolean = false,
    /** The way back after a jump. */
    val jumps: JumpHistory = JumpHistory(),
    /** A phone call has the sound for now. [status] says what goes on by itself after it. */
    val isInterrupted: Boolean = false,
) {
    val isPlaying: Boolean get() = status == PlaybackStatus.Playing || status == PlaybackStatus.Preparing || status == PlaybackStatus.CatchingUp
}

/** What the UI may ask of playback. The Media3 adapter (M3) and the fake (M2) implement it. */
interface PlaybackController {
    val state: StateFlow<PlaybackState>

    /** Makes [document] the current book at [sentenceId] (paused unless [play]). */
    fun open(document: Document, sentenceId: Int?, play: Boolean)

    fun play()

    fun pause()

    fun togglePlayPause() = if (state.value.isPlaying) pause() else play()

    fun next()

    fun previous()

    /** A note is being written: reading waits if it plays ([NotePause]). */
    fun waitForNote()

    /** The note is written: reading goes on if it had to wait, unless somebody pressed play or pause meanwhile or moved in the book. */
    fun goOnAfterNote()

    /** The app is out of sight with the note open: after more than a short look elsewhere, reading doesn't go on by itself any more. */
    fun noteOutOfSight()

    /** The app is seen again. */
    fun noteInSight()

    /** The book was left with the note open: reading doesn't go on by itself any more. */
    fun forgetNote()

    /** Moves to [sentenceId] (resolved to a playable one); play/pause is kept. A far jump can be taken back ([goBack]). */
    fun jumpTo(sentenceId: Int)

    /** To where the listening was before the last jumps ([JumpHistory.backTo]). There is no way back from there. */
    fun goBack()

    /** The speed for every book from now on. */
    fun setSpeed(speed: PlaybackSpeed)

    fun setVoice(voiceId: String)

    fun setReadAloud(readAloud: ReadAloud)

    fun setSleepTimer(timer: SleepTimer)

    /** File 23: the current book plays from its audiobook file or from speech made on the phone. */
    fun setAudioSource(source: AudioSource)

    /** The book has another name now: the lock screen and the notification show it at once. Nothing for a book that isn't open. */
    fun retitle(documentId: String, title: String)

    /** Stops and forgets the current book (remove from library). */
    fun stop()
}
