package app.lectrice.feature.reader

import app.lectrice.core.model.Bookmark
import app.lectrice.core.model.BookmarkPress
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.NoteText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A note on its way: what is typed, and what it would replace. It outlives the screen and the process. */
class NoteDraft(
    val sentenceId: Int,
    val isWriting: Boolean,
    val text: String,
    /** The note when its sheet was opened: what Undo brings back. */
    val before: String?,
)

/** The sheet of one bookmark. What is typed isn't in it ([NoteWriter.kept]): a letter must not draw the reader again. */
internal class NoteSheetState(
    val sentenceId: Int,
    val isWriting: Boolean,
    /** Why what is typed isn't saved. */
    val problem: ErrorName?,
    /** Another number: the sheet was closed, and has to come back because the note couldn't be saved. */
    val opening: Int,
) {
    fun with(isWriting: Boolean = this.isWriting, problem: ErrorName? = this.problem, opening: Int = this.opening) = NoteSheetState(sentenceId, isWriting, problem, opening)
}

/** What was just done, with a way back. */
sealed class BookmarkMessage(val sentenceId: Int, val durationMs: Long) {
    class Added(sentenceId: Int) : BookmarkMessage(sentenceId, ADDED_MS)

    class NoteSaved(sentenceId: Int, internal val before: String?) : BookmarkMessage(sentenceId, UNDO_MS)

    class Deleted(internal val bookmark: Bookmark) : BookmarkMessage(bookmark.sentenceId, UNDO_MS)

    companion object {
        const val ADDED_MS = 6_000L
        const val UNDO_MS = BookmarkKeeper.UNDO_MS
    }
}

/**
 * Writing and reading a bookmark's note, with the page's rules (`frontend/src/hooks/useNoteCard.ts`): which sheet is open, when what is
 * typed is saved, and what can be undone. However the sheet is closed, the text is kept; it stays open while that isn't possible.
 */
internal class NoteWriter(
    private val bookmarks: BookmarkKeeper,
    private val scope: CoroutineScope,
    private val onNotice: (BookmarkNotice) -> Unit,
    private val onProblem: (ReaderMessage) -> Unit,
    /** The sheet is gone, so reading may go on. */
    private val onClosed: () -> Unit,
    elapsedMs: () -> Long = ::elapsedNowMs,
) {
    data class Shown(val sheet: NoteSheetState? = null, val message: BookmarkMessage? = null)

    private class Draft(val sentenceId: Int, val before: String?, var saved: String?, var text: String) {
        val isUnsaved: Boolean get() = NoteText.toKeep(text) != saved
    }

    private val state = MutableStateFlow(Shown())
    val shown: StateFlow<Shown> = state.asStateFlow()

    private var draft: Draft? = null
    private var savingLater: Job? = null
    private var closing: Job? = null
    private val offer = Countdown(scope, elapsedMs) { state.update { it.copy(message = null) } }

    val isOpen: Boolean get() = draft != null

    /** Any Bookmark button. */
    fun press(sentenceId: Int) {
        if (!bookmarks.isLoaded) return bookmarks.reload()
        when (BookmarkPress.on(bookmarks.stateAt(sentenceId), isSheetOpen = draft?.sentenceId == sentenceId)) {
            BookmarkPress.Save -> add(sentenceId)
            BookmarkPress.Read, BookmarkPress.Write -> open(sentenceId)
            BookmarkPress.Close -> close()
        }
    }

    /** Pressed again soon after it was deleted, a bookmark is back with its note. */
    private fun add(sentenceId: Int) {
        val last = state.value.message
        if (last is BookmarkMessage.Deleted && last.sentenceId == sentenceId) return undo()
        val message = BookmarkMessage.Added(sentenceId)
        show(message)
        val isSaved = bookmarks.add(sentenceId)
        scope.launch { if (!isSaved.await()) drop(message) }
    }

    /** With its note to read, or with the cursor in the field where there is none yet. */
    fun open(sentenceId: Int) {
        if (isOpen) return
        val note = bookmarks.kept.value.at(sentenceId)?.note
        show(Draft(sentenceId, before = note, saved = note, text = note.orEmpty()), isWriting = note == null)
    }

    /** One that was open when the process or the screen ended. [problem]: why it couldn't be saved then. */
    fun restore(kept: NoteDraft, problem: ErrorName? = null) {
        scope.launch {
            bookmarks.awaitFirstLoad()
            if (draft != null) return@launch
            show(Draft(kept.sentenceId, kept.before, saved = bookmarks.kept.value.at(kept.sentenceId)?.note, text = kept.text), kept.isWriting, problem)
        }
    }

    private fun show(opened: Draft, isWriting: Boolean, problem: ErrorName? = null) {
        savingLater?.cancel()
        draft = opened
        val opening = (state.value.sheet?.opening ?: 0) + 1
        state.update { it.copy(sheet = NoteSheetState(opened.sentenceId, isWriting, problem, opening)) }
        state.value.message?.takeIf { it.sentenceId == opened.sentenceId }?.let(::drop)
    }

    fun edit() {
        val current = draft ?: return
        // It may have changed since the sheet was opened: a backup was restored.
        val note = bookmarks.kept.value.at(current.sentenceId)?.note
        draft = Draft(current.sentenceId, before = note, saved = note, text = note.orEmpty())
        state.update { it.copy(sheet = it.sheet?.with(isWriting = true)) }
    }

    fun write(text: String) {
        val current = draft ?: return
        current.text = text
        savingLater?.cancel()
        savingLater = scope.launch {
            delay(SAVE_AFTER_MS)
            saveNow()
        }
    }

    /** The app may not come back: what is typed is saved, and the sheet stays as it is. */
    fun saveNow() {
        val current = draft ?: return
        scope.launch {
            val problem = save(current)
            if (draft === current && state.value.sheet?.problem != problem) state.update { it.copy(sheet = it.sheet?.with(problem = problem)) }
        }
    }

    private suspend fun save(current: Draft): ErrorName? {
        if (!current.isUnsaved) return null
        val note = NoteText.toKeep(current.text)
        val problem = bookmarks.setNote(current.sentenceId, note).await()
        if (problem == null) current.saved = note
        return problem
    }

    /** Done, ✕, a press beside the sheet, Back. It comes back with its text and the reason if that can't be saved. */
    fun close() {
        val current = draft ?: return
        if (closing?.isActive == true) return
        savingLater?.cancel()
        closing = scope.launch {
            // A letter can still come in while the core is writing.
            while (current.isUnsaved) {
                val problem = save(current) ?: continue
                if (draft === current) state.update { it.copy(sheet = it.sheet?.let { sheet -> sheet.with(problem = problem, opening = sheet.opening + 1) }) }
                return@launch
            }
            if (draft !== current) return@launch
            gone()
            if (current.saved == current.before) return@launch
            show(BookmarkMessage.NoteSaved(current.sentenceId, current.before))
            onNotice(BookmarkNotice.NoteSaved)
        }
    }

    private fun gone() {
        savingLater?.cancel()
        draft = null
        state.update { it.copy(sheet = null) }
        onClosed()
    }

    /** "Remove bookmark" in the sheet: Undo brings it back with what was typed. */
    fun removeOpen() {
        val current = draft ?: return
        gone()
        // One that the core refused isn't there.
        val bookmark = bookmarks.kept.value.at(current.sentenceId) ?: return
        remove(bookmark.copy(note = NoteText.toKeep(current.text)))
    }

    fun remove(sentenceId: Int) {
        bookmarks.kept.value.at(sentenceId)?.let(::remove)
    }

    private fun remove(bookmark: Bookmark) {
        bookmarks.remove(bookmark.sentenceId)
        show(BookmarkMessage.Deleted(bookmark))
    }

    /** "Add a note" of the message: to the sentence that was saved, wherever the reading is by now. */
    fun addNote() {
        state.value.message?.let { open(it.sentenceId) }
    }

    fun undo() {
        val message = state.value.message ?: return
        drop(message)
        when (message) {
            is BookmarkMessage.Added -> bookmarks.remove(message.sentenceId)
            is BookmarkMessage.Deleted -> bookmarks.bringBack(message.bookmark)
            is BookmarkMessage.NoteSaved -> undoNote(message)
        }
    }

    private fun undoNote(message: BookmarkMessage.NoteSaved) {
        onNotice(BookmarkNotice.NoteRestored)
        scope.launch {
            val problem = bookmarks.setNote(message.sentenceId, message.before).await() ?: return@launch
            // The old text is nowhere else any more.
            if (draft == null && message.before != null) {
                restore(NoteDraft(message.sentenceId, isWriting = true, message.before, before = bookmarks.kept.value.at(message.sentenceId)?.note), problem)
            } else {
                onProblem(ReaderMessage.BookmarkFailed(problem))
            }
        }
    }

    fun holdMessage(isHeld: Boolean) = offer.hold(isHeld)

    private fun show(message: BookmarkMessage) {
        state.update { it.copy(message = message) }
        offer.start(message.durationMs)
    }

    private fun drop(message: BookmarkMessage) {
        if (state.value.message !== message) return
        offer.stop()
        state.update { it.copy(message = null) }
    }

    /** What is open, with what is typed by now. */
    fun kept(): NoteDraft? = draft?.let { NoteDraft(it.sentenceId, state.value.sheet?.isWriting == true, it.text, it.before) }

    /** The reader goes away with the sheet open: what isn't saved, for somebody who lives longer. */
    fun leave(): NoteDraft? {
        val unsaved = kept()?.takeIf { draft?.isUnsaved == true }
        draft = null
        return unsaved
    }

    companion object {
        const val SAVE_AFTER_MS = 2_000L
    }
}
