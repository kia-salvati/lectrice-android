package app.lectrice.core.playback

import app.lectrice.core.model.BookThatWaits
import app.lectrice.core.model.Document
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The book that had to give way to another one, with its text, for as long as there is a way back to it. Main thread. */
internal class GaveWay {
    class Book(val document: Document, val playsAgain: Boolean)

    private var kept: Book? = null
    private val mutable = MutableStateFlow<BookThatWaits?>(null)
    val book: StateFlow<BookThatWaits?> = mutable.asStateFlow()

    fun keep(document: Document, pageLabel: String, playsAgain: Boolean) {
        kept = Book(document, playsAgain)
        mutable.value = BookThatWaits(document.id, document.title, pageLabel)
    }

    /** The way back is taken once. */
    fun take(): Book? = kept.also { forget() }

    fun forget() {
        kept = null
        mutable.value = null
    }

    fun retitle(documentId: String, title: String) {
        val named = kept?.takeIf { it.document.id == documentId } ?: return
        kept = Book(named.document.copy(title = title), named.playsAgain)
        mutable.value = mutable.value?.copy(title = title)
    }
}
