package app.lectrice.core.model

/** The one book that the player holds, playing or not. */
data class HeardBook(
    val documentId: String,
    /** It plays, or goes on by itself: its audio is being made, a call has the sound, or it waits for a note or a voice sample. */
    val isListenedTo: Boolean,
    /** Since the app started. */
    val wasPlayed: Boolean,
)

/** The book that had to give way to another one. [playsAgain]: what "Go back" to it does. */
data class LeftBook(val documentId: String, val playsAgain: Boolean)

/** Which book is heard. The web page has the same rule; the core's `shared-cases/heard-book.json` holds both to it. */
object HeardBookRules {
    /** Whether [heard] stays the heard book when the book [openedId] is opened: nobody is interrupted by a look at another book. */
    fun staysHeard(heard: HeardBook?, openedId: String): Boolean = heard != null && (heard.documentId == openedId || heard.isListenedTo)

    /** Another book is listened to from now on. The one before is worth a message, unless nobody had begun to listen to it. */
    fun leftBehind(heard: HeardBook?): LeftBook? = heard?.takeIf { it.isListenedTo || it.wasPlayed }?.let { LeftBook(it.documentId, playsAgain = it.isListenedTo) }
}
