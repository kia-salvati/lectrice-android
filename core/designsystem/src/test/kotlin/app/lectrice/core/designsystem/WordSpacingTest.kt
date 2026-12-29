package app.lectrice.core.designsystem

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.em
import org.junit.Assert.assertEquals
import org.junit.Test

class WordSpacingTest {
    private val room = 0.13.em

    private fun spaced(words: Int): AnnotatedString = AnnotatedString.Builder(List(words) { "boat" }.joinToString(" ")).apply { spaceWords(room) }.toAnnotatedString()

    @Test
    fun `each space of a paragraph gets the room`() {
        val text = spaced(200)
        assertEquals(text.text.indices.filter { text.text[it] == ' ' }, text.spanStyles.map { it.start })
        assertEquals(setOf(1 to room), text.spanStyles.map { it.end - it.start to it.item.letterSpacing }.toSet())
    }

    /** 30,000 words took 18 seconds to lay out on a computer, and again for each sentence that is marked. */
    @Test
    fun `a paragraph without an end has the usual room between its words`() = assertEquals(0, spaced(30_000).spanStyles.size)
}
