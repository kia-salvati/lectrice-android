package app.lectrice.feature.reader

import app.lectrice.core.model.Block
import app.lectrice.core.model.BlockKind
import app.lectrice.core.model.Bookmark
import app.lectrice.core.model.Folding
import app.lectrice.core.model.PlaybackOrder
import app.lectrice.core.model.SearchMatch
import app.lectrice.core.model.Sentence
import app.lectrice.core.model.TocEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderModelTest {
    /** Invented: a heading, a code block with its cue, and a paragraph with one very long sentence. */
    private val document = inventedDocument().copy(
        toc = listOf(TocEntry(0, "1. The Old Lamp", 1, 0, 1)),
        blocks = listOf(
            Block(0, BlockKind.Heading, 1, 1, true, null, listOf(Sentence(0, "The Lamp", 1)), null),
            Block(1, BlockKind.Code, null, 1, false, "light(lamp)\nwait()", listOf(Sentence(2, "light(lamp) wait()", 1)), Sentence(1, "Code example.", 1)),
            Block(2, BlockKind.Paragraph, null, 1, true, null, listOf(Sentence(3, "A " + "very ".repeat(40) + "long sentence.", 1), Sentence(4, "The next page.", 2)), null),
        ),
    )
    private val order = PlaybackOrder(listOf(0, 1, 3, 4), document)
    private val labels = mapOf(1 to "ix")

    @Test
    fun `a bookmark shows its first words and page, and a cue its block`() {
        val deleted = Bookmark(4, 0, "Next")
        val rows = ReaderModel.bookmarks(document, order, labels, BookmarkKeeper.Kept(listOf(Bookmark(1, 0, null), Bookmark(3, 0, null)), deleted))
        assertEquals(listOf(1, 3, 4), rows.map { it.sentenceId })
        assertEquals(BookmarkRow(1, null, "light(lamp) wait()", "ix", isDeleted = false), rows[0])
        assertEquals(true, rows[1].firstWords.length <= 91 && rows[1].firstWords.endsWith("very…"))
        assertEquals(BookmarkRow(4, "Next", "The next page.", "2", isDeleted = true), rows[2])
    }

    @Test
    fun `marks are found by block`() {
        assertEquals(mapOf(1 to setOf(1), 2 to setOf(3, 4)), ReaderModel.marks(order, listOf(1, 3, 4, 99).map { Bookmark(it, 0, null) }))
    }

    @Test
    fun `a found chapter keeps its title around the words, and a place a few words before them`() {
        assertEquals(listOf(FoundRow(0, "1. The ", "Old", " Lamp", "ix")), ReaderModel.chapters(document, labels, Folding.query("old")))
        val match = SearchMatch(3, 2, "…far away from here he put the ", "lamp", " down…")
        assertEquals(FoundRow(3, "…here he put the ", "lamp", " down…", "2"), ReaderModel.place(match, labels))
        assertEquals("he put the ", ReaderModel.place(match.copy(before = "he put the "), labels).before)
    }

    @Test
    fun `the lines of a box are found in its text as printed`() {
        val text = "if (lamp)\n    light(lamp)\nwait()\nlight(lamp)"
        val sentences = listOf(ReaderSentence(5, "if (lamp) light(lamp)"), ReaderSentence(6, "wait()"), ReaderSentence(7, "light(lamp)"), ReaderSentence(8, "not there"))
        assertEquals(listOf(5 to 0, 6 to text.indexOf("wait"), 7 to text.lastIndexOf("light")), placesIn(text, sentences).map { it.id to it.start })
    }
}
