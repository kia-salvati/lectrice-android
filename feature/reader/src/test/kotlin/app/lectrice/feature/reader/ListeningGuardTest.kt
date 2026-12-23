package app.lectrice.feature.reader

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
    fun `a locked phone sets a bookmark, and asks before it takes one away`() {
        val toggled = mutableListOf<Int>()
        locked.toggleBookmark(4, isBookmarked = false) { toggled += it }
        assertEquals(listOf(4) to 0, toggled to waiting.size)
        locked.toggleBookmark(5, isBookmarked = true) { toggled += it }
        assertEquals(listOf(4) to 1, toggled to waiting.size)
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
