package app.lectrice.feature.reader

import app.lectrice.core.model.BookmarkState

/**
 * What the Listen view starts. Over the lock screen (file 06 §3.6) that is only listening: everything that shows more of the book, or
 * changes something in it, goes through [whenUnlocked], which runs it at once on a phone that isn't locked.
 */
internal class ListeningGuard(private val ui: ReaderScreenState, private val whenUnlocked: (action: () -> Unit) -> Unit) {
    fun open(sheet: ReaderSheet) = if (sheet.isForListening) ui.sheet = sheet else whenUnlocked { ui.sheet = sheet }

    fun close() = whenUnlocked(ui::closeListen)

    /** Setting a bookmark shows nothing and loses nothing. One that is there opens its sheet, with the note. */
    fun pressBookmark(state: BookmarkState, press: () -> Unit) = if (state == BookmarkState.Empty) press() else whenUnlocked(press)

    /** "Try again" is Play. "Use this phone's voice" chooses another sound for the book. */
    fun problemAction(banner: ReaderBanner?, act: () -> Unit) = if (banner is ReaderBanner.VoiceFailed) act() else whenUnlocked(act)

    fun addNote(add: () -> Unit) = whenUnlocked(add)

    /** Taking back what was just set. The other ways back change a note. */
    fun undoBookmark(message: BookmarkMessage?, undo: () -> Unit) = if (message is BookmarkMessage.Added) undo() else whenUnlocked(undo)
}

/** On the screen is only what a locked phone may offer. Without the book there is no Listen view over the text. */
internal fun ReaderUiState.showsOnlyListening(ui: ReaderScreenState): Boolean = listen != null && note == null && ui.showsOnlyListening
