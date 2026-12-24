package app.lectrice.core.model

/** What a typed book name asks for. */
sealed interface NameChange {
    data object None : NameChange

    /** Null: the PDF's own name again. */
    data class To(val name: String?) : NameChange
}

/** The rules of `frontend/src/utils/bookName.ts`. An empty name is the caller's to refuse. */
object BookNames {
    /** The core cuts what is longer. */
    const val MAX_CHARS = 200

    /** What the PDF itself is called, by its title or else its file name. */
    fun pdfOwn(book: DocumentSummary): String = book.pdfTitle.trim().ifEmpty { book.sourceFileName }

    fun hasOwn(book: DocumentSummary): Boolean = book.title != book.pdfTitle

    fun change(book: DocumentSummary, typed: String): NameChange {
        val name = typed.trim().replace(WHITESPACE, " ")
        return when {
            // Typed out, the PDF's name counts as such: it goes on following the PDF.
            name == pdfOwn(book) -> if (hasOwn(book)) NameChange.To(null) else NameChange.None
            name == book.title -> NameChange.None
            else -> NameChange.To(name)
        }
    }

    private val WHITESPACE = Regex("\\s+")
}
