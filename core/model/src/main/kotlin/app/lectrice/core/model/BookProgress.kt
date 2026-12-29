package app.lectrice.core.model

import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Where a book stands. The rows and the card of the library and the reader all ask here, so that they say the same of a book. What is left of it
 * to hear comes from [ReadingProgress.secondsLeft], or from [PlaybackOrder.secondsLeft] where the text is at hand.
 */
sealed interface BookProgress {
    /** 0 to 100, for a bar. */
    val percent: Int

    /** Nobody has begun it. */
    data object New : BookProgress {
        override val percent get() = 0
    }

    data class Started(override val percent: Int) : BookProgress

    data object Finished : BookProgress {
        override val percent get() = Progress.ALL_PERCENT
    }

    companion object {
        /**
         * By the saved place. [lastRead]: the last sentence that is read aloud with the settings of now; where it is known it alone counts. The core
         * goes by what the place tells of those settings: whoever finished a book without its footnotes has them before him once they are read aloud.
         * A book that nobody has counted yet is finished at 100 percent.
         */
        fun of(book: DocumentSummary, lastRead: Int? = null): BookProgress =
            at(book.lastSentenceId, book.sentenceCount, isFinished = if (lastRead != null) isFinishedAt(book.lastSentenceId, lastRead) else book.reading?.isFinished)

        /** The place is the last sentence that is read, or behind it (a caption, a listing or a note that isn't read any more). */
        internal fun isFinishedAt(place: Int?, lastRead: Int): Boolean = place != null && place >= lastRead

        /**
         * Of the heard book: where the player is, which the saved place follows. [isLast]: nothing that is read comes after its sentence. While
         * that one is read the book isn't finished yet; paused there it is, as the core says of the same place once it is saved. Null: nobody knows,
         * and the player's word counts. Else it doesn't: an audiobook can end before the book does.
         */
        fun of(playing: PlaybackState, sentenceCount: Int, isLast: Boolean?): BookProgress =
            at(playing.currentSentenceId, sentenceCount, isFinished = !playing.isPlaying && (isLast ?: (playing.status == PlaybackStatus.Finished)))

        private fun at(sentenceId: Int?, sentenceCount: Int, isFinished: Boolean?): BookProgress {
            val percent = Progress.percentRead(sentenceId, sentenceCount) ?: return New
            return if (isFinished ?: (percent == Progress.ALL_PERCENT)) Finished else Started(percent)
        }
    }
}

/**
 * How long there is to listen, for a list of books: over an hour in steps of five minutes, as nobody plans by the minute there. [spoken]: the same
 * in whole words, for TalkBack.
 */
data class RoughTime(val shown: String, val spoken: String) {
    companion object {
        private const val SECONDS_PER_MINUTE = 60
        private const val MINUTES_PER_HOUR = 60
        private const val STEP_MINUTES = 5

        /** "3 h 55 min left", "under a minute left"; "about 6 h" for a whole book. Null: not known, or nothing to hear. */
        fun of(progress: BookProgress, seconds: Double?): RoughTime? {
            if (progress == BookProgress.Finished || seconds == null || seconds <= 0) return null
            val minutes = roughMinutes(seconds)
            val isNew = progress == BookProgress.New
            return when {
                minutes <= 1 -> if (isNew) RoughTime("under a minute", "under a minute long") else RoughTime("under a minute left", "under a minute left")
                isNew -> RoughTime("about ${short(minutes)}", "about ${inWords(minutes)} long")
                else -> RoughTime("${short(minutes)} left", "${inWords(minutes)} left")
            }
        }

        private fun roughMinutes(seconds: Double): Int {
            val exact = ceil(seconds / SECONDS_PER_MINUTE).toInt()
            return if (exact < MINUTES_PER_HOUR) exact else (exact / STEP_MINUTES.toDouble()).roundToInt() * STEP_MINUTES
        }

        private fun short(minutes: Int): String = parts(minutes, { "$it h" }, { "$it min" })

        private fun inWords(minutes: Int): String = parts(minutes, { if (it == 1) "1 hour" else "$it hours" }, { "$it minutes" })

        private fun parts(minutes: Int, hour: (Int) -> String, minute: (Int) -> String): String =
            listOfNotNull((minutes / MINUTES_PER_HOUR).takeIf { it > 0 }?.let(hour), (minutes % MINUTES_PER_HOUR).takeIf { it > 0 }?.let(minute)).joinToString(" ")
    }
}
