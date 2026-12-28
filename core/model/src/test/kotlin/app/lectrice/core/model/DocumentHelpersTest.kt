package app.lectrice.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class DocumentHelpersTest {
    private fun s(id: Int, text: String, page: Int) = Sentence(id, text, page)

    /** Invented: a heading, a paragraph crossing pages 1→2, a code block with a cue on page 2, a paragraph on page 3. */
    private val document = Document(
        id = "d",
        title = "The Long Book",
        pageCount = 3,
        cleanerVersion = 3,
        pages = listOf(PageLabel(1, "i"), PageLabel(2, "ii")),
        toc = listOf(TocEntry(0, "1. Opening", 1, 0, 1)),
        blocks = listOf(
            Block(0, BlockKind.Heading, 1, 1, true, null, listOf(s(0, "1. Opening", 1)), null),
            Block(1, BlockKind.Paragraph, null, 1, true, null, listOf(s(1, "One two three.", 1), s(2, "Four five.", 2)), null),
            Block(2, BlockKind.Code, null, 2, false, "let x = 1", listOf(s(3, "let x = 1", 2)), s(4, "Code example.", 2)),
            Block(3, BlockKind.Paragraph, null, 3, true, null, listOf(s(5, "Six seven eight.", 3)), null),
        ),
        lastSentenceId = 2,
    )

    @Test
    fun pageMarkers() {
        val plan = Pages.planPageMarkers(document.blocks)
        assertEquals(setOf(0, 2, 5), plan.beforeSentence)
        assertEquals(emptySet<Int>(), plan.beforeBlock)
        assertEquals("ii", Pages.printedLabel(Pages.labelLookup(document.pages), 2))
        assertEquals("3", Pages.printedLabel(Pages.labelLookup(document.pages), 3))
    }

    @Test
    fun playbackOrderLookups() {
        val order = PlaybackOrder(listOf(0, 1, 2, 4, 5), document)
        assertEquals(4, order.resolvePlayable(3))
        assertEquals(2, order.startingSentenceId(2))
        assertEquals(0, order.startingSentenceId(null))
        assertEquals(4, order.stepFrom(2, 1))
        assertEquals(2, order.blockIndexOf(4))
        assertEquals(6, document.sentenceIdEnd)
    }

    /** "Four five." is the current sentence. A paragraph's pause comes after it and after the cue, and none after the last one. */
    @Test
    fun `the time that is left begins with the current sentence and has the pauses in it`() {
        val order = PlaybackOrder(listOf(0, 1, 2, 4, 5), document)
        val chars = "Four five.".length + "Code example.".length + "Six seven eight.".length
        assertEquals(chars / 17.5 + 2 * 0.55, order.secondsLeft(2, ListeningPace()), 1e-9)
        assertEquals((chars / 17.0 + 2 * 0.9) / 1.5, order.secondsLeft(2, ListeningPace(PlaybackSpeed.fromPercent(150), PauseStyle.Long)), 1e-9)
        assertEquals("up to a later one", "Four five.".length / 17.5 + 0.55, order.secondsBetween(2, 4, ListeningPace()), 1e-9)
        assertEquals("one that isn't read counts as the next one that is", order.secondsLeft(4, ListeningPace()), order.secondsLeft(3, ListeningPace()), 1e-9)
        assertEquals("behind it", 0.0, order.secondsBetween(2, 1, ListeningPace()), 1e-9)
        assertEquals("the same as for the library", ReadingProgress(false, ReadingParts(ReadingLength(chars.toLong(), paragraphBreaks = 2))).secondsLeft(AppSettings()), order.secondsLeft(2, ListeningPace()), 1e-9)
    }

    @Test
    fun finishedAtTheLastSentenceReadOrPastIt() {
        val order = PlaybackOrder(listOf(0, 1, 2, 4), document)
        assertEquals(listOf(false, true, true), listOf(2, 4, 5).map(order::isFinishedAt))
        assertEquals(false, order.isFinishedAt(null))
        assertEquals(listOf(false, true, false), listOf(99, 100, null).map(Progress::isFinished))
    }

    @Test
    fun placeLabels() {
        val order = PlaybackOrder(listOf(0, 1, 2, 4, 5), document)
        val labels = PlaceLabels.of(document, order, 2, ListeningPace(), Pages.labelLookup(document.pages))
        assertEquals(listOf(StatusPart("Ch. 1"), StatusPart("p. ii")), labels.pillLocation(hasToc = true))
        assertEquals("Ch. 1 · The Long Book", labels.mediaArtist("The Long Book"))
        assertEquals("33 % of chapter 1", labels.listenProgress(50))
    }

    @Test
    fun `the page count follows only a page label that is the PDF page's number`() {
        fun labels(pageLabel: String, pdfPage: Int) = PlaceLabels(pageLabel, pdfPage, 4, null, null, null, null, null)

        assertEquals("Page 3 of 4", labels("3", 3).chapterLineTitle())
        assertEquals("Page 11 · PDF page 1 of 4", labels("11", 1).chapterLineTitle())
        assertEquals(listOf(StatusPart("p. 3 of 4")), labels("3", 3).pillLocation(hasToc = false))
        assertEquals(listOf(StatusPart("p. 11")), labels("11", 1).pillLocation(hasToc = false))
    }

    @Test
    fun `one page is counted in the singular`() {
        assertEquals(listOf("1 page", "2 pages"), listOf(1, 2).map(Pages::count))
    }
}
