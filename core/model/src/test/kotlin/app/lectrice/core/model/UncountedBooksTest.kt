package app.lectrice.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class UncountedBooksTest {
    private fun book(id: String, reading: ReadingProgress? = null) = DocumentSummary(id, "Invented $id", "$id.pdf", 1, 100, 0, 0, null, reading = reading)

    @Test
    fun `a book is asked for once, and one that is counted never`() {
        val uncounted = UncountedBooks()
        val counted = book("counted", ReadingProgress(false, ReadingParts()))
        assertEquals(listOf(true, true, false), listOf(book("a"), book("b"), counted).map(uncounted::isWanted))
        uncounted.onAsked("a")
        assertEquals(listOf(false, true), listOf(book("a"), book("b")).map(uncounted::isWanted))
    }

    /** What is made ahead is counted at 1×, and at 2× it is heard in half the time. */
    @Test
    fun `another book is only read while the voice can't miss the phone`() {
        val playing = PlaybackState(documentId = "a", status = PlaybackStatus.Playing, wasPlayed = true, readyAheadMs = 90_000)
        val coming = OnItsWay("b", plays = true)
        val cases = listOf(
            PlaybackState() to true,
            PlaybackState(onItsWay = coming) to false,
            playing to true,
            playing.copy(readyAheadMs = 59_000) to false,
            playing.copy(speed = PlaybackSpeed.fromPercent(200)) to false,
            playing.copy(onItsWay = coming) to false,
            playing.copy(readyAheadMs = 0, source = AudioSource.Audiobook) to true,
            playing.copy(status = PlaybackStatus.Preparing) to false,
            playing.copy(status = PlaybackStatus.CatchingUp) to false,
            playing.copy(status = PlaybackStatus.Paused, readyAheadMs = 0) to true,
            // A voice sample is made then.
            playing.copy(status = PlaybackStatus.Paused, isWaiting = true) to false,
            playing.copy(status = PlaybackStatus.Finished, readyAheadMs = 0) to true,
        )
        for ((state, hasTime) in cases) assertEquals("$state", hasTime, state.hasTimeToSpare)
    }
}
