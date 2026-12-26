package app.lectrice.core.model

import java.io.File

/** A file of `shared-cases/` in the core's repo, run by both apps (`core/model/build.gradle.kts` finds the folder). */
internal fun sharedCases(name: String): Map<String, Any?> {
    val folder = checkNotNull(System.getProperty("lectrice.sharedCases")) { "run through Gradle, which knows where the core's shared-cases are" }
    @Suppress("UNCHECKED_CAST")
    return JsonReader(File(folder, name).readText()).value() as Map<String, Any?>
}

@Suppress("UNCHECKED_CAST")
internal fun cases(file: Map<String, Any?>, name: String = "cases") = file.getValue(name) as List<Map<String, Any?>>

internal fun Any?.int(): Int = (this as Double).toInt()

/** The JVM tests have no JSON parser of their own (`org.json` is only a stub there); the case files need no more than this. */
private class JsonReader(private val text: String) {
    private var at = 0

    fun value(): Any? = when (peek()) {
        '{' -> buildMap { items('{', '}') { put(string(), run { take(':'); value() }) } }
        '[' -> buildList { items('[', ']') { add(value()) } }
        '"' -> string()
        else -> when (val word = word()) {
            "null" -> null
            "true", "false" -> word.toBoolean()
            else -> word.toDouble()
        }
    }

    private fun peek(): Char {
        while (text[at].isWhitespace()) at++
        return text[at]
    }

    private fun take(expected: Char) {
        check(peek() == expected) { "expected $expected at $at" }
        at++
    }

    private fun items(open: Char, close: Char, item: () -> Unit) {
        take(open)
        while (peek() != close) {
            item()
            if (peek() != close) take(',')
        }
        take(close)
    }

    private fun word(): String = text.substring(at).takeWhile { it.isLetterOrDigit() || it in "+-." }.also { at += it.length }

    private fun string(): String {
        take('"')
        return buildString {
            while (text[at] != '"') {
                if (text[at] == '\\') check(text[++at] == '"') { "of the escapes only \\\" is supported" }
                append(text[at++])
            }
            at++
        }
    }
}
