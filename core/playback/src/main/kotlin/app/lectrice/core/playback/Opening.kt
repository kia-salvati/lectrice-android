package app.lectrice.core.playback

import app.lectrice.core.model.BookPlace
import app.lectrice.core.model.PlaybackController
import kotlinx.coroutines.Job

/** A book on its way into the player. Main thread. */
internal class Opening(
    val documentId: String,
    private val wish: Wish,
    /** Can change on the way: a play button is pressed, or silence is wanted. */
    var plays: Boolean,
    /** Pressed in its text; null: it goes on at its own place. */
    var sentenceId: Int? = null,
    /** Its own place, when that is known already. */
    val place: BookPlace? = null,
) {
    enum class Wish {
        /** Somebody opened it. */
        Look,
        Listen,

        /** Back to the book that had to give way. */
        GoBack,

        /** After the process was ended: the book that was played last. */
        BringBack,

        /** [PlaybackController.open]. */
        Open,
    }

    /** Its reader was left. */
    var isLeft = false

    /** A note was begun after somebody wanted this book, and is still written. */
    var isNoteOpen = false

    /** Its text may be another one since it was asked for. */
    var isTextOld = false

    /** Given to it on the way. */
    var title: String? = null

    lateinit var job: Job

    /** It stays out if somebody listens to another book when it is ready. */
    val isOnlyLook: Boolean get() = wish == Wish.Look && !plays

    /** Without its voice nobody wants it. */
    val isOnlyHeard: Boolean get() = wish == Wish.Listen || isLeft

    /** The book before is worth a message. */
    val takesOver: Boolean get() = plays && (wish == Wish.Look || wish == Wish.Listen)

    val isGoingBack: Boolean get() = wish == Wish.GoBack

    val isBroughtBack: Boolean get() = wish == Wish.BringBack

    /** Until [PlaybackController.open] goes: play that is pressed anywhere meanwhile is meant for it. */
    fun playsAfter(isPlayPressed: Boolean): Boolean = plays || (wish == Wish.Open && isPlayPressed)
}
