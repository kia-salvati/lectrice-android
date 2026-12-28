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
            pauses = PauseStyle.Long,
        )
        assertEquals(old, BackupSettings.of(old).applyTo(AppSettings()))
        assertEquals("the other settings stay", 20, BackupSettings.of(old).applyTo(AppSettings(readAhead = ReadAheadMinutes.Twenty)).readAhead.minutes)
    }

    @Test
    fun `what is missing or makes no sense stays as it is here`() {
        val here = AppSettings(look = PageLook(Paper.Dark, Letters.Clear), keepScreenOn = true, textSize = TextSize.S, voiceId = "af_bella", speed = PlaybackSpeed.MAX, stepBack = false, pauses = PauseStyle.Short)
        assertEquals(here, BackupSettings().applyTo(here))
        assertEquals(here, BackupSettings(voiceId = " ", speedPercent = 0, theme = "purple", page = BackupPage(paper = "pink", letters = "", lines = "usually")).applyTo(here))
    }

    @Test
    fun `a value that this version doesn't know costs only itself`() {
        val here = AppSettings(look = PageLook(Paper.Dark, Letters.Clear, Lines.Wide), keepScreenOn = true, pauses = PauseStyle.Long)
        val page = BackupPage(paper = "sepia", letters = "dyslexic", lines = "widest", spacing = "wide", width = "narrow", quiet = true, screenOn = false)
        val look = PageLook(Paper.Light, Letters.Dyslexic, Lines.Wide, Spacing.Wide, ColumnWidth.Narrow, quietOthers = true)
        assertEquals("the paper by its nearest one", here.copy(look = look, keepScreenOn = false), BackupSettings(theme = "light", page = page).applyTo(here))
    }

    @Test
    fun `a backup of version 0_2 changes only the paper of the page, and no pauses`() {
        val here = AppSettings(look = PageLook(Paper.Cream, Letters.Clear), keepScreenOn = true, pauses = PauseStyle.Long)
        assertEquals(here.copy(look = PageLook(Paper.Black, Letters.Clear), stepBack = false), BackupSettings(theme = "black", stepBack = false).applyTo(here))
    }

    @Test
    fun `a computer has no screen that is kept on, so the phone's own switch stays`() {
        val fromComputer = BackupSettings(theme = "light", page = BackupPage("cream", "usual", "wide", "usual", "usual", quiet = false), pauses = PauseStyle.Short)
        for (isOn in listOf(true, false)) {
            val phone = fromComputer.applyTo(AppSettings(keepScreenOn = isOn))
            assertEquals(AppSettings(look = PageLook(Paper.Cream, lines = Lines.Wide), keepScreenOn = isOn, pauses = PauseStyle.Short), phone)
            assertEquals("and goes into its own backup", isOn, BackupSettings.of(phone).page?.screenOn)
        }
    }

    @Test
    fun `older versions read the nearest theme of each paper`() {
        val themes = Paper.entries.associate { it.id to BackupSettings.of(AppSettings(look = PageLook(it))).theme }
        val nearest = mapOf("system" to "system", "light" to "light", "cream" to "light", "dark" to "dark", "black" to "black", "strong" to "light", "strongDark" to "dark")
        assertEquals(nearest, themes)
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
