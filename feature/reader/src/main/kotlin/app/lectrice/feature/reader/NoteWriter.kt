package app.lectrice.feature.reader

import app.lectrice.core.model.Bookmark
import app.lectrice.core.model.BookmarkPress
import app.lectrice.core.model.BookmarkState
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.NoteText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.abs

/** The open sheet: what is typed, and what it would replace. It outlives the screen and the process. */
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
    fun with(isWriting: Boolean = this.isWriting, problem: ErrorName? = this.problem, opening: Int = this.opening, sentenceId: Int = this.sentenceId) =
        NoteSheetState(sentenceId, isWriting, problem, opening)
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

    private class Draft(
        var sentenceId: Int,
        val before: String?,
        /** The note that the core has, or was sent last. Compared with one that is only on its way there, a text typed back would lose. */
        var sent: String?,
        var text: String,
    ) {
        /** The answer to it, until it is there. */
        var sending: Deferred<ErrorName?>? = null

        val hasNews: Boolean get() = NoteText.toKeep(text) != sent
    }

    private val state = MutableStateFlow(Shown())
    val shown: StateFlow<Shown> = state.asStateFlow()

    private var draft: Draft? = null
    private var savingLater: Job? = null
    private var closing: Job? = null

    /** The answer to the last press that saved a sentence. */
    private var adding: Deferred<Boolean>? = null
    private val offer = Countdown(scope, elapsedMs) { state.update { it.copy(message = null) } }

    val isOpen: Boolean get() = draft != null

    /**
     * The book has another text, and the core has moved the bookmarks in it. The open sheet goes along with its own, which keeps the time it was
     * made at, and without one to [sameSentence]. What could be undone is at a sentence of the old text, so it isn't offered any more.
     */
    suspend fun followText(sameSentence: (Int) -> Int?) {
        state.value.message?.let(::drop)
        bookmarks.dropDeleted()
        val before = bookmarks.readAgain()
        val current = draft ?: return
        val madeAt = before.firstOrNull { it.sentenceId == current.sentenceId }?.createdAtEpochS
        val moved = bookmarks.kept.value.items.filter { it.createdAtEpochS == madeAt }.minByOrNull { abs(it.sentenceId - current.sentenceId) }
        val sentenceId = moved?.sentenceId ?: sameSentence(current.sentenceId) ?: return
        current.sentenceId = sentenceId
        state.update { it.copy(sheet = it.sheet?.with(sentenceId = sentenceId)) }
    }

    /** What the core has must be known, or a press could mean the wrong thing. */
    private fun whenLoaded(action: () -> Unit) {
        if (bookmarks.isLoaded) return action()
        scope.launch { if (bookmarks.awaitLoaded()) action() }
    }

    /** Any Bookmark button. */
    fun press(sentenceId: Int) = whenLoaded {
        when (BookmarkPress.on(bookmarks.stateAt(sentenceId), isSheetOpen = draft?.sentenceId == sentenceId)) {
            // Its note was refused together with it.
            BookmarkPress.Save -> if (bookmarks.unsavedAt(sentenceId) == null) add(sentenceId) else open(sentenceId)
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
        val answer = bookmarks.add(sentenceId)
        adding = answer
        scope.launch {
            if (!answer.await()) return@launch drop(message)
            // The core had one with a note there, which the list didn't know. Undo would take that note, so its sheet comes instead.
            if (bookmarks.stateAt(sentenceId) == BookmarkState.Noted && state.value.message === message) {
                drop(message)
                open(sentenceId)
            }
        }
    }

    /** With its note to read; with the cursor in the field where there is none yet, or one that isn't saved. */
    fun open(sentenceId: Int) = whenLoaded {
        if (isOpen) return@whenLoaded
        val unsaved = bookmarks.unsavedAt(sentenceId)
        val note = bookmarks.kept.value.at(sentenceId)?.note
        show(Draft(sentenceId, before = note, sent = note, text = unsaved?.text ?: note.orEmpty()), isWriting = unsaved != null || note == null)
        if (unsaved != null) saveNow()
    }

    /** One that was open when the process or the screen ended. */
    fun restore(kept: NoteDraft) = whenLoaded {
        if (!isOpen) show(Draft(kept.sentenceId, kept.before, sent = bookmarks.kept.value.at(kept.sentenceId)?.note, text = kept.text), kept.isWriting)
    }

    /** The notes of this book that weren't saved last time. One that still can't be, or that was changed elsewhere meanwhile, opens in its sheet. */
    fun saveEarlier() = whenLoaded {
        scope.launch {
            for (note in bookmarks.allUnsaved()) {
                if (draft?.sentenceId == note.sentenceId) continue
                val here = bookmarks.kept.value.at(note.sentenceId)?.note
                val problem = if (here == note.base || here == note.text) bookmarks.setNote(note.sentenceId, note.text).await() else ErrorName.StorageFailed
                if (problem != null) offerAgain(note.sentenceId, note.text, problem)
            }
        }
    }

    /** A note that is nowhere else. It is among the unsaved ones already; its sheet shows it, unless another one is open. */
    private fun offerAgain(sentenceId: Int, text: String, problem: ErrorName) {
        if (isOpen) return
        val note = bookmarks.kept.value.at(sentenceId)?.note
        show(Draft(sentenceId, before = note, sent = note, text = text), isWriting = true, problem)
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
        draft = Draft(current.sentenceId, before = note, sent = note, text = note.orEmpty())
        state.update { it.copy(sheet = it.sheet?.with(isWriting = true)) }
    }

    fun write(text: String) {
        val current = draft ?: return
        current.text = text
        // Not put off by the next letter: whoever types on without a pause would have nothing saved.
        if (savingLater?.isActive == true) return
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

    private fun send(current: Draft) {
        val note = NoteText.toKeep(current.text)
        current.sent = note
        current.sending = bookmarks.setNote(current.sentenceId, note)
    }

    /** Null when the core has what is typed by now. */
    private suspend fun save(current: Draft): ErrorName? {
        while (true) {
            if (current.hasNews) send(current)
            val sending = current.sending ?: return null
            val problem = sending.await()
            // Something newer is on its way, or somebody else has taken this answer.
            if (current.sending !== sending) continue
            current.sending = null
            if (problem == null) continue
            current.sent = bookmarks.kept.value.at(current.sentenceId)?.note
            return problem
        }
    }

    /** Done, ✕, a press beside the sheet, Back. It comes back with its text and the reason if that can't be saved. */
    fun close() {
        val current = draft ?: return
        if (closing?.isActive == true) return
        savingLater?.cancel()
        closing = scope.launch {
            val problem = save(current)
            if (draft !== current) return@launch
            if (problem != null) {
                state.update { it.copy(sheet = it.sheet?.let { sheet -> sheet.with(problem = problem, opening = sheet.opening + 1) }) }
                return@launch
            }
            gone()
            if (current.sent == current.before) return@launch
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
        val note = NoteText.toKeep(current.text)
        val bookmark = bookmarks.kept.value.at(current.sentenceId)
        // One that the core refused isn't there; only what was typed could come back.
        if (bookmark == null && note == null) return
        remove(bookmark?.copy(note = note) ?: Bookmark(current.sentenceId, createdAtEpochS = 0, note = note))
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
            is BookmarkMessage.Added -> undoAdding(message.sentenceId)
            is BookmarkMessage.Deleted -> bringBack(message.bookmark) { show(message) }
            is BookmarkMessage.NoteSaved -> undoNote(message)
        }
    }

    /** Takes away only what the press made. */
    private fun undoAdding(sentenceId: Int) {
        scope.launch { if (adding?.await() == true && bookmarks.stateAt(sentenceId) == BookmarkState.Saved) bookmarks.remove(sentenceId) }
    }

    private fun undoNote(message: BookmarkMessage.NoteSaved) {
        onNotice(BookmarkNotice.NoteRestored)
        scope.launch {
            val problem = bookmarks.setNote(message.sentenceId, message.before).await() ?: return@launch
            if (message.before == null) onProblem(ReaderMessage.BookmarkFailed(problem)) else offerAgain(message.sentenceId, message.before, problem)
        }
    }

    /** Undo in the list. */
    fun undoInList() {
        bookmarks.kept.value.deleted?.let { bookmark -> bringBack(bookmark) { bookmarks.offerInList(bookmark) } }
    }

    /** If the core refuses it, it is offered once more: a note in its sheet, a bookmark without one by [again]. */
    private fun bringBack(bookmark: Bookmark, again: () -> Unit) {
        val answer = bookmarks.bringBack(bookmark)
        scope.launch {
            val problem = answer.await() ?: return@launch
            val note = bookmark.note
            if (note != null) return@launch offerAgain(bookmark.sentenceId, note, problem)
            onProblem(ReaderMessage.BookmarkFailed(problem))
            again()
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

    /** The reader goes away with the sheet open. The answer: null when it is saved. Refused, it stays with the unsaved ones, over the end of the app. */
    fun leave(): Deferred<ErrorName?>? {
        val current = draft ?: return null
        draft = null
        if (current.hasNews) {
            NoteText.toKeep(current.text)?.let { bookmarks.keepUnsaved(current.sentenceId, it) }
            send(current)
        }
        return current.sending
    }

    companion object {
        /** The most that is lost when the app is ended hard. */
        const val SAVE_AFTER_MS = 2_000L
    }
}
