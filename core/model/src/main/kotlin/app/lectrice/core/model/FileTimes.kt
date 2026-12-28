package app.lectrice.core.model

import java.util.TreeMap

/** When each sentence of a book begins in the audiobook file that it plays from. With the pauses in it, whichever the file was made with. */
class FileTimes(timeline: AudiobookTimeline) {
    private val startMs = TreeMap<Int, Long>()
    private val endMs = timeline.sentences.maxOfOrNull { it.endMs } ?: 0
    private val fileSpeedPercent = timeline.fileSpeedPercent

    init {
        timeline.sentences.forEach { startMs[it.sentenceId] = it.startMs }
    }

    /** Listening seconds from the start of one sentence to the start of another one (null: the end of the file); 0 when that isn't after it. */
    fun secondsBetween(fromSentenceId: Int, toSentenceId: Int?, speed: PlaybackSpeed): Double {
        val ms = (toSentenceId?.let(::startOf) ?: endMs) - startOf(fromSentenceId)
        return if (ms > 0) ms / MS_PER_SECOND * fileSpeedPercent / speed.percent else 0.0
    }

    /** One that isn't in the file counts as the next one that is. */
    private fun startOf(sentenceId: Int): Long = startMs.ceilingEntry(sentenceId)?.value ?: endMs

    private companion object {
        const val MS_PER_SECOND = 1_000.0
    }
}
