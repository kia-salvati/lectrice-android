package app.lectrice.core.model

/** What the reader sees of a sentence's bookmark: none, one, one with a note. */
enum class BookmarkState {
    Empty,
    Saved,
    Noted;

    companion object {
        fun of(bookmark: Bookmark?): BookmarkState = when {
            bookmark == null -> Empty
            bookmark.note == null -> Saved
            else -> Noted
        }
    }
}

/** What a press on any Bookmark button does. It never deletes anything. The page has the same rule (`shared-cases/bookmark-press.json`). */
enum class BookmarkPress {
    /** A new bookmark; the reading goes on. */
    Save,

    /** The sheet opens with its note. */
    Read,

    /** The sheet opens with the cursor in its empty field. */
    Write,
    Close;

    companion object {
        fun on(state: BookmarkState, isSheetOpen: Boolean): BookmarkPress = when {
            isSheetOpen -> Close
            state == BookmarkState.Empty -> Save
            state == BookmarkState.Noted -> Read
            else -> Write
        }
    }
}

/** The rules of the field in which a note is written. A character is what the core counts: a code point, so an emoji isn't cut in half. */
object NoteText {
    /** What is left is told from here on. */
    private const val TOLD_BELOW = 100

    data class Fitted(val text: String, val caret: Int)

    fun length(text: String): Int = text.codePointCount(0, text.length)

    /** Takes what is too much out of what was just typed or pasted before [caret], so nothing that stood there before is cut off at the end. */
    fun fit(text: String, caret: Int, maxChars: Int): Fitted {
        val tooMuch = length(text) - maxChars
        if (tooMuch <= 0) return Fitted(text, caret)
        val before = text.codePointCount(0, caret)
        val kept = text.substring(0, text.offsetByCodePoints(0, maxOf(0, before - tooMuch)))
        val all = kept + text.substring(caret)
        return Fitted(all.substring(0, all.offsetByCodePoints(0, minOf(length(all), maxChars))), kept.length)
    }

    /** How many characters still fit, once that is little; else null. */
    fun roomLeft(text: String, maxChars: Int): Int? = (maxChars - length(text)).takeIf { it <= TOLD_BELOW }?.coerceAtLeast(0)

    /** The note that a field stands for; an emptied one is none. Half an emoji, from a broken paste, would be refused with all of the note. */
    fun toKeep(typed: String): String? = withoutHalves(typed).takeIf(String::isNotBlank)

    private fun withoutHalves(text: String): String =
        if (text.none(Char::isSurrogate)) text else text.codePoints().filter { it !in SURROGATES }.collect(::StringBuilder, StringBuilder::appendCodePoint, StringBuilder::append).toString()

    private val SURROGATES = Char.MIN_SURROGATE.code..Char.MAX_SURROGATE.code
}
