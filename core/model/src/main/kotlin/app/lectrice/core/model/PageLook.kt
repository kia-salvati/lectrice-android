package app.lectrice.core.model

import kotlin.math.roundToInt

/*
 * How the page looks. The ids are the names in a backup, which the computer writes and reads, too (contract of core 0.6, §4); they are
 * also what the phone stores.
 */

/** [theme]: the nearest one of the older versions, for a backup that one of them opens. */
enum class Paper(val id: String, val theme: ThemeSetting) {
    System("system", ThemeSetting.System),
    Light("light", ThemeSetting.Light),
    Cream("cream", ThemeSetting.Light),
    Dark("dark", ThemeSetting.Dark),
    Black("black", ThemeSetting.Black),
    Strong("strong", ThemeSetting.Light),
    StrongDark("strongDark", ThemeSetting.Dark);

    companion object {
        fun byId(id: String?): Paper? = entries.firstOrNull { it.id == id }

        /** The paper that looks as the theme did. */
        fun of(theme: ThemeSetting): Paper = when (theme) {
            ThemeSetting.System -> System
            ThemeSetting.Light -> Light
            ThemeSetting.Dark -> Dark
            ThemeSetting.Black -> Black
        }
    }
}

enum class Letters(val id: String) {
    Usual("usual"), Clear("clear"), Dyslexic("dyslexic");

    companion object {
        fun byId(id: String?): Letters? = entries.firstOrNull { it.id == id }
    }
}

/** [height]: of a line of text, in letter sizes. */
enum class Lines(val id: String, val height: Float) {
    Usual("usual", 1.68f), Wide("wide", 1.95f), Wider("wider", 2.2f);

    companion object {
        fun byId(id: String?): Lines? = entries.firstOrNull { it.id == id }
    }
}

/** What is added between letters and between words, in letter sizes. */
enum class Spacing(val id: String, val letters: Float, val words: Float) {
    Usual("usual", 0f, 0f), Wide("wide", 0.03f, 0.1f), Wider("wider", 0.06f, 0.2f);

    companion object {
        fun byId(id: String?): Spacing? = entries.firstOrNull { it.id == id }
    }
}

/** [marginDp]: on each side of the text. [maxTextDp]: the longest line, on a phone on its side or a tablet. */
enum class ColumnWidth(val id: String, val marginDp: Int, val maxTextDp: Int) {
    Usual("usual", 16, 640), Narrow("narrow", 28, 520), Wide("wide", 8, 800);

    companion object {
        fun byId(id: String?): ColumnWidth? = entries.firstOrNull { it.id == id }
    }
}

/** Who changes nothing sees the page of version 0.2. */
data class PageLook(
    val paper: Paper = Paper.System,
    val letters: Letters = Letters.Usual,
    val lines: Lines = Lines.Usual,
    val spacing: Spacing = Spacing.Usual,
    val width: ColumnWidth = ColumnWidth.Usual,
    /** The paragraphs that aren't read are paler. */
    val quietOthers: Boolean = false,
)

/** One press for letters, lines, spacing and width. Size, paper and quiet stay. */
enum class ReadyPage(private val letters: Letters, private val lines: Lines, private val spacing: Spacing, private val width: ColumnWidth) {
    Usual(Letters.Usual, Lines.Usual, Spacing.Usual, ColumnWidth.Usual),
    Airy(Letters.Usual, Lines.Wide, Spacing.Wide, ColumnWidth.Narrow),
    ClearLetters(Letters.Clear, Lines.Wide, Spacing.Usual, ColumnWidth.Usual);

    fun on(look: PageLook): PageLook = look.copy(letters = letters, lines = lines, spacing = spacing, width = width)

    companion object {
        /** Null when single things were changed. */
        fun of(look: PageLook): ReadyPage? = entries.firstOrNull { it.on(look) == look }
    }
}

/** Reader text sizes: paragraph sp; headings scale by the same factor. */
enum class TextSize(val paragraphSp: Int) {
    S(15), M(17), L(19), XL(22), XXL(26), XXXL(32), Largest(38);

    /** Relative to the default L, for headings and other reader text. */
    val scale: Float get() = paragraphSp / L.paragraphSp.toFloat()

    val percent: Int get() = (scale * 100).roundToInt()

    /** One step down; the smallest stays. */
    fun smaller(): TextSize = entries[(ordinal - 1).coerceAtLeast(0)]

    /** One step up; the largest stays. */
    fun larger(): TextSize = entries[(ordinal + 1).coerceAtMost(entries.lastIndex)]

    companion object {
        val DEFAULT = L

        fun nearest(sp: Int): TextSize = nearest(sp.toFloat())

        fun nearest(sp: Float): TextSize = entries.minBy { kotlin.math.abs(it.paragraphSp - sp) }
    }
}

/** What the page's sheet and Settings change. It shows at once in the open book. */
interface PageLookActions {
    fun setTextSize(size: TextSize)
    fun setLook(look: PageLook)
    fun setKeepScreenOn(on: Boolean)
}

class StoredPageLook(private val settings: SettingsStore) : PageLookActions {
    override fun setTextSize(size: TextSize) = settings.update { it.copy(textSize = size) }
    override fun setLook(look: PageLook) = settings.update { it.copy(look = look) }
    override fun setKeepScreenOn(on: Boolean) = settings.update { it.copy(keepScreenOn = on) }
}
