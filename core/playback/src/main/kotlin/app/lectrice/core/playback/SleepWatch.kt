package app.lectrice.core.playback

import app.lectrice.core.model.SleepRules
import app.lectrice.core.model.SleepTimer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the sleep timer needs of the player. */
interface SleepingPlayer {
    /** How long the current sentence and the pause after it still take, at its speed; null until its length is known. */
    val sentenceLeftMs: Long?

    /** The same up to its last word: less than nothing in the pause. */
    val wordsLeftMs: Long?

    /** Null at the end of the book. */
    val nextSentenceId: Int?

    /** Null when the chapter goes to the end of the book. */
    val chapterEndSentenceId: Int?
    var volume: Float
    var pausesAfterSentence: Boolean
}

/**
 * Stops playback after some time with sound or with the chapter, at the end of a sentence whose words fade out ([SleepRules]). It is
 * known as the last one while it plays, so that it can fade. Not thread-safe: [scope] is the player's thread.
 */
class SleepWatch(
    private val player: SleepingPlayer,
    private val scope: CoroutineScope,
    private val elapsedMs: () -> Long,
    private val onChange: (SleepTimer) -> Unit,
) {
    private var timer: SleepTimer = SleepTimer.Off

    /** On [elapsedMs]: up to when the sound is counted; null while nothing sounds. */
    private var countedTo: Long? = null

    /** The sentence that plays is the last one. It stays so until its end, also when the clocks differ by a moment. */
    private var isLast = false

    /** [isLast] was true, up to when something else was put in. The player can have stopped by then, and tells it a moment later. */
    private var wasLast = false
    private var ticker: Job? = null
    private var fade: Job? = null

    /** Picking the same minutes again starts them anew, also in the last sentence. */
    fun set(next: SleepTimer) {
        if (countedTo != null) countedTo = elapsedMs()
        timer = next
        onChange(next)
        isLast = false
        wasLast = false
        decide()
        watch()
    }

    fun onSound(isSounding: Boolean) {
        count()
        countedTo = if (isSounding) elapsedMs() else null
        look()
        watch()
    }

    /** Another sentence plays, or this one ends sooner or later than it was thought to: another speed, another next sentence. */
    fun decide() {
        wasLast = wasLast || isLast
        isLast = false
        endFade()
        look()
    }

    /** The length of the sentence is known, or time went by. */
    fun look() {
        count()
        if (!isLast) isLast = SleepRules.stopsAfterSentence(timer, player.sentenceLeftMs ?: 0, player.nextSentenceId, player.chapterEndSentenceId)
        player.pausesAfterSentence = isLast
        if (isLast && countedTo != null) startFade() else endFade()
    }

    /** The player paused at the end of a sentence. True: it was this timer, which is off now. False: another one was chosen just then. */
    fun hasStopped(): Boolean {
        if (!isLast && !wasLast) return false
        set(SleepTimer.Off)
        return true
    }

    private fun count() {
        val since = countedTo ?: return
        val now = elapsedMs()
        countedTo = now
        val running = timer as? SleepTimer.Minutes ?: return
        val left = running.copy(remainingMs = (running.remainingMs - (now - since)).coerceAtLeast(0))
        if (left == running) return
        timer = left
        onChange(left)
    }

    private fun watch() {
        ticker?.cancel()
        if (countedTo == null || timer !is SleepTimer.Minutes) return
        ticker = scope.launch {
            while (true) {
                delay(TICK_MS)
                look()
            }
        }
    }

    private fun startFade() {
        if (fade != null) return
        fade = scope.launch {
            var spanMs: Long? = null
            while (true) {
                player.wordsLeftMs?.let { leftMs ->
                    val span = spanMs ?: minOf(SleepRules.FADE_MS, leftMs).also { spanMs = it }
                    player.volume = SleepRules.fadeVolume(leftMs, span)
                }
                delay(FADE_TICK_MS)
            }
        }
    }

    private fun endFade() {
        val running = fade ?: return
        running.cancel()
        fade = null
        player.volume = 1f
    }

    private companion object {
        const val TICK_MS = 1_000L
        const val FADE_TICK_MS = 100L
    }
}
