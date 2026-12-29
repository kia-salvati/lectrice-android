package app.lectrice.core.designsystem

import android.content.res.Resources
import android.graphics.Typeface
import android.graphics.fonts.Font
import androidx.annotation.FontRes
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import app.lectrice.core.model.Letters
import app.lectrice.core.model.Lines
import app.lectrice.core.model.PageLook
import app.lectrice.core.model.Spacing

/**
 * Turns the styles of everything that is read into the chosen look. With the usual look they come back unchanged. Code, buttons and menus
 * don't go through it.
 */
@Immutable
class ReadingLetters internal constructor(
    letters: Letters,
    lines: Lines,
    private val spacing: Spacing,
    /** Null: the style's own. */
    private val family: ((bold: Boolean, italic: Boolean) -> FontFamily)?,
) {
    /** OpenDyslexic is wide: shown smaller, with more room between the lines for letters of that size. */
    private val sizeFactor = if (letters == Letters.Dyslexic) DYSLEXIC_SIZE else 1f
    private val lineFactor = lines.height / Lines.Usual.height * if (letters == Letters.Dyslexic) DYSLEXIC_SIZE * DYSLEXIC_LINES else 1f

    /** For [spaceWords]. Null: nothing to do. */
    val wordSpacing = if (spacing == Spacing.Usual) null else (spacing.letters + spacing.words).em

    fun of(style: TextStyle): TextStyle {
        val family = family?.invoke((style.fontWeight ?: FontWeight.Normal) >= FontWeight.SemiBold, style.fontStyle == FontStyle.Italic) ?: style.fontFamily
        return style.copy(
            fontFamily = family,
            fontSize = if (sizeFactor == 1f) style.fontSize else style.fontSize * sizeFactor,
            lineHeight = if (lineFactor == 1f) style.lineHeight else style.lineHeight * lineFactor,
            letterSpacing = if (spacing == Spacing.Usual) style.letterSpacing else spacing.letters.em,
        )
    }

    private companion object {
        const val DYSLEXIC_SIZE = 0.88f
        const val DYSLEXIC_LINES = 1.15f
    }
}

@Composable
fun rememberReadingLetters(look: PageLook): ReadingLetters {
    val resources = LocalResources.current
    return remember(look.letters, look.lines, look.spacing, resources) {
        val files = look.letters.files()
        ReadingLetters(look.letters, look.lines, look.spacing, files?.let { { bold, italic -> it.family(resources, bold, italic) } })
    }
}

/**
 * Compose has nothing for the room between words, so each space gets a span with this one instead of [TextStyle.letterSpacing]. The time that Android
 * needs grows much faster than their number: a paragraph of more than [MOST_SPACED] keeps its usual room between words, or the app would stand still.
 */
fun AnnotatedString.Builder.spaceWords(spacing: TextUnit?) {
    if (spacing == null) return
    val text = toAnnotatedString().text
    if (text.count { it == ' ' } > MOST_SPACED) return
    val style = SpanStyle(letterSpacing = spacing)
    text.forEachIndexed { at, letter -> if (letter == ' ') addStyle(style, at, at + 1) }
}

/** Several pages of a book without a new paragraph. */
private const val MOST_SPACED = 1_500

/** Some words as the page of a book shows them, where there is no book. */
@Composable
fun ReadingSample(text: String, letters: ReadingLetters, style: TextStyle, modifier: Modifier = Modifier, color: Color = LectriceTheme.colors.fg, maxLines: Int = Int.MAX_VALUE) {
    val spaced = remember(text, letters) { AnnotatedString.Builder(text).apply { spaceWords(letters.wordSpacing) }.toAnnotatedString() }
    BasicText(spaced, modifier, letters.of(style).copy(color = color), maxLines = maxLines)
}

private class LetterFiles(@param:FontRes val regular: Int, @param:FontRes val italic: Int, @param:FontRes val bold: Int, @param:FontRes val boldItalic: Int)

private fun Letters.files(): LetterFiles? = when (this) {
    Letters.Usual -> null
    Letters.Clear -> LetterFiles(R.font.atkinson_hyperlegible_regular, R.font.atkinson_hyperlegible_italic, R.font.atkinson_hyperlegible_bold, R.font.atkinson_hyperlegible_bold_italic)
    Letters.Dyslexic -> LetterFiles(R.font.opendyslexic_regular, R.font.opendyslexic_italic, R.font.opendyslexic_bold, R.font.opendyslexic_bold_italic)
}

/** Each file is opened once per process. Main thread. */
private val opened = HashMap<Int, FontFamily>()

private fun LetterFiles.family(resources: Resources, isBold: Boolean, isItalic: Boolean): FontFamily {
    val file = if (isBold) (if (isItalic) boldItalic else bold) else if (isItalic) italic else regular
    return opened.getOrPut(file) { FontFamily(typeface(resources, file)) }
}

/** Signs that the font lacks come from the phone's serif, as on the usual page; Compose's own fonts would take them from the sans. */
private fun typeface(resources: Resources, @FontRes file: Int): Typeface {
    val font = android.graphics.fonts.FontFamily.Builder(Font.Builder(resources, file).build()).build()
    return Typeface.CustomFallbackBuilder(font).setSystemFallback(USUAL_LETTERS).build()
}

private const val USUAL_LETTERS = "serif"
