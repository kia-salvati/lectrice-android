package app.lectrice

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LibraryNotice
import app.lectrice.core.model.LibraryNotices
import app.lectrice.feature.reader.ReaderWish

/** The screens we control (spec §4.5: one Activity, our own back stack). Sheets are screen state, not screens. */
sealed interface Screen {
    data object Library : Screen

    /** Only [Navigator.showBook] puts one on the stack. */
    data class Reader(val documentId: String) : Screen

    data object Settings : Screen

    /** What is written in a book, and how it is read. */
    data object Words : Screen

    /** S1 → S2 → S3/S4 (file 01). */
    data object Welcome : Screen

    data object ChooseModel : Screen

    data object Download : Screen

    /** T2 */
    data object ModelPage : Screen

    /** T3 (file 20); [requestedBytes]: opened from an export that didn't fit ("Free up about …"). */
    data class Storage(val requestedBytes: Long? = null) : Screen

    data object Licenses : Screen

    /** The export page of any book, from the library (file 10). A reader has the same page in its sheet. */
    data class Export(val documentId: String) : Screen

    /** File 24 H1 (and the pairing pages H2–H5 inside it). */
    data object ComputerHelper : Screen
}

/** What the reader of a book is to do. [isOnlyBack]: nobody has opened it, its screen is there again after a restart. */
class BookWish(val documentId: String, val wish: ReaderWish, val isOnlyBack: Boolean = false)

/** A tiny back stack. [push] and [replaceTop] animate forward; [pop] animates back. It has one reader at most. */
class Navigator(start: List<Screen>) {
    var stack by mutableStateOf(start)
        private set

    /** Until the reader has taken it. */
    var wish by mutableStateOf<BookWish?>(null)
        private set

    /** True while the last change went back (for the transition direction). */
    var lastWasBack by mutableStateOf(false)
        private set

    val top: Screen get() = stack.last()

    fun push(screen: Screen) {
        lastWasBack = false
        stack = stack.filterNot { it == screen } + screen
    }

    /**
     * Somebody opens a book. Its reader is on the stack already: back to it. Else a new one comes in the place of another book's reader, or on top.
     * What stood above the reader goes.
     */
    fun showBook(documentId: String, wish: ReaderWish) {
        val reader = Screen.Reader(documentId)
        this.wish = BookWish(documentId, wish)
        lastWasBack = reader in stack
        stack = stack.takeWhile { it !is Screen.Reader } + reader
    }

    /** After a restart: a reader that is there again looks at its book, but not in the place of a book that is heard. */
    fun lookIfNoneIsHeard() {
        val reader = stack.firstNotNullOfOrNull { it as? Screen.Reader } ?: return
        if (wish?.documentId != reader.documentId) wish = BookWish(reader.documentId, ReaderWish.Look, isOnlyBack = true)
    }

    fun takeWish(documentId: String): BookWish? = wish?.takeIf { it.documentId == documentId }?.also { wish = null }

    /** The book was removed. Another page above its reader or its export page stays: that is Storage, where somebody has just removed it. */
    fun closeBook(documentId: String) {
        val pages = setOf(Screen.Reader(documentId), Screen.Export(documentId))
        if (top in pages) lastWasBack = true
        stack -= pages
    }

    /** "Listen from this file": the export page gives way to the reader of its book. Not for somebody who has left it meanwhile. */
    fun listenFrom(page: Screen.Export) {
        if (top != page) return
        pop()
        showBook(page.documentId, ReaderWish.Listen)
    }

    /** The export page has no book: the library says why. Whoever has gone on meanwhile hears of it when he comes back to the page. */
    fun closeWithoutBook(page: Screen.Export, failure: ErrorName, notices: LibraryNotices) {
        if (top != page) return
        notices.post(if (failure == ErrorName.DocumentNotFound) LibraryNotice.BookGone else LibraryNotice.BookDamaged)
        resetTo(Screen.Library)
    }

    fun replaceTop(screen: Screen) {
        lastWasBack = false
        stack = stack.dropLast(1) + screen
    }

    /** Back to [screen] if it's in the stack, else to a stack of only it. */
    fun resetTo(screen: Screen) {
        lastWasBack = true
        val index = stack.indexOfLast { it::class == screen::class }
        stack = if (index >= 0) stack.take(index) + screen else listOf(screen)
    }

    /** False when there's nothing to go back to (the system then leaves the app). */
    fun pop(): Boolean {
        if (stack.size <= 1) return false
        lastWasBack = true
        stack = stack.dropLast(1)
        return true
    }
}
