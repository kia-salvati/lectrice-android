package app.lectrice.core.data

import android.content.ContextWrapper
import android.content.SharedPreferences
import app.lectrice.core.model.ColumnWidth
import app.lectrice.core.model.ComputerSettings
import app.lectrice.core.model.Letters
import app.lectrice.core.model.Lines
import app.lectrice.core.model.PageLook
import app.lectrice.core.model.Paper
import app.lectrice.core.model.PauseStyle
import app.lectrice.core.model.PlaybackSpeed
import app.lectrice.core.model.Spacing
import app.lectrice.core.model.TextSize
import app.lectrice.core.model.Voices
import org.junit.Assert.assertEquals
import org.junit.Test

class PreferencesSettingsStoreTest {
    private val phone = Phone()

    /** What the next start of the app reads. */
    private fun store() = PreferencesSettingsStore(phone)

    @Test
    fun `the voice picked last is kept for every book and after a restart`() {
        assertEquals(Voices.DEFAULT_VOICE_ID, store().settings.value.voiceId)

        store().update { it.copy(voiceId = "bf_emma") }

        assertEquals("bf_emma", store().settings.value.voiceId)
        store().forgetBook("a book")
        assertEquals("bf_emma", store().settings.value.voiceId)
    }

    @Test
    fun `the speed set last is kept for every book and after a restart`() {
        assertEquals(PlaybackSpeed.X1, store().settings.value.speed)

        store().update { it.copy(speed = PlaybackSpeed.fromPercent(110)) }

        assertEquals(110, store().settings.value.speed.percent)
        store().forgetBook("a book")
        assertEquals(110, store().settings.value.speed.percent)
    }

    @Test
    fun `the step back after a pause is on until it is turned off`() {
        assertEquals(true, store().settings.value.stepBack)
        store().update { it.copy(stepBack = false) }
        assertEquals(false, store().settings.value.stepBack)
    }

    @Test
    fun `the pauses are Natural until somebody chooses others, also after an update`() {
        phone.settings.edit().putInt("defaultSpeed", 125).putBoolean("firstRunDone", true).apply()
        assertEquals(PauseStyle.Natural, store().settings.value.pauses)
        for (style in PauseStyle.entries) {
            store().update { it.copy(pauses = style) }
            assertEquals(style, store().settings.value.pauses)
        }
        store().update { it.copy(stepBack = false) }
        phone.settings.edit().putString("pauses", "endless").apply()
        assertEquals("a value of a later version costs only itself", Triple(PauseStyle.Natural, false, 125), store().settings.value.run { Triple(pauses, stepBack, speed.percent) })
    }

    @Test
    fun `the computer's switches are kept as a backup told them, also that nobody did`() {
        assertEquals(ComputerSettings(), store().settings.value.ofComputer)
        store().update { it.copy(ofComputer = ComputerSettings(stayAwake = false)) }
        assertEquals(ComputerSettings(stayAwake = false, letterKeys = null), store().settings.value.ofComputer)
    }

    @Test
    fun `the look of the page is kept after a restart, and an older version would find the nearest theme`() {
        assertEquals(PageLook() to false, store().settings.value.run { look to keepScreenOn })
        val look = PageLook(Paper.StrongDark, Letters.Clear, Lines.Wide, Spacing.Wider, ColumnWidth.Wide, quietOthers = true)

        store().update { it.copy(look = look, keepScreenOn = true, textSize = TextSize.Largest) }

        assertEquals(Triple(look, true, TextSize.Largest), store().settings.value.run { Triple(this.look, keepScreenOn, textSize) })
        assertEquals("Dark", phone.settings.getString("theme", null))
    }

    @Test
    fun `the theme and the size of an older version stay as they were`() {
        val papers = listOf("System", "Light", "Dark", "Black", "Purple").map { theme ->
            phone.settings.edit().putString("theme", theme).putString("textSize", "XXL").apply()
            store().settings.value.look.paper
        }
        assertEquals(listOf(Paper.System, Paper.Light, Paper.Dark, Paper.Black, Paper.System), papers)
        assertEquals(TextSize.XXL, store().settings.value.textSize)
    }

    @Test
    fun `an old speed stays the same, and one off the grid goes to the nearest step`() {
        val speeds = mapOf(75 to 75, 125 to 125, 200 to 200, 112 to 110, 900 to 200, 0 to 100).mapValues { (saved, _) ->
            phone.settings.edit().putInt("defaultSpeed", saved).apply()
            store().settings.value.speed.percent
        }
        assertEquals(mapOf(75 to 75, 125 to 125, 200 to 200, 112 to 110, 900 to 200, 0 to 100), speeds)
    }

    @Test
    fun `the speed of the book played last becomes the speed of every book`() {
        phone.settings.edit().putInt("defaultSpeed", 100).apply()
        phone.books.edit().putInt("speed.a", 150).putInt("speed.b", 175).putString("lastPlayedDocumentId", "b").putBoolean("slowTip.a", true).apply()

        assertEquals(175, store().settings.value.speed.percent)

        assertEquals(setOf("lastPlayedDocumentId", "slowTip.a"), phone.books.all.keys)
        store().update { it.copy(speed = PlaybackSpeed.fromPercent(105)) }
        assertEquals("only moved once", 105, store().settings.value.speed.percent)
    }

    @Test
    fun `without a speed of the book played last, the default stays`() {
        phone.settings.edit().putInt("defaultSpeed", 125).apply()
        phone.books.edit().putInt("speed.a", 150).putString("lastPlayedDocumentId", "b").apply()

        assertEquals(125, store().settings.value.speed.percent)
        assertEquals(setOf("lastPlayedDocumentId"), phone.books.all.keys)
    }
}

/** Keeps its preferences in memory, by file name. */
private class Phone : ContextWrapper(null) {
    private val files = mutableMapOf<String, MemoryPreferences>()
    val settings get() = getSharedPreferences("settings", MODE_PRIVATE)
    val books get() = getSharedPreferences("books", MODE_PRIVATE)

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = files.getOrPut(name) { MemoryPreferences() }
}

private class MemoryPreferences : SharedPreferences, SharedPreferences.Editor {
    private val values = mutableMapOf<String, Any?>()

    override fun edit() = this
    override fun contains(key: String) = key in values
    override fun getAll() = values
    override fun getString(key: String, default: String?) = values[key] as String? ?: default
    override fun getInt(key: String, default: Int) = values[key] as Int? ?: default
    override fun getBoolean(key: String, default: Boolean) = values[key] as Boolean? ?: default
    override fun getLong(key: String, default: Long) = values[key] as Long? ?: default
    override fun getFloat(key: String, default: Float) = values[key] as Float? ?: default
    override fun getStringSet(key: String, default: Set<String>?): Set<String>? = error("not used")
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun putString(key: String, value: String?) = apply { values[key] = value }
    override fun putInt(key: String, value: Int) = apply { values[key] = value }
    override fun putBoolean(key: String, value: Boolean) = apply { values[key] = value }
    override fun putLong(key: String, value: Long) = apply { values[key] = value }
    override fun putFloat(key: String, value: Float) = apply { values[key] = value }
    override fun putStringSet(key: String, value: Set<String>?) = error("not used")
    override fun remove(key: String) = apply { values.remove(key) }
    override fun clear() = apply { values.clear() }
    override fun commit() = true
    override fun apply() = Unit
}
