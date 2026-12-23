package app.lectrice.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class FoldingTest {
    private fun found(text: String, query: String) = Folding.find(text, Folding.query(query)).map { text.substring(it.start, it.end) }

    /** The same cases as the page's (`frontend/tests/findAndBookmarks.test.ts`). */
    @Test
    fun `found whatever the capitals, accents, quotes, dashes and gaps`() {
        assertEquals(listOf("Café", "café"), found("The Café by the café.", "CAFE"))
        assertEquals(listOf("cafe\u0301"), found("A cafe\u0301 with a composed accent", "café"))
        assertEquals(listOf("“quite” well–known"), found("It’s “quite” well–known", "\"quite\" well-known"))
        assertEquals(listOf("ﬁ", "ﬁ"), found("a ﬁne ofﬁce", "fi"))
        assertEquals(listOf("light\u00adhouse"), found("light\u00adhouse", "lighthouse"))
        assertEquals(listOf("two\n  lines"), found("two\n  lines", "two lines"))
        assertEquals(listOf("İstanbul"), found("İstanbul and x²", "istanbul"))
        assertEquals(listOf("x²"), found("x² + y²", "x2"))
        assertEquals(listOf("aa", "aa"), found("aaaa", "aa"))
        assertEquals(emptyList<String>(), found("anything", " "))
        assertEquals(3, Folding.find("aaaa", "a", limit = 3).size)
    }

    @Test(timeout = 10_000)
    fun `a paragraph of a million characters is searched in a moment`() {
        assertEquals(1, Folding.find("stone garden river light ".repeat(40_000) + "lamp", "lamp").size)
    }
}
