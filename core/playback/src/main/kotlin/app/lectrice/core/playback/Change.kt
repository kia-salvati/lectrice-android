package app.lectrice.core.playback

import kotlinx.coroutines.Job

/** Something about the heard book, on its way into the player. Main thread. */
internal class Change(
    /** Something was chosen for the book, so it comes in anew. Else only if its text is another one. */
    val isChosen: Boolean,
) {
    lateinit var job: Job
}
