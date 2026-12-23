package app.lectrice.feature.reader

/**
 * What the Listen view starts. Over the lock screen (file 06 §3.6) that is only listening: everything that shows more of the book, or
 * changes something in it, goes through [whenUnlocked], which runs it at once on a phone that isn't locked.
 */
internal class ListeningGuard(private val ui: ReaderScreenState, private val whenUnlocked: (action: () -> Unit) -> Unit) {
    fun open(sheet: ReaderSheet) = if (sheet.isForListening) ui.sheet = sheet else whenUnlocked { ui.sheet = sheet }

    fun close() = whenUnlocked(ui::closeListen)

    /** Setting a bookmark shows nothing and loses nothing; taking one away can lose the name the reader gave it. */
    fun toggleBookmark(sentenceId: Int, isBookmarked: Boolean, toggle: (sentenceId: Int) -> Unit) = if (isBookmarked) whenUnlocked { toggle(sentenceId) } else toggle(sentenceId)
}
