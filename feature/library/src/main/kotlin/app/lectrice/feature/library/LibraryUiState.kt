package app.lectrice.feature.library

import app.lectrice.core.model.BookProgress
import app.lectrice.core.model.DamagedBook
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.RoughTime
import app.lectrice.core.model.StatusPart

/**
 * The Continue card (file 02 §3.1–3.2), only while there is no small player. [location] and [timeLeft] fill in once the book's document has
 * loaded.
 */
data class ContinueCard(
    val documentId: String,
    val title: String,
    val progress: BookProgress,
    val location: List<StatusPart>?,
    /** "4 h 12 min left" */
    val timeLeft: String?,
    val playLabel: CardPlayLabel,
)

/** TalkBack label of the card's play button; it names the page the card shows. */
sealed interface CardPlayLabel {
    val title: String

    /** Before the book's place is known: "Play {title}". */
    data class Book(override val title: String) : CardPlayLabel

    /** "Play {title} from page {page}" */
    data class FromPage(override val title: String, val page: String) : CardPlayLabel

    /** Finished: "Play {title} again" (it starts over). */
    data class Again(override val title: String) : CardPlayLabel
}

/** A Recent row (file 02 §3.3). */
data class RecentRow(
    val documentId: String,
    val title: String,
    /** Cover tile initials ("DC") and hue 0–5. */
    val initials: String,
    val hue: Int,
    val progress: BookProgress,
    /** Null: not known, or nothing is left. */
    val time: RoughTime?,
    /** "18 pages" */
    val pages: String,
    /** "opened 2 hours ago" */
    val opened: String,
    /** Set for the book in the small player: a mark takes the place of the words. */
    val inPlayer: InPlayer? = null,
)

/** The mark's bars move only while the voice is heard. */
enum class InPlayer { Sounds, Silent }

/** An import row: running ("Reading… cleaning text") or queued ("Waiting…"). */
data class ImportRow(val key: Long, val displayName: String, val running: Boolean)

sealed interface LibraryBanner {
    /** L5: no model installed and no download running. */
    data object VoiceNotInstalled : LibraryBanner

    /** [modelTitle]: "Fast · Kokoro 82M v1.0". */
    data class Downloading(val percent: Int, val modelTitle: String, val paused: Boolean) : LibraryBanner

    data class EngineFailed(val lowMemory: Boolean) : LibraryBanner
}

/** L4: why a picked file couldn't be imported, with what the message needs. */
data class ImportError(val name: ErrorName, val displayName: String, val bytes: Long?)

/** L7: the long-press book sheet. Sizes are null until `storage_usage` answers. */
data class BookSheet(
    val documentId: String,
    val title: String,
    val initials: String,
    val hue: Int,
    val libraryBytes: Long?,
    val audioBytes: Long?,
)

/** "F15 A": the question for a book's new name. */
data class RenameBook(
    val documentId: String,
    val title: String,
    /** Offered while the book has a name of its own; null when it already has its PDF's. */
    val pdfName: String?,
    val isSaving: Boolean = false,
    /** Why the last try didn't work; the question stays open. */
    val problem: ErrorName? = null,
)

/** L7c: the remove confirmation. */
data class RemoveConfirm(
    val documentId: String,
    val title: String,
    val freesBytes: Long?,
    val hasRunningExport: Boolean,
    /** Finished exports of this book in Lectrice: count and bytes; 0 = no checkbox. */
    val exportCount: Int,
    val exportBytes: Long,
)

/**
 * The books that can't be listed, in one quiet line that names the PDF to add again.
 * One: "“The Ferry” can't be read. Add “ferry.pdf” again to repair it."
 */
data class DamagedLine(
    val count: Int,
    /** Of a single book, as far as it is still known. */
    val title: String?,
    /** The first few. */
    val fileNames: List<String>,
) {
    companion object {
        private const val MAX_NAMED = 3

        fun of(books: List<DamagedBook>): DamagedLine? =
            if (books.isEmpty()) null else DamagedLine(books.size, books.singleOrNull()?.title, books.mapNotNull { it.sourceFileName }.take(MAX_NAMED))
    }
}

sealed interface LibrarySnackbar {
    /** L7u, with Undo for all of them. */
    data class Removed(val titles: List<String>) : LibrarySnackbar

    data class Renamed(val title: String) : LibrarySnackbar

    data class Error(val name: ErrorName) : LibrarySnackbar

    /** File 23 S3: "Linked to *title*." with action **Listen** (`listenToLinked`). */
    data class AudiobookLinked(val documentId: String, val title: String) : LibrarySnackbar

    /** File 23: "This audiobook wasn't made by Lectrice, so it can't follow the text. Playing it comes in a later version." */
    data object AudiobookForeign : LibrarySnackbar

    /** Too many imports are running or waiting: the file was not taken. */
    data object ImportsFull : LibrarySnackbar

    /** The reader found the book gone (removed meanwhile, or its files are missing). */
    data object BookGone : LibrarySnackbar

    /** The reader couldn't read the book's saved data. */
    data object BookDamaged : LibrarySnackbar

    /** It waits for its book to be opened again. */
    data object NoteNotSaved : LibrarySnackbar
}

/**
 * A file another app sent ("Open with" / "Share"): nothing is copied or read until the user says yes.
 * Buttons: Not now · Import (a PDF) or Link (an audiobook).
 */
data class IncomingConfirm(val key: Long, val displayName: String, val isAudiobook: Boolean)

/** File 23 S4: the map names a book that isn't in the library. Buttons: Open PDF… (the PDF picker) · Not now. */
data object AudiobookBookMissing

data class LibraryUiState(
    /** True until the first page answers (the screen waits 150 ms before showing placeholders). */
    val loading: Boolean = true,
    val continueCard: ContinueCard? = null,
    /** The book in the small player is the first one. */
    val recent: List<RecentRow> = emptyList(),
    val imports: List<ImportRow> = emptyList(),
    val banner: LibraryBanner? = null,
    /** Loading the list failed: inline error banner with "Try again". */
    val listFailed: Boolean = false,
    val damaged: DamagedLine? = null,
    /** Books of a restored backup whose PDF isn't here yet. */
    val waitingBooks: Int = 0,
    /** In the order they happened, until OK or until the user goes on to another file. */
    val importErrors: List<ImportError> = emptyList(),
    val bookSheet: BookSheet? = null,
    val rename: RenameBook? = null,
    val removeConfirm: RemoveConfirm? = null,
    /** The voice stops when this book is removed. */
    val listenedToId: String? = null,
    val snackbar: LibrarySnackbar? = null,
    /** File 23 S4 sheet; non-null while shown. */
    val audiobookBookMissing: AudiobookBookMissing? = null,
    /** The oldest file waiting for a yes; non-null while its dialog shows. */
    val incomingConfirm: IncomingConfirm? = null,
) {
    val isEmpty: Boolean get() = !loading && continueCard == null && recent.isEmpty() && imports.isEmpty() && !listFailed
    val isVoiceMissing: Boolean get() = banner == LibraryBanner.VoiceNotInstalled || banner is LibraryBanner.Downloading
}

/** What the screen can ask for. */
interface LibraryActions {
    fun openBook(documentId: String)
    fun listenTo(documentId: String)
    fun loadMore()
    fun retryList()
    /** The books whose rows are on the screen; none while the list moves, and once the library is left. */
    fun rowsSeen(documentIds: Set<String>)
    fun pickedPdf(uri: String)
    /** [ImportRow.key]: running or still waiting. */
    fun cancelImport(key: Long)
    /** File 23 S2 "Audiobook file (M4B)" in the import menu. */
    fun pickedAudiobook(uri: String)
    /** The user said yes to the file another app sent: it is imported (a PDF) or linked (an audiobook). */
    fun acceptIncoming(key: Long)
    fun declineIncoming(key: Long)
    /** S3's Listen: opens the book playing from its audiobook. */
    fun listenToLinked(documentId: String)
    /** S4: Not now (Open PDF… launches the PDF picker in the UI and then calls this too). */
    fun dismissBookMissing()
    fun dismissImportErrors()
    /** The sheet of [LibraryUiState.importErrors] or [LibraryUiState.audiobookBookMissing] was on screen long enough to be read. */
    fun messageSeen()
    fun openBookSheet(documentId: String)
    fun closeBookSheet()
    fun exportBook(documentId: String)
    fun clearBookAudio(documentId: String)
    fun askRename(documentId: String)
    fun cancelRename()
    fun rename(typed: String)
    /** Back to the PDF's own name. */
    fun usePdfName()
    fun askRemove(documentId: String)
    fun cancelRemove()
    fun confirmRemove(deleteExports: Boolean)
    fun undoRemove()
    fun snackbarDismissed()
    fun bannerAction()
    fun openSettings()
}
