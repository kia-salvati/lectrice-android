package app.lectrice.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BookProgressTest {
    private fun book(place: Int?, isFinished: Boolean? = null) =
        DocumentSummary("d", "Harbour Notes", "harbour.pdf", 589, 1_000, 0, 0, place, reading = isFinished?.let { ReadingProgress(it, ReadingParts()) })

    @Test
    fun `new, started or finished, as the core says of the saved place`() {
        assertEquals(BookProgress.New, BookProgress.of(book(null, isFinished = false)))
        assertEquals(BookProgress.Started(0), BookProgress.of(book(0, isFinished = false)))
        assertEquals(BookProgress.Started(34), BookProgress.of(book(339, isFinished = false)))
        assertEquals("only what nobody reads comes after it", BookProgress.Finished, BookProgress.of(book(970, isFinished = true)))
        assertEquals("a sentence is left", BookProgress.Started(99), BookProgress.of(book(998, isFinished = false)))
    }

    @Test
    fun `a book that nobody has counted is finished at its last sentence`() {
        assertEquals(BookProgress.New, BookProgress.of(book(null)))
        assertEquals(BookProgress.Started(99), BookProgress.of(book(998)))
        assertEquals(BookProgress.Finished, BookProgress.of(book(999)))
    }

    /** Two sentences and the listing at the end, of which only "Code example." is read as long as code isn't. */
    @Test
    fun `where the text is at hand, what is read aloud counts, too`() {
        val texts = List(4) { Sentence(it, "Words.", 1) }
        val text = Document(
            "d", "Harbour Notes", 1, 1, emptyList(), emptyList(), lastSentenceId = null,
            blocks = listOf(Block(0, BlockKind.Paragraph, null, 1, true, null, texts.take(2), null), Block(1, BlockKind.Code, null, 1, false, null, listOf(texts[2]), cue = texts[3])),
        )
        val codeIsRead = PlaybackOrder(listOf(0, 1, 2), text)
        val afterTheListing = book(2, isFinished = false).copy(sentenceCount = 4)
        assertEquals(BookProgress.Started(75), BookProgress.of(afterTheListing))
        assertEquals(BookProgress.Finished, BookProgress.of(afterTheListing, codeIsRead))
        assertEquals(BookProgress.Started(50), BookProgress.of(afterTheListing.copy(lastSentenceId = 1), codeIsRead))
        assertEquals("the core knows it, too", BookProgress.Finished, BookProgress.of(afterTheListing.copy(lastSentenceId = 1, reading = ReadingProgress(true, ReadingParts())), codeIsRead))
        assertEquals(BookProgress.New, BookProgress.of(afterTheListing.copy(lastSentenceId = null), codeIsRead))
    }

    @Test
    fun `the heard book is finished when its last sentence has been read, or when somebody stops there`() {
        fun at(place: Int?, status: PlaybackStatus, isLast: Boolean? = false) = BookProgress.of(PlaybackState(documentId = "d", currentSentenceId = place, status = status), 1_000, isLast)
        assertEquals(BookProgress.Started(34), at(339, PlaybackStatus.Playing))
        assertEquals(BookProgress.Started(34), at(339, PlaybackStatus.Paused))
        for (status in listOf(PlaybackStatus.Playing, PlaybackStatus.Preparing, PlaybackStatus.CatchingUp)) {
            assertEquals("$status: still to be heard", BookProgress.Started(97), at(969, status, isLast = true))
            assertEquals("$status: still to be heard", BookProgress.Started(100), at(999, status, isLast = true))
        }
        for (status in listOf(PlaybackStatus.Paused, PlaybackStatus.VoiceFailed, PlaybackStatus.Finished)) assertEquals("$status", BookProgress.Finished, at(969, status, isLast = true))
        assertEquals("without the text the player knows best", BookProgress.Finished, at(969, PlaybackStatus.Finished, isLast = null))
        assertEquals(BookProgress.Started(97), at(969, PlaybackStatus.Paused, isLast = null))
        assertEquals("the end of an audiobook that has only a part of the book", BookProgress.Started(34), at(339, PlaybackStatus.Finished))
        assertEquals("nothing in it can be read", BookProgress.New, at(null, PlaybackStatus.Paused))
    }

    @Test
    fun `a bar is empty for a new book and full for a finished one`() {
        assertEquals(listOf(0, 34, 100), listOf(BookProgress.New, BookProgress.Started(34), BookProgress.Finished).map { it.percent })
    }

    private fun left(seconds: Int, progress: BookProgress = BookProgress.Started(34)) = RoughTime.of(progress, seconds.toDouble())!!

    /** As `formatRoughTime` and `progressTime` of the web page. */
    @Test
    fun `how long is left, over an hour in steps of five minutes`() {
        assertEquals("under a minute left", left(20).shown)
        assertEquals("under a minute left", left(60).shown)
        assertEquals("2 min left", left(61).shown)
        assertEquals("22 min left", left(21 * 60 + 30).shown)
        assertEquals("59 min left", left(59 * 60).shown)
        assertEquals("1 h left", left(60 * 60).shown)
        assertEquals("1 h left", left(62 * 60).shown)
        assertEquals("1 h 5 min left", left(63 * 60).shown)
        assertEquals("3 h 55 min left", left(3 * 3_600 + 54 * 60).shown)
        assertEquals("4 h left", left(3 * 3_600 + 59 * 60).shown)
        assertEquals("the time of a new book is its whole length", "about 6 h", left(6 * 3_600 - 40, BookProgress.New).shown)
        assertEquals("under a minute", left(20, BookProgress.New).shown)
    }

    @Test
    fun `TalkBack gets whole words`() {
        assertEquals("3 hours 55 minutes left", left(3 * 3_600 + 54 * 60).spoken)
        assertEquals("1 hour 5 minutes left", left(63 * 60).spoken)
        assertEquals("2 minutes left", left(61).spoken)
        assertEquals("under a minute left", left(20).spoken)
        assertEquals("about 1 hour long", left(60 * 60, BookProgress.New).spoken)
        assertEquals("under a minute long", left(20, BookProgress.New).spoken)
    }

    @Test
    fun `there is no time where nothing is left, or nobody knows`() {
        assertNull(RoughTime.of(BookProgress.Finished, 20.0))
        assertNull(RoughTime.of(BookProgress.Started(34), null))
        assertNull("nothing to hear in it", RoughTime.of(BookProgress.New, 0.0))
    }
}
