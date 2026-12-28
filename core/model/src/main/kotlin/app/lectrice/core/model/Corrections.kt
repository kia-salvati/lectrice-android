package app.lectrice.core.model

/*
 * "Words from Lectrice": what is written in a book, and how it is read aloud. The list comes with the app, the same for every book, and what
 * is shown of a book never changes. The user's own words will be a list of their own above it, never mixed with this one.
 */

enum class CorrectionKind {
    /** A pattern; the examples show one or two of its cases. */
    Rule,

    /** Exactly the words of its examples. */
    Word,
}

data class CorrectionExample(val written: String, val spoken: String)

/** [id] is not for people. [name] and [explanation] are plain words, to be shown as they are. */
data class Correction(val id: String, val kind: CorrectionKind, val name: String, val explanation: String, val examples: List<CorrectionExample>, val isOn: Boolean)

/** Works without a voice. Every call may throw [LectriceError]. */
interface CorrectionRepository {
    /** In the order to show. A backup that was restored with its settings can have switched some: ask again after it. */
    suspend fun corrections(): List<Correction>

    /** Counts from the next sentence that is asked for: speech that is ready but not heard has the old words. `CorrectionNotFound`: no such [id]. */
    suspend fun switch(id: String, isOn: Boolean): Correction
}
