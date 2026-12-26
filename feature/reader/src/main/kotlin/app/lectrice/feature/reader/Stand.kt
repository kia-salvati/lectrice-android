package app.lectrice.feature.reader

import app.lectrice.core.model.PlaybackState

/** What the book on the screen is to the player, which holds one book. */
enum class Stand {
    /** It was just opened, and is the heard one in a moment: nobody listens to another. */
    Undecided,
    Heard,

    /** Another book is heard, or none any more: nothing on this screen belongs to the voice. */
    OnlyShown,
}

/** What somebody opens a book for. On the screen of the heard book both also bring its sentence into view. */
enum class ReaderWish { Look, Listen }

/** The player's answer about [documentId], for the reader and for the app's frame; nobody else compares the two books. [isDecided]: there was an answer before. */
fun PlaybackState.standOf(documentId: String, isDecided: Boolean): Stand = when {
    // Before what is on its way: that can be the heard book itself, with another sound.
    this.documentId == documentId -> Stand.Heard
    isListenedTo -> Stand.OnlyShown
    onItsWay?.documentId == documentId -> Stand.Undecided
    else -> if (isDecided) Stand.OnlyShown else Stand.Undecided
}

/** Play was pressed for it, and the player hasn't got it yet. */
internal fun PlaybackState.isAboutToPlay(documentId: String): Boolean = onItsWay?.let { it.plays && it.documentId == documentId } == true

/** Where the reading is in this book; null if another one is heard. */
internal fun PlaybackState.placeIn(documentId: String): Int? = currentSentenceId?.takeIf { this.documentId == documentId }
