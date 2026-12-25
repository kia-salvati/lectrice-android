package app.lectrice.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The names and numbers that phone and computer share (contract of core 0.6, §4; spec of the page, §2.2). */
class PageLookTest {
    @Test
    fun `the values have the names of the contract, the usual one first but for the width`() {
        assertEquals(listOf("system", "light", "cream", "dark", "black", "strong", "strongDark"), Paper.entries.map { it.id })
        assertEquals(listOf("usual", "clear", "dyslexic"), Letters.entries.map { it.id })
        assertEquals(listOf("usual", "wide", "wider"), Lines.entries.map { it.id })
        assertEquals(listOf("usual", "wide", "wider"), Spacing.entries.map { it.id })
        assertEquals(listOf("usual", "narrow", "wide"), ColumnWidth.entries.map { it.id })
    }

    @Test
    fun `the numbers are those of the spec`() {
        assertEquals(listOf(1.68f, 1.95f, 2.2f), Lines.entries.map { it.height })
        assertEquals(listOf(0f to 0f, 0.03f to 0.1f, 0.06f to 0.2f), Spacing.entries.map { it.letters to it.words })
        assertEquals(listOf(16 to 640, 28 to 520, 8 to 800), ColumnWidth.entries.map { it.marginDp to it.maxTextDp })
        assertEquals(listOf(15, 17, 19, 22, 26, 32, 38), TextSize.entries.map { it.paragraphSp })
        assertEquals(listOf(79, 89, 100, 116, 137, 168, 200), TextSize.entries.map { it.percent })
    }

    @Test
    fun `a ready page changes neither paper nor quiet, and none is marked after a single change`() {
        val mine = PageLook(paper = Paper.Cream, quietOthers = true)
        assertEquals(ReadyPage.Usual, ReadyPage.of(mine))
        val airy = ReadyPage.Airy.on(mine)
        assertEquals(PageLook(Paper.Cream, Letters.Usual, Lines.Wide, Spacing.Wide, ColumnWidth.Narrow, quietOthers = true), airy)
        assertEquals(ReadyPage.Airy, ReadyPage.of(airy))
        assertEquals(PageLook(Paper.Cream, Letters.Clear, Lines.Wide, quietOthers = true), ReadyPage.ClearLetters.on(airy))
        assertNull(ReadyPage.of(airy.copy(spacing = Spacing.Wider)))
    }

    @Test
    fun `smaller and larger go one step and stop at the ends`() {
        assertEquals(TextSize.XL to TextSize.M, TextSize.L.larger() to TextSize.L.smaller())
        assertEquals(TextSize.Largest to TextSize.S, TextSize.Largest.larger() to TextSize.S.smaller())
    }
}
