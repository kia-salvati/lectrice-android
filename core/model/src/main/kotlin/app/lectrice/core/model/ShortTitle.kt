package app.lectrice.core.model

import java.text.BreakIterator
import java.util.Locale

/** How long a title may be on the phone; the computer has room for 40. */
const val SHORT_TITLE_MAX = 28

/**
 * A book's name where there is little room: whole if it fits, else the part before a sign that divides it, else its first words.
 * The computer has the same rule; the core's `shared-cases/short-title.json` holds both to it. Lengths are counted in code points.
 * What is spoken gets the whole title.
 */
fun shortTitle(title: String, max: Int = SHORT_TITLE_MAX): String {
    val whole = title.trim()
    if (whole.codePointLength() <= max) return whole
    return mainPart(whole)?.takeIf { it.codePointLength() <= max } ?: beginning(whole, max)
}

/** The shortest part before a dividing sign that says enough. */
private fun mainPart(title: String): String? =
    DIVIDING_SIGN.findAll(title).map { title.substring(0, it.range.first).trimEnd() }.firstOrNull { it.codePointLength() >= ENOUGH }

private fun beginning(title: String, max: Int): String {
    val end = title.offsetByCodePoints(0, max - 1)
    val lastWord = if (title[end].isWhitespace()) end else title.substring(0, end).indexOfLast { it.isWhitespace() }.coerceAtLeast(0)
    val words = title.substring(0, lastWord).trimmedEnd()
    if (words.codePointLength() >= ENOUGH) return words + ELLIPSIS
    // Signs that are drawn as one stay together: a letter with its accent, an emoji made of several.
    val borders = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(title) }
    return title.substring(0, if (borders.isBoundary(end)) end else borders.preceding(end)).trimmedEnd() + ELLIPSIS
}

private fun String.trimmedEnd() = trimEnd { it.isWhitespace() || it == ',' || it == ';' }

private fun String.codePointLength(): Int = codePointCount(0, length)

/** Not the colon of a time, "10:30". */
private val DIVIDING_SIGN = Regex("""(?<![0-9]):|:(?![0-9])| - |–|—|\(""")
private const val ENOUGH = 8
private const val ELLIPSIS = "…"
