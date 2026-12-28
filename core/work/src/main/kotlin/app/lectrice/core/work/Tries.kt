package app.lectrice.core.work

/**
 * Tries in a row that led to nothing. Some reasons pass within seconds (an engine that is being built, memory that Android
 * frees), so the first [max] may follow each other. After that nothing is tried until something has changed: a try a second
 * for hours costs battery.
 */
internal class Tries(private val max: Int = MAX) {
    private var best = 0
    private var count = 0

    /** What is there by now; more than ever before starts the count again. */
    fun saw(progress: Int) {
        if (progress <= best) return
        best = progress
        count = 0
    }

    /** Asked before each try. */
    fun isOver(): Boolean = ++count > max

    companion object {
        const val MAX = 30
    }
}
