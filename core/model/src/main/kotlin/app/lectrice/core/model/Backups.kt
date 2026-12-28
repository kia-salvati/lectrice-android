package app.lectrice.core.model

/** The settings a backup holds. A device leaves out what it doesn't have (null). The computer writes the same ones. */
data class BackupSettings(
    val voiceId: String? = null,
    val speedPercent: Int? = null,
    val readSkipped: Boolean? = null,
    val readFootnotes: Boolean? = null,
    /** Pixels on the computer, sp here. */
    val textSize: Int? = null,
    /** "system", "light", "dark" or "black" (the phone's own): the nearest one to [BackupPage.paper], for older versions. */
    val theme: String? = null,
    val page: BackupPage? = null,
    val stepBack: Boolean? = null,
    /** The computer's own, like the next one ([ComputerSettings]). */
    val stayAwake: Boolean? = null,
    val letterKeys: Boolean? = null,
    val pauses: PauseStyle? = null,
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
        look = lookOn(here.look),
        keepScreenOn = page?.screenOn ?: here.keepScreenOn,
        stepBack = stepBack ?: here.stepBack,
        pauses = pauses ?: here.pauses,
        ofComputer = ComputerSettings(stayAwake = stayAwake ?: here.ofComputer.stayAwake, letterKeys = letterKeys ?: here.ofComputer.letterKeys),
    )

    /** The paper itself counts, and the theme only in a backup of an older version. */
    private fun lookOn(here: PageLook): PageLook = here.copy(
        paper = Paper.byId(page?.paper) ?: ThemeSetting.entries.firstOrNull { it.name.lowercase() == theme }?.let(Paper::of) ?: here.paper,
        letters = Letters.byId(page?.letters) ?: here.letters,
        lines = Lines.byId(page?.lines) ?: here.lines,
        spacing = Spacing.byId(page?.spacing) ?: here.spacing,
        width = ColumnWidth.byId(page?.width) ?: here.width,
        quietOthers = page?.quiet ?: here.quietOthers,
    )

    companion object {
        fun of(settings: AppSettings) = BackupSettings(
            voiceId = settings.voiceId,
            speedPercent = settings.speed.percent,
            readSkipped = settings.readAloud.skippedBlocks,
            readFootnotes = settings.readAloud.footnotes,
            textSize = settings.textSize.paragraphSp,
            theme = settings.look.paper.theme.name.lowercase(),
            page = settings.look.run { BackupPage(paper.id, letters.id, lines.id, spacing.id, width.id, quietOthers, settings.keepScreenOn) },
            stepBack = settings.stepBack,
            stayAwake = settings.ofComputer.stayAwake,
            letterKeys = settings.ofComputer.letterKeys,
            pauses = settings.pauses,
        )
    }
}

/** The names of [PageLook]'s values, and [screenOn], which only a phone has. */
data class BackupPage(
    val paper: String? = null,
    val letters: String? = null,
    val lines: String? = null,
    val spacing: String? = null,
    val width: String? = null,
    val quiet: Boolean? = null,
    val screenOn: Boolean? = null,
)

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
    /** They would wait for their PDF. */
    val booksMissing: Int,
    /** They aren't here, and the backup has no place, bookmark or name for them. */
    val booksWithNothing: Int,
    /** Entries of the file that can't be believed. */
    val booksSkipped: Int,
    val hasSettings: Boolean,
)

/** A backup that was read and not restored yet. It holds what was read, so a file that changes meanwhile changes nothing. */
class OpenedBackup(val summary: BackupSummary, val bytes: ByteArray)

data class RestoreReport(
    val booksUpdated: Int,
    val booksUnchanged: Int,
    /** They get their place, bookmarks, notes and name when their PDF is added. */
    val booksWaiting: Int,
    /** There was no room for them to wait. */
    val booksLeftOut: Int,
    /** They aren't here, and the backup has nothing for them. */
    val booksWithNothing: Int,
    val booksSkipped: Int,
    val booksFailed: Int,
    val bookmarksLeftOut: Int,
    /** There was no room for these notes of waiting books. Their bookmarks are kept. */
    val notesLeftOut: Int,
    /** Notes here that gave way to a different one of the backup, changed later, at the same bookmark. */
    val notesReplaced: Int,
    /** Notes of the backup that gave way to a different one here. */
    val notesNotUsed: Int,
    /** The backup has a newer place for one of the open books. */
    val openBookKeptPlace: Boolean,
    /** Null when they weren't asked for. The caller puts them to use ([BackupSettings.applyTo]). */
    val settings: BackupSettings?,
)

/** The file a backup should have gone into, after it wasn't saved. */
enum class UnsavedFile {
    /** It was new, and is deleted. */
    Gone,

    /** What was in it before still is. */
    Unchanged,

    /** It may be damaged. What was in it is kept in the app: [BackupRepository.saveOlder]. */
    Kept,
}

/** [isMade]: the backup itself was ready, and the file was the problem. */
class BackupNotSaved(name: ErrorName, val file: UnsavedFile, val isMade: Boolean = true, cause: Throwable? = null) : LectriceError(name, cause)

/**
 * Files are named by a content URI from the system's dialogs. Every call may throw [LectriceError]. Cancelling [save], [saveOlder]
 * and [open] works at any time, also while another app doesn't answer; one that never does ends them after a while.
 */
interface BackupRepository {
    /** Writes the backup to [uri], which may be an older one. Throws [BackupNotSaved]; also when it was cancelled and the older one had to be [UnsavedFile.Kept]. */
    suspend fun save(uri: String, settings: BackupSettings): SavedBackup

    /** An older backup that a failed [save] had to keep in the app. It goes with the next backup that is saved. */
    suspend fun hasOlder(): Boolean

    /** Writes it to [uri]. Throws as [save]. */
    suspend fun saveOlder(uri: String)

    /** `BackupInvalid`, `BackupTooNew` or `FileUnreadable` when it can't be used. Changes nothing. */
    suspend fun open(uri: String): OpenedBackup

    /** Of two different notes at one bookmark the older one goes ([RestoreReport.notesReplaced]); nothing else does. Twice is the same as once. [openBookIds]: the heard book and the shown one keep their places. */
    suspend fun restore(backup: OpenedBackup, withSettings: Boolean, openBookIds: Set<String>): RestoreReport
}
