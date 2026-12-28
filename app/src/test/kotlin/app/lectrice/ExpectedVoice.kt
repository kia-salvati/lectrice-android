package app.lectrice

import androidx.media3.common.Player
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.SleepTimer

/**
 * What somebody who listens expects, by what was pressed and by what happens of itself: a voice that stops needs a reason, and one that begins needs
 * somebody who wants it. It judges what the player tells. Main thread.
 */
internal class ExpectedVoice(private val hasChapters: (documentId: String) -> Boolean) {
    enum class Kind { Silence, Voice, Either }

    var kind = Kind.Silence
        private set
    var timer: SleepTimer = SleepTimer.Off
        private set

    /** The first thing that nobody could expect. */
    var fault: String? = null
        private set

    /** What was done, and how it changed what is expected. */
    val path = mutableListOf<String>()
    private var before = PlaybackState()

    /** The step that is just done may end the voice. */
    private var isSilenced = false

    /** The step that is just done ends what the reading waits for. */
    private var isWaitEnded = false

    /** Why the voice can be over by itself. Another book can be on its way, which is known a moment later ([look]). */
    private var over: String? = null
    private val leaving = mutableSetOf<String>()

    fun nextStep(name: String) {
        path += name
        isSilenced = false
        isWaitEnded = false
    }

    private fun expect(next: Kind, why: String) {
        if (kind != next) path += "($why: $next)"
        kind = next
    }

    /** Somebody wants to hear a book. */
    fun ask(how: () -> Unit) {
        expect(Kind.Voice, "asked for")
        how()
    }

    /** Somebody wants silence. */
    fun silence(how: () -> Unit) {
        isSilenced = true
        how()
        expect(Kind.Silence, "silenced")
    }

    /** Play or pause, whichever the button is. */
    fun toggle(state: PlaybackState, how: () -> Unit) = when {
        state.documentId == null -> either("no book is there", how)
        state.isPlaying -> silence(how)
        else -> ask(how)
    }

    /** Whether there is a voice after this depends on what was before, or on what can be read. */
    fun either(why: String, how: () -> Unit) {
        isSilenced = true
        expect(Kind.Either, why)
        how()
    }

    /** What the reading may have waited for is over: it goes on. */
    fun endWait(how: () -> Unit) {
        isWaitEnded = true
        how()
    }

    /** Its voice goes with it, which takes a moment. */
    fun remove(documentId: String, how: () -> Unit) {
        leaving += documentId
        how()
    }

    fun isLeaving(documentId: String?) = documentId in leaving

    /** All that was asked for is done. */
    fun rest() = leaving.clear()

    fun setTimer(next: SleepTimer, how: () -> Unit) {
        timer = next
        how()
    }

    /** Android has ended the process. */
    fun forgetAll() {
        expect(Kind.Silence, "the process has ended")
        timer = SleepTimer.Off
        before = PlaybackState()
        over = null
    }

    fun onState(now: PlaybackState) {
        val was = before
        before = now
        if (was.documentId != null && now.documentId == null) {
            over = "its book is removed"
            // With another book on its way that one would read all night.
            if (now.onItsWay?.plays != true) timer = SleepTimer.Off
        }
        // Whoever moves, or leaves the page with his note open, doesn't expect that the end of the note starts the reading.
        if (was.isWaiting && !now.isWaiting && !isWaitEnded) over = "nothing is waited for any more"
        if (timer == SleepTimer.EndOfChapter && now.documentId?.let(hasChapters) == false) timer = SleepTimer.Off
    }

    /** The player has said all that it had to say to the last step. */
    fun look() {
        val why = over ?: return
        over = null
        if (!before.isListenedTo && before.onItsWay?.plays != true) expect(Kind.Silence, why)
    }

    fun onPlays(plays: Boolean, reason: Int) {
        val now = before
        if (plays) {
            if (kind == Kind.Silence) blame("a voice that nobody has asked for")
            return
        }
        when {
            // The last sentence can also be one that is left out.
            reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM || (timer != SleepTimer.Off && now.sleep == SleepTimer.Off) -> {
                if (timer == SleepTimer.Off) blame("the voice stops for a timer that nobody has set")
                timer = SleepTimer.Off
                expect(Kind.Silence, "timer")
            }
            now.isOver -> over = "${now.status}"
            now.isWaiting || isLeaving(now.documentId) || isSilenced || kind == Kind.Either -> Unit
            else -> blame("the voice stops without a reason ($reason)")
        }
    }

    private fun blame(what: String) {
        if (fault == null) fault = "$what after ${path.takeLast(3)}"
    }

    companion object {
        /** Nothing is left to read, or nothing to read it with. */
        private val PlaybackState.isOver: Boolean
            get() = audiobookMissing || status in setOf(PlaybackStatus.Finished, PlaybackStatus.VoiceMissing, PlaybackStatus.VoiceFailed)

        /** Whether the voice is there, or can't be. */
        val PlaybackState.isHeardOrOver: Boolean get() = isListenedTo || documentId == null || isOver
    }
}
