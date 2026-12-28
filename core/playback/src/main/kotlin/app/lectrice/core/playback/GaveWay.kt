package app.lectrice.core.playback

import app.lectrice.core.model.BookThatWaits
import app.lectrice.core.model.Document
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The book that had to give way to another one, with its text, for as long as there is a way back to it. Main thread. */
internal class GaveWay {
    /** [isFinished]: it was read to its end. [isTextOld]: its text may be another one by now. */
    data class Book(val document: Document, val playsAgain: Boolean, val isFinished: Boolean, val isTextOld: Boolean)

    private var kept: Book? = null
    private val mutable = MutableStateFlow<BookThatWaits?>(null)
    val book: StateFlow<BookThatWaits?> = mutable.asStateFlow()

    fun keep(book: Book, pageLabel: String) {
        kept = book
        mutable.value = BookThatWaits(book.document.id, book.document.title, pageLabel)
    }

    /** The way back is taken once. */
    fun take(): Book? = kept.also { forget() }

    fun forget() {
        kept = null
        mutable.value = null
    }

    fun forget(documentId: String) {
        if (kept?.document?.id == documentId) forget()
    }

    fun retitle(documentId: String, title: String) {
        val named = kept?.takeIf { it.document.id == documentId } ?: return
        kept = named.copy(document = named.document.copy(title = title))
        mutable.value = mutable.value?.copy(title = title)
    }

    fun onTextOld(documentId: String) {
        kept?.takeIf { it.document.id == documentId }?.let { kept = it.copy(isTextOld = true) }
    }
}
