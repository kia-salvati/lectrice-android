package app.lectrice.feature.library

import app.lectrice.core.model.Document
import app.lectrice.core.model.DocumentSummary
import app.lectrice.core.model.ListeningPace
import app.lectrice.core.model.Pages
import app.lectrice.core.model.PlaceLabels
import app.lectrice.core.model.PlaybackOrder
import app.lectrice.core.model.ReadAloud

/** The text of the book on top of the list, for its exact time and place. Kept until another book is there: each loading costs a slow phone a moment. */
internal class BookText(val document: Document, val sentenceCount: Int, val readAloud: ReadAloud, val order: PlaybackOrder) {
    private val pageLabels = Pages.labelLookup(document.pages)

    /** Another cleaning can have given the book another text since. */
    fun isOf(book: DocumentSummary): Boolean = document.id == book.id && sentenceCount == book.sentenceCount

    fun labelsAt(sentenceId: Int, pace: ListeningPace): PlaceLabels = PlaceLabels.of(document, order, sentenceId, pace, pageLabels)
}
