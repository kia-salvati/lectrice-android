package app.lectrice.feature.reader

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import app.lectrice.core.model.BlockKind
import app.lectrice.core.model.Bookmark
import app.lectrice.core.model.BookmarkState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private val LISTENING = ListenInfo("The Lamp", "1. First", null, "The lamp.", null, BlockKind.Paragraph, null, "10 % of chapter 1", "9 min left", 0.1f, emptyList())

class ListeningGuardTest {
    private fun <T> state(value: T): MutableState<T> = mutableStateOf(value)

    /** With the Listen view open and settled. */
    private val ui = ReaderScreenState(
        state(ReaderSheet.None), state(false), state(true), state(false), state(true), state(false), state(false), state(null), state(null),
        CoroutineScope(Dispatchers.Unconfined), state(true),
    )

    /** What waits for the person to unlock. */
    private val waiting = mutableListOf<() -> Unit>()
    private val locked = ListeningGuard(ui) { waiting += it }

    @Test
    fun `a locked phone opens only the speed and the sleep timer`() {
        for (sheet in ReaderSheet.entries) {
            ui.sheet = ReaderSheet.None
            waiting.clear()
            locked.open(sheet)
            val isAllowed = sheet in setOf(ReaderSheet.None, ReaderSheet.Speed, ReaderSheet.Sleep)
            assertEquals(sheet.name, if (isAllowed) sheet to 0 else ReaderSheet.None to 1, ui.sheet to waiting.size)
        }
    }

    @Test
    fun `what was asked for opens once the phone is unlocked`() {
        locked.open(ReaderSheet.Chapters)
        waiting.single()()
        assertEquals(ReaderSheet.Chapters, ui.sheet)
    }

    @Test
    fun `a locked phone sets a bookmark and takes that back, and shows and changes no note`() {
        val done = mutableListOf<String>()
        locked.pressBookmark(BookmarkState.Empty) { done += "set" }
        locked.undoBookmark(BookmarkMessage.Added(4)) { done += "taken back" }
        assertEquals(listOf("set", "taken back") to 0, done to waiting.size)

        done.clear()
        locked.pressBookmark(BookmarkState.Saved) { done += "written" }
        locked.pressBookmark(BookmarkState.Noted) { done += "read" }
        locked.addNote { done += "added" }
        locked.undoBookmark(BookmarkMessage.NoteSaved(4, before = "Rule")) { done += "note back" }
        locked.undoBookmark(BookmarkMessage.Deleted(Bookmark(4, 1, "Rule"))) { done += "bookmark back" }
        assertEquals(emptyList<String>() to 5, done to waiting.size)
        waiting.forEach { it() }
        assertEquals("once it is unlocked", listOf("written", "read", "added", "note back", "bookmark back"), done)
    }

    @Test
    fun `a locked phone tries the voice again, and doesn't choose another sound for the book`() {
        val done = mutableListOf<String>()
        locked.problemAction(ReaderBanner.VoiceFailed()) { done += "plays" }
        locked.problemAction(ReaderBanner.AudiobookMissing) { done += "phone's voice" }
        assertEquals(listOf("plays") to 1, done to waiting.size)
    }

    @Test
    fun `an open note keeps the window behind the lock screen`() {
        val listening = ReaderUiState(listen = LISTENING)
        assertTrue(listening.showsOnlyListening(ui))
        assertFalse(listening.copy(note = NoteUi(1, "3", "The lamp", "Rule", isWriting = false, maxChars = 1_000, problem = null, opening = 1)).showsOnlyListening(ui))
        assertFalse("no book", ReaderUiState().showsOnlyListening(ui))
    }

    @Test
    fun `leaving the Listen view asks to unlock`() {
        locked.close()
        assertTrue(ui.listenOpen)
        assertEquals(1, waiting.size)
    }

    @Test
    fun `whatever is left open over the Listen view keeps the window behind the lock screen`() {
        assertTrue(ui.showsOnlyListening)
        for (sheet in ReaderSheet.entries) {
            ui.sheet = sheet
            assertEquals(sheet.name, sheet in setOf(ReaderSheet.None, ReaderSheet.Speed, ReaderSheet.Sleep), ui.showsOnlyListening)
        }
        ui.sheet = ReaderSheet.None
        ui.openPage = 3
        assertFalse("a page", ui.showsOnlyListening)
        ui.openPage = null
        ui.openFigure = 1
        assertFalse("a picture", ui.showsOnlyListening)
        ui.openFigure = null
        ui.held = HeldSentence(1, Offset.Zero)
        assertFalse("the menu of a sentence", ui.showsOnlyListening)
        ui.held = null
        assertTrue(ui.showsOnlyListening)
        ui.dropListen()
        assertFalse("the text", ui.showsOnlyListening)
    }
}
