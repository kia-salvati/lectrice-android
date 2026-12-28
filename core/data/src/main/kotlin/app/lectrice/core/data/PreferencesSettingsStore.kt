package app.lectrice.core.data

import android.content.Context
import android.content.SharedPreferences
import app.lectrice.core.model.AppSettings
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.ColumnWidth
import app.lectrice.core.model.ComputerSettings
import app.lectrice.core.model.Letters
import app.lectrice.core.model.Lines
import app.lectrice.core.model.PageLook
import app.lectrice.core.model.Paper
import app.lectrice.core.model.PauseStyle
import app.lectrice.core.model.PlaybackSpeed
import app.lectrice.core.model.ReadAheadMinutes
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.SettingsStore
import app.lectrice.core.model.Spacing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Settings in two small `SharedPreferences` files (a few keys; DataStore isn't worth a dependency here): `settings`
 * (app-wide) and `books` (everything keyed by a book's id). Reads once at start; every update writes asynchronously
 * (`apply`) and publishes the new value at once.
 */
class PreferencesSettingsStore(context: Context) : SettingsStore {
    private val prefs: SharedPreferences = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val books: SharedPreferences = context.getSharedPreferences(BOOKS_FILE, Context.MODE_PRIVATE)

    init {
        moveBookSpeeds()
    }

    private val state = MutableStateFlow(read())

    override val settings: StateFlow<AppSettings> = state.asStateFlow()

    @Synchronized
    override fun update(change: (AppSettings) -> AppSettings) {
        val next = change(state.value)
        if (next == state.value) return
        write(next)
        state.value = next
    }

    override fun audioSource(documentId: String): AudioSource =
        AudioSource.entries.firstOrNull { it.name == books.getString(SOURCE_PREFIX + documentId, null) } ?: AudioSource.Generated

    override fun setAudioSource(documentId: String, source: AudioSource) = books.edit().putString(SOURCE_PREFIX + documentId, source.name).apply()

    override fun isSlowTipShown(documentId: String): Boolean = books.getBoolean(SLOW_TIP_PREFIX + documentId, false)

    override fun setSlowTipShown(documentId: String) = books.edit().putBoolean(SLOW_TIP_PREFIX + documentId, true).apply()

    override fun forgetBook(documentId: String) {
        books.edit().remove(VOICE_PREFIX + documentId).remove(SLOW_TIP_PREFIX + documentId).remove(SOURCE_PREFIX + documentId).apply()
    }

    /**
     * Until v0.1.0 each book had a speed of its own. The one of the book played last is what the user hears today, so it
     * becomes the speed of every book; without one, the old default stays. Saved before the old ones go, so a killed app
     * only does it again.
     */
    private fun moveBookSpeeds() {
        val old = books.all.keys.filter { it.startsWith(SPEED_PREFIX) }
        if (old.isEmpty()) return
        val lastPlayed = SPEED_PREFIX + books.getString(LAST_PLAYED, null)
        if (lastPlayed in old) prefs.edit().putInt(SPEED, books.getInt(lastPlayed, 0)).apply()
        books.edit().apply { old.forEach(::remove) }.apply()
    }

    private fun read(): AppSettings {
        val defaults = AppSettings()
        return AppSettings(
            textSize = enumOr(prefs.getString(TEXT_SIZE, null), defaults.textSize),
            look = readLook(defaults.look),
            keepScreenOn = prefs.getBoolean(KEEP_SCREEN_ON, defaults.keepScreenOn),
            voiceId = prefs.getString(VOICE, null) ?: defaults.voiceId,
            speed = PlaybackSpeed.fromStored(prefs.getInt(SPEED, defaults.speed.percent)),
            readAloud = ReadAloud(
                skippedBlocks = prefs.getBoolean(READ_SKIPPED, defaults.readAloud.skippedBlocks),
                footnotes = prefs.getBoolean(READ_FOOTNOTES, defaults.readAloud.footnotes),
            ),
            pauses = PauseStyle.byId(prefs.getString(PAUSES, null)) ?: defaults.pauses,
            stepBack = prefs.getBoolean(STEP_BACK, defaults.stepBack),
            readAhead = ReadAheadMinutes.fromMinutes(prefs.getInt(READ_AHEAD, defaults.readAhead.minutes)),
            sentenceOnLockScreen = prefs.getBoolean(LOCK_SENTENCE, defaults.sentenceOnLockScreen),
            listenOverLockScreen = prefs.getBoolean(LISTEN_OVER_LOCK, defaults.listenOverLockScreen),
            activeModelId = prefs.getString(ACTIVE_MODEL, null),
            threadsOverride = prefs.getInt(THREADS, 0).takeIf { it > 0 },
            firstRunDone = prefs.getBoolean(FIRST_RUN_DONE, false),
            lastPlayedDocumentId = books.getString(LAST_PLAYED, null),
            pillHintSeen = prefs.getBoolean(PILL_HINT, false),
            listenHintSeen = prefs.getBoolean(LISTEN_HINT, false),
            notificationAsked = prefs.getBoolean(NOTIFICATION_ASKED, false),
            ofComputer = ComputerSettings(stayAwake = knownBoolean(COMPUTER_STAY_AWAKE), letterKeys = knownBoolean(COMPUTER_LETTER_KEYS)),
        )
    }

    /** Until v0.2 there was only the theme. */
    private fun readLook(defaults: PageLook) = PageLook(
        paper = Paper.byId(prefs.getString(PAPER, null)) ?: Paper.of(enumOr(prefs.getString(THEME, null), defaults.paper.theme)),
        letters = Letters.byId(prefs.getString(LETTERS, null)) ?: defaults.letters,
        lines = Lines.byId(prefs.getString(LINES, null)) ?: defaults.lines,
        spacing = Spacing.byId(prefs.getString(SPACING, null)) ?: defaults.spacing,
        width = ColumnWidth.byId(prefs.getString(WIDTH, null)) ?: defaults.width,
        quietOthers = prefs.getBoolean(QUIET, defaults.quietOthers),
    )

    private fun write(settings: AppSettings) {
        prefs.edit()
            .putString(THEME, settings.look.paper.theme.name)
            .putString(TEXT_SIZE, settings.textSize.name)
            .putString(PAPER, settings.look.paper.id)
            .putString(LETTERS, settings.look.letters.id)
            .putString(LINES, settings.look.lines.id)
            .putString(SPACING, settings.look.spacing.id)
            .putString(WIDTH, settings.look.width.id)
            .putBoolean(QUIET, settings.look.quietOthers)
            .putBoolean(KEEP_SCREEN_ON, settings.keepScreenOn)
            .putString(VOICE, settings.voiceId)
            .putInt(SPEED, settings.speed.percent)
            .putBoolean(READ_SKIPPED, settings.readAloud.skippedBlocks)
            .putBoolean(READ_FOOTNOTES, settings.readAloud.footnotes)
            .putString(PAUSES, settings.pauses.id)
            .putBoolean(STEP_BACK, settings.stepBack)
            .putInt(READ_AHEAD, settings.readAhead.minutes)
            .putBoolean(LOCK_SENTENCE, settings.sentenceOnLockScreen)
            .putBoolean(LISTEN_OVER_LOCK, settings.listenOverLockScreen)
            .putString(ACTIVE_MODEL, settings.activeModelId)
            .putInt(THREADS, settings.threadsOverride ?: 0)
            .putBoolean(FIRST_RUN_DONE, settings.firstRunDone)
            .putBoolean(PILL_HINT, settings.pillHintSeen)
            .putBoolean(LISTEN_HINT, settings.listenHintSeen)
            .putBoolean(NOTIFICATION_ASKED, settings.notificationAsked)
            .putKnown(COMPUTER_STAY_AWAKE, settings.ofComputer.stayAwake)
            .putKnown(COMPUTER_LETTER_KEYS, settings.ofComputer.letterKeys)
            .apply()
        books.edit().putString(LAST_PLAYED, settings.lastPlayedDocumentId).apply()
    }

    private fun knownBoolean(key: String): Boolean? = if (prefs.contains(key)) prefs.getBoolean(key, false) else null

    private fun SharedPreferences.Editor.putKnown(key: String, value: Boolean?) = if (value == null) remove(key) else putBoolean(key, value)

    private inline fun <reified T : Enum<T>> enumOr(name: String?, default: T): T = enumValues<T>().firstOrNull { it.name == name } ?: default

    private companion object {
        const val FILE = "settings"
        const val BOOKS_FILE = "books"
        const val THEME = "theme"
        const val TEXT_SIZE = "textSize"
        const val PAPER = "paper"
        const val LETTERS = "letters"
        const val LINES = "lines"
        const val SPACING = "spacing"
        const val WIDTH = "width"
        const val QUIET = "quiet"
        const val KEEP_SCREEN_ON = "keepScreenOn"
        const val VOICE = "defaultVoice"
        const val SPEED = "defaultSpeed"
        const val READ_SKIPPED = "readSkipped"
        const val READ_FOOTNOTES = "readFootnotes"
        const val PAUSES = "pauses"
        const val STEP_BACK = "stepBack"
        const val READ_AHEAD = "readAhead"
        const val LOCK_SENTENCE = "lockScreenSentence"
        const val LISTEN_OVER_LOCK = "listenOverLock"
        const val ACTIVE_MODEL = "activeModel"
        const val THREADS = "threads"
        const val FIRST_RUN_DONE = "firstRunDone"
        const val LAST_PLAYED = "lastPlayedDocumentId"
        const val PILL_HINT = "hint.pill"
        const val LISTEN_HINT = "hint.listen"
        const val NOTIFICATION_ASKED = "notificationAsked"
        const val COMPUTER_STAY_AWAKE = "computer.stayAwake"
        const val COMPUTER_LETTER_KEYS = "computer.letterKeys"
        /** Until v0.1.0 each book had a voice of its own; only removed now. */
        const val VOICE_PREFIX = "voice."
        /** Only read once ([moveBookSpeeds]). */
        const val SPEED_PREFIX = "speed."
        const val SLOW_TIP_PREFIX = "slowTip."
        const val SOURCE_PREFIX = "source."
    }
}
