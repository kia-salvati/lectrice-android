package app.lectrice.core.model

/** The settings a backup holds. A device leaves out what it doesn't have (null). The computer writes the same ones. */
data class BackupSettings(
    val voiceId: String? = null,
    val speedPercent: Int? = null,
    val readSkipped: Boolean? = null,
    val readFootnotes: Boolean? = null,
    /** Pixels on the computer, sp here. */
    val textSize: Int? = null,
    /** "system", "light", "dark" or "black" (the phone's own). */
    val theme: String? = null,
    val stepBack: Boolean? = null,
) {
    /**
     * [here] with what the backup says. What is missing or makes no sense stays as it is. A voice the model in use lacks is
     * kept for a model that has it ([Voices.usable]).
     */
    fun applyTo(here: AppSettings): AppSettings = here.copy(
        voiceId = voiceId?.takeIf(String::isNotBlank) ?: here.voiceId,
        speed = speedPercent?.takeIf { it > 0 }?.let(PlaybackSpeed::fromPercent) ?: here.speed,
        readAloud = ReadAloud(skippedBlocks = readSkipped ?: here.readAloud.skippedBlocks, footnotes = readFootnotes ?: here.readAloud.footnotes),
        textSize = textSize?.let(TextSize::nearest) ?: here.textSize,
        theme = ThemeSetting.entries.firstOrNull { it.name.lowercase() == theme } ?: here.theme,
        stepBack = stepBack ?: here.stepBack,
    )

    companion object {
        fun of(settings: AppSettings) = BackupSettings(
            voiceId = settings.voiceId,
            speedPercent = settings.speed.percent,
            readSkipped = settings.readAloud.skippedBlocks,
            readFootnotes = settings.readAloud.footnotes,
            textSize = settings.textSize.paragraphSp,
            theme = settings.theme.name.lowercase(),
            stepBack = settings.stepBack,
        )
    }
}

/** What a new backup holds. Left out are books that can't be read or for which the file had no room: tell the reader. */
data class SavedBackup(
    /** Books of this phone that are in it. */
    val books: Int,
    val booksLeftOut: Int,
    /** The same for books that wait for their PDF. */
    val waitingLeftOut: Int,
)

enum class BackupDevice { Computer, Phone, Other }

/** What to show before anything is restored. */
data class BackupSummary(
    val createdAtEpochS: Long,
    val device: BackupDevice,
    val booksHere: Int,
    val booksMissing: Int,
    /** Entries of the file that can't be believed. */
    val booksSkipped: Int,
    val hasSettings: Boolean,
)

/** A backup that was read and not restored yet. It holds what was read, so a file that changes meanwhile changes nothing. */
class OpenedBackup(val summary: BackupSummary, val bytes: ByteArray)

data class RestoreReport(
    val booksUpdated: Int,
    val booksUnchanged: Int,
    /** They get their place, bookmarks and name when their PDF is added. */
    val booksWaiting: Int,
    /** There was no room for them to wait. */
    val booksLeftOut: Int,
    val booksSkipped: Int,
    val booksFailed: Int,
    val bookmarksLeftOut: Int,
    val openBookKeptPlace: Boolean,
    /** Null when they weren't asked for. The caller puts them to use ([BackupSettings.applyTo]). */
    val settings: BackupSettings?,
)

/** Files are named by a content URI from the system's dialogs. Every call may throw [LectriceError]. */
interface BackupRepository {
    /** Writes the backup to [uri]. A failure leaves no half file there. */
    suspend fun save(uri: String, settings: BackupSettings): SavedBackup

    /** `BackupInvalid`, `BackupTooNew` or `FileUnreadable` when it can't be used. Changes nothing. */
    suspend fun open(uri: String): OpenedBackup

    /** Deletes nothing, and twice is the same as once. [openBookId]: the book in the player keeps its place. */
    suspend fun restore(backup: OpenedBackup, withSettings: Boolean, openBookId: String?): RestoreReport
}
