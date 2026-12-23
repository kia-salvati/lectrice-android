package app.lectrice.core.data

/**
 * How much the app may take to clean the text of a PDF. The core asks before it starts: past what the phone has, Android ends the app
 * without a word, and the import with it.
 */
object CleaningMemory {
    /** Android makes this much by closing one app that waits in the background, so no short PDF is refused for it. */
    private const val ALWAYS_BYTES = 64L * 1024 * 1024

    /**
     * [availableBytes] and [thresholdBytes] are the system's own (`ActivityManager.MemoryInfo`): under the threshold it begins to end apps, and an
     * import that the person left for another app is among the first. Null, which counts as enough: numbers that make no sense.
     */
    fun roomBytes(availableBytes: Long, thresholdBytes: Long): Long? =
        if (availableBytes <= 0 || thresholdBytes < 0) null else maxOf(availableBytes - thresholdBytes, ALWAYS_BYTES)
}
