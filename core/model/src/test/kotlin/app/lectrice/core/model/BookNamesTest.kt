package app.lectrice.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class BookNamesTest {
    private fun book(title: String, pdfTitle: String) = DocumentSummary("d", title, "boats.pdf", 1, 1, 1, 0, 0, null, pdfTitle)

    @Test
    fun `a typed name is asked for only when it changes something`() {
        val plain = book("Paper Boats", "Paper Boats")
        assertEquals(NameChange.None, BookNames.change(plain, " Paper  Boats "))
        assertEquals(NameChange.To("Boats"), BookNames.change(plain, " Boats "))

        val renamed = book("Boats", "Paper Boats")
        assertEquals(NameChange.None, BookNames.change(renamed, "Boats"))
        assertEquals("the PDF's own name, typed out", NameChange.To(null), BookNames.change(renamed, "Paper Boats"))
    }

    @Test
    fun `a PDF without a title is called by its file`() {
        assertEquals("boats.pdf", BookNames.pdfOwn(book("", " ")))
        assertEquals(NameChange.None, BookNames.change(book("", ""), "boats.pdf"))
    }
}
