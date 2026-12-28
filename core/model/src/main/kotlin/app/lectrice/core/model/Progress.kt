package app.lectrice.core.model

import kotlin.math.ceil
import kotlin.math.floor

/** Ports of `frontend/src/utils/progress.ts` and `time.ts` (README §4.7). */
object Progress {
    private const val SECONDS_PER_MINUTE = 60
    private const val MINUTES_PER_HOUR = 60
    internal const val ALL_PERCENT = 100

    /** Share read, 0–100, from a sentence id; null if never started. 100 only at the last sentence. */
    fun percentRead(sentenceId: Int?, sentenceCount: Int): Int? {
        if (sentenceId == null || sentenceCount <= 0) return null
        val read = sentenceId + 1
        return if (read >= sentenceCount) ALL_PERCENT else minOf(ALL_PERCENT - 1, Math.round(read.toDouble() / sentenceCount * ALL_PERCENT).toInt())
    }

    /** Share of a download that is on the phone, 0–100: one number for the screen, the banner and the notification. */
    fun percentDone(doneBytes: Long, totalBytes: Long): Int = if (totalBytes > 0) (doneBytes * ALL_PERCENT / totalBytes).toInt() else 0

    /** A finished book in the library: read to 100 % (rows know only the summary; the card also asks the playback order). */
    fun isFinished(percent: Int?): Boolean = percent == ALL_PERCENT

    /** "under a minute left", "12 min left", "4 h 5 min left". */
    fun formatTimeLeft(seconds: Double): String {
        val minutes = ceil(seconds / SECONDS_PER_MINUTE).toInt()
        if (minutes <= 1) return "under a minute left"
        if (minutes < MINUTES_PER_HOUR) return "$minutes min left"
        return "${minutes / MINUTES_PER_HOUR} h ${minutes % MINUTES_PER_HOUR} min left"
    }

    /** "about 8 h 10 min", "about 9 min" (export estimates). */
    fun formatDuration(seconds: Double): String {
        val minutes = ceil(seconds / SECONDS_PER_MINUTE).toInt().coerceAtLeast(1)
        if (minutes < MINUTES_PER_HOUR) return "$minutes min"
        val rest = minutes % MINUTES_PER_HOUR
        return if (rest == 0) "${minutes / MINUTES_PER_HOUR} h" else "${minutes / MINUTES_PER_HOUR} h $rest min"
    }

    private val UNITS = listOf("year" to 31_536_000L, "month" to 2_592_000L, "week" to 604_800L, "day" to 86_400L, "hour" to 3_600L, "minute" to 60L)

    /** "just now", "2 hours ago", "yesterday", "last week" (Intl's `numeric: 'auto'` wording). */
    fun formatRelativeTime(epochSeconds: Long, nowEpochSeconds: Long): String {
        val elapsed = nowEpochSeconds - epochSeconds
        for ((unit, size) in UNITS) {
            if (elapsed >= size) {
                val count = floor(elapsed.toDouble() / size).toLong()
                return when {
                    count == 1L && unit == "day" -> "yesterday"
                    count == 1L && unit in setOf("week", "month", "year") -> "last $unit"
                    count == 1L -> "1 $unit ago"
                    else -> "$count ${unit}s ago"
                }
            }
        }
        return "just now"
    }
}
