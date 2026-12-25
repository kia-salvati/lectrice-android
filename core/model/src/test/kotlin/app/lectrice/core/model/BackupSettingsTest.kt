package app.lectrice.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class BackupSettingsTest {
    @Test
    fun `what one phone writes is what another one gets`() {
        val old = AppSettings(
            look = PageLook(Paper.StrongDark, Letters.Dyslexic, Lines.Wider, Spacing.Wide, ColumnWidth.Narrow, quietOthers = true),
            keepScreenOn = true,
            textSize = TextSize.Largest,
            voiceId = "bf_emma",
            speed = PlaybackSpeed.fromPercent(110),
            readAloud = ReadAloud(skippedBlocks = true, footnotes = true),
            stepBack = false,
        )
        assertEquals(old, BackupSettings.of(old).applyTo(AppSettings()))
        assertEquals("the other settings stay", 20, BackupSettings.of(old).applyTo(AppSettings(readAhead = ReadAheadMinutes.Twenty)).readAhead.minutes)
    }

    @Test
    fun `what is missing or makes no sense stays as it is here`() {
        val here = AppSettings(look = PageLook(Paper.Dark, Letters.Clear), keepScreenOn = true, textSize = TextSize.S, voiceId = "af_bella", speed = PlaybackSpeed.MAX, stepBack = false)
        assertEquals(here, BackupSettings().applyTo(here))
        assertEquals(here, BackupSettings(voiceId = " ", speedPercent = 0, theme = "purple", page = BackupPage(paper = "pink", letters = "", lines = "usually")).applyTo(here))
    }

    @Test
    fun `an older version finds the nearest theme, and a backup of one brings its paper`() {
        val themes = Paper.entries.associateWith { BackupSettings.of(AppSettings(look = PageLook(it))).theme }
        val expected = mapOf(
            Paper.System to "system", Paper.Light to "light", Paper.Cream to "light", Paper.Dark to "dark", Paper.Black to "black",
            Paper.Strong to "light", Paper.StrongDark to "dark",
        )
        assertEquals(expected, themes)
        val here = AppSettings(look = PageLook(Paper.Cream, Letters.Clear))
        assertEquals(PageLook(Paper.Black, Letters.Clear), BackupSettings(theme = "black").applyTo(here).look)
        assertEquals("the paper counts", Paper.Cream, BackupSettings(theme = "light", page = BackupPage(paper = "cream")).applyTo(AppSettings()).look.paper)
    }

    @Test
    fun `the computer's own switches go through the phone and into its backup as they were`() {
        val fromComputer = BackupSettings(speedPercent = 110, stayAwake = false, letterKeys = true)
        val phone = fromComputer.applyTo(AppSettings())
        assertEquals(false to true, BackupSettings.of(phone).run { stayAwake to letterKeys })
        assertEquals("a backup without them says nothing about them", phone, BackupSettings(speedPercent = 110).applyTo(phone))
        assertEquals("nobody has told the phone", null to null, BackupSettings.of(AppSettings()).run { stayAwake to letterKeys })
    }

    @Test
    fun `sizes and speeds of the computer go to the nearest step of the phone`() {
        val sizes = listOf(8, 15, 18, 19, 32, 38).map { BackupSettings(textSize = it).applyTo(AppSettings()).textSize }
        assertEquals(listOf(TextSize.S, TextSize.S, TextSize.M, TextSize.L, TextSize.XXXL, TextSize.Largest), sizes)
        assertEquals(110, BackupSettings(speedPercent = 112).applyTo(AppSettings()).speed.percent)
    }
}
