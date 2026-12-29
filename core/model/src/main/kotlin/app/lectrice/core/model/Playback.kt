package app.lectrice.core.model

import kotlinx.coroutines.flow.SharedFlow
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

/** Why the voice has stopped by itself ([PlaybackStatus.VoiceFailed]). Told until the reading goes on. */
enum class VoiceStop {
    /** No voice works. */
    NoVoice,

    /** Three sentences in a row couldn't be read. */
    SentencesFailed,

    /** The phone's sound output doesn't work. */
    NoSound,
}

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
    /** As chosen, also while the book plays from its audiobook, which has the pauses it was made with. */
    val pauses: PauseStyle = PauseStyle.DEFAULT,
    val sleep: SleepTimer = SleepTimer.Off,
    /** Estimated 1× audio already made after the current sentence (core C25). */
    val readyAheadMs: Long = 0,
    val error: ErrorName? = null,
    val voiceStop: VoiceStop? = null,
    /** Sustained real-time factor of the loaded engine (median of the last 50 sentences); null until measured. */
    val rtf: Float? = null,
    /** File 23: where this book's audio comes from. */
    val source: AudioSource = AudioSource.Generated,
    /** Of the audiobook that it plays from, else null. */
    val fileTimes: FileTimes? = null,
    /** The book is set to its audiobook but the file can't be read. */
    val audiobookMissing: Boolean = false,
    /** The way back after a jump. */
    val jumps: JumpHistory = JumpHistory(),
    /** A phone call has the sound for now. [status] says what goes on by itself after it. */
    val isInterrupted: Boolean = false,
    val title: String? = null,
    /** The printed label of the current sentence's page ("265", "xiii"). */
    val pageLabel: String? = null,
    /** It was begun to be played since the app started, or it is the one that was played last before that ([PlaybackController.bringBack]). */
    val wasPlayed: Boolean = false,
    /** For a note that is written, or a voice sample. It goes on by itself after that. */
    val isWaiting: Boolean = false,
    /** What will be here in a moment, also while its text is still loaded. */
    val onItsWay: OnItsWay? = null,
) {
    val isPlaying: Boolean get() = status == PlaybackStatus.Playing || status == PlaybackStatus.Preparing || status == PlaybackStatus.CatchingUp

    val pace: ListeningPace get() = ListeningPace(speed, pauses, fileTimes)

    /** It plays, or goes on by itself: nobody who only looks at another book ends that ([HeardBookRules]). */
    val isListenedTo: Boolean get() = isPlaying || isWaiting

    /** The book whose removal stops a voice. Not one that waits for its way back: the voice that is heard is another book's. */
    val listenedToId: String? get() = documentId.takeIf { isListenedTo }

    /** Nobody listens, or the voice is well ahead: the phone can read another book's text now without a gap in the reading. */
    val hasTimeToSpare: Boolean
        get() = when {
            onItsWay != null -> false
            !isListenedTo -> true
            else -> status == PlaybackStatus.Playing && (source == AudioSource.Audiobook || readyAheadMs / speed.rate >= WELL_AHEAD_MS)
        }

    private companion object {
        /** Reading a thick book takes a slow phone some tenths of a second. */
        const val WELL_AHEAD_MS = 60_000
    }
}

/**
 * A book on its way into the player. Not [plays]: it comes only if nobody listens to another one by then. [isBroughtBack]: it is the one that was
 * played before the app's process was ended ([PlaybackController.bringBack]).
 */
data class OnItsWay(val documentId: String, val plays: Boolean, val isBroughtBack: Boolean = false)

/** The book that had to give way to the heard one. [pageLabel]: of the page it waits at. */
data class BookThatWaits(val documentId: String, val title: String, val pageLabel: String)

/** What happened to the reading by itself, for a word about it on any screen. */
sealed interface PlaybackNotice {
    /** Its audio failed twice. */
    data object SentenceLeftOut : PlaybackNotice

    /** The sleep timer waited for the end of a chapter; the book that is heard now has none, so it is off. */
    data object NoChapters : PlaybackNotice

    /** Somebody wanted to listen to this book, and the one before is still there. */
    data class NotOpened(val title: String) : PlaybackNotice

    /** The voice model [wanted] was chosen and can't be loaded, so [used], the one before, is used again. [lowMemory]: the phone had no room for it. */
    data class ModelNotLoaded(val wanted: String, val used: String, val lowMemory: Boolean) : PlaybackNotice
}

/** What the UI may ask of playback. The Media3 adapter (M3) and the fake (M2) implement it. */
interface PlaybackController {
    val state: StateFlow<PlaybackState>

    /** There is a way back to it until it is taken or forgotten. */
    val waiting: StateFlow<BookThatWaits?>

    val notices: SharedFlow<PlaybackNotice>

    /**
     * A book is opened. True: it is the heard one now, paused at its place. False: somebody listens to another one, so this one is only shown, and
     * its text isn't asked for. [document] is the caller's own loading of it. A caller who is cancelled takes the wish back.
     */
    suspend fun look(documentId: String, document: suspend () -> Document): Boolean

    /**
     * The book takes over and plays, from [sentenceId] or its own place; the heard one just plays. The one before reads on until this one is
     * ready, and is kept in [waiting]. The wish outlives the caller, unless [document] ends with it.
     */
    fun listenTo(documentId: String, sentenceId: Int? = null, document: suspend () -> Document)

    /** The book of [waiting] is heard again at its place, and plays if it did when it gave way. */
    fun goBackToWaiting()

    fun forgetWaiting()

    /** The app's window is gone for good. A book that is still on its way doesn't come any more, unless somebody listens. */
    fun closed()

    /** The app was swiped out of the list of open apps. A book that is read, also during a call, goes on; everything else about the reading ends. */
    fun swipedAway()

    /**
     * After the app's process was ended: the book that was played last is the heard one again, paused at its place. A book that is there or on its
     * way goes first. False: no book is heard.
     */
    suspend fun bringBack(): Boolean

    /** The book is about to be removed: it isn't heard, doesn't wait and isn't on its way any more. Returns when its place is written. */
    suspend fun stopFor(documentId: String)

    /** The book's text may have been made anew, so its sentences may have other numbers. The reading goes on in the new one. Returns when it is there. */
    suspend fun readAgain(documentId: String)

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

    fun setSleepTimer(timer: SleepTimer)

    /** File 23: the book plays from its audiobook file or from speech made on the phone. If it isn't heard now, that counts as soon as it is. */
    fun setAudioSource(documentId: String, source: AudioSource)

    /** The book has another name now: the lock screen and the notification show it at once. Nothing for a book that isn't open. */
    fun retitle(documentId: String, title: String)
}
