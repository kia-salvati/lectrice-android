package app.lectrice.core.data

import android.content.ContextWrapper
import android.content.SharedPreferences
import app.lectrice.core.model.PlaybackSpeed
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
    fun `the speed stays each book's own`() {
        store().setBookSpeed("a", PlaybackSpeed.X1_5)

        assertEquals(listOf(PlaybackSpeed.X1_5, PlaybackSpeed.X1), listOf("a", "b").map(store()::bookSpeed))
        store().forgetBook("a")
        assertEquals(PlaybackSpeed.X1, store().bookSpeed("a"))
    }
}

/** Keeps its preferences in memory, by file name. */
private class Phone : ContextWrapper(null) {
    private val files = mutableMapOf<String, MemoryPreferences>()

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
