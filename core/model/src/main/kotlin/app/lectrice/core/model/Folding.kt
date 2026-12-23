package app.lectrice.core.model

import java.text.Normalizer

/** A place in a text; [end] is one past its last character. */
data class TextSpan(val start: Int, val end: Int)

/**
 * Text as the search compares it: small letters, no accents, plain quotes and dashes, one space for any gap. The core has its own
 * (`lectrice-domain/src/search.rs`), which decides what is found in the text; this one is for chapter titles and for marking the
 * words on the page, as `frontend/src/utils/fold.ts` does.
 */
object Folding {
    /** Left out as if it weren't there: a mark for "nothing to read here" in a text that must keep its positions. */
    const val SKIPPED = '\u00AD'

    private const val INVISIBLE = "\u00AD\u200B\u200C\u200D\u2060\uFEFF"
    private val PLAIN: Map<Char, Char> = listOf('\'' to "‘’‚‛′", '"' to "“”„‟«»″", '-' to "‐‑‒–—―−")
        .flatMap { (plain, signs) -> signs.map { it to plain } }.toMap()

    private class Folded(capacity: Int) {
        val text = StringBuilder(capacity)

        /** Where each folded character comes from in the original: its start, and the end of what it stands for. */
        var starts = IntArray(capacity)
        var ends = IntArray(capacity)

        fun add(char: Char, start: Int, end: Int) {
            if (text.length == starts.size) {
                val size = maxOf(starts.size * 2, 16)
                starts = starts.copyOf(size)
                ends = ends.copyOf(size)
            }
            starts[text.length] = start
            ends[text.length] = end
            text.append(char)
        }
    }

    fun query(text: String): String = fold(text).text.trim().toString()

    /** The places of the [foldedQuery] in [text], as positions in [text]; the first [limit] of them. */
    fun find(text: String, foldedQuery: String, limit: Int = Int.MAX_VALUE): List<TextSpan> {
        if (foldedQuery.isEmpty()) return emptyList()
        val folded = fold(text)
        val spans = mutableListOf<TextSpan>()
        var at = folded.text.indexOf(foldedQuery)
        while (at >= 0 && spans.size < limit) {
            spans += TextSpan(folded.starts[at], folded.ends[at + foldedQuery.length - 1])
            at = folded.text.indexOf(foldedQuery, at + foldedQuery.length)
        }
        return spans
    }

    private fun fold(original: String): Folded {
        val folded = Folded(original.length)
        var endsWithSpace = true
        var at = 0
        while (at < original.length) {
            val start = at
            val codePoint = original.codePointAt(at)
            at += Character.charCount(codePoint)
            val char = original[start]
            if (char in INVISIBLE) continue
            if (char.isWhitespace()) {
                if (!endsWithSpace) folded.add(' ', start, at)
                endsWithSpace = true
                continue
            }
            val plain = plain(original, start, at)
            // An accent written as a sign of its own belongs to the letter before it.
            if (plain.isEmpty()) {
                if (folded.text.isNotEmpty()) folded.ends[folded.text.length - 1] = at
                continue
            }
            plain.forEach { folded.add(it, start, at) }
            endsWithSpace = plain.endsWith(' ')
        }
        return folded
    }

    private fun plain(original: String, start: Int, end: Int): String {
        val char = original[start]
        // Nearly every letter of an English book, and by far the slowest step for the others.
        if (char.code < ASCII_END) return char.lowercaseChar().toString()
        val sign = PLAIN[char]?.toString() ?: original.substring(start, end)
        return withoutMarks(withoutMarks(Normalizer.normalize(sign, Normalizer.Form.NFKD)).lowercase())
    }

    private fun withoutMarks(text: String): String = text.filterNot { it.category in MARKS }

    private val MARKS = setOf(CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK, CharCategory.ENCLOSING_MARK)
    private const val ASCII_END = 128
}
