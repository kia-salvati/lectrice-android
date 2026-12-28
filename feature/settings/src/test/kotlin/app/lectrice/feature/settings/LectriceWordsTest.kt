package app.lectrice.feature.settings

import androidx.lifecycle.ViewModelStore
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.FakeCorrections
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The switches show what was pressed last, the core gets the same in the end, and one that it refuses goes back. */
@OptIn(ExperimentalCoroutinesApi::class)
class LectriceWordsTest {
    private val corrections = FakeCorrections()

    private fun TestScope.words() = LectriceWords(corrections, backgroundScope)

    private fun TestScope.shownWords() = words().also {
        it.load()
        runCurrent()
    }

    private val LectriceWords.shown get() = state.value.entries?.associate { it.id to it.isOn }
    private val kept get() = corrections.entries.associate { it.id to it.isOn }

    @Test
    fun `the list comes in its order`() = runTest {
        val words = words()
        words.load()
        assertEquals("not there yet", LectriceWordsState(), words.state.value)
        runCurrent()
        assertEquals(LectriceWordsState(corrections.entries), words.state.value)
    }

    @Test
    fun `a list that can't be read is tried again`() = runTest {
        corrections.failure = ErrorName.StorageFailed
        val words = shownWords()
        assertEquals(LectriceWordsState(hasFailed = true), words.state.value)
        corrections.failure = null
        words.load()
        runCurrent()
        assertEquals(LectriceWordsState(corrections.entries), words.state.value)
    }

    @Test
    fun `a switch is shown before the core has answered`() = runTest {
        val words = shownWords()
        corrections.answers = CompletableDeferred()
        words.switch("tides", false)
        assertEquals(mapOf("tides" to false, "harbour" to true), words.shown)
        runCurrent()
        assertEquals("the list was read again meanwhile", mapOf("tides" to false, "harbour" to true), words.shown)
        corrections.answers?.complete(Unit)
        runCurrent()
        assertEquals(mapOf("tides" to false, "harbour" to true), words.shown)
        assertEquals(words.shown, kept)
    }

    @Test
    fun `a switch never moves back for a moment`() = runTest {
        val words = shownWords()
        val seen = mutableListOf<Boolean?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { words.state.collect { seen += words.shown?.get("tides") } }
        words.switch("tides", false)
        runCurrent()
        assertEquals(listOf(true, false), seen.distinctUntilChanged())

        corrections.listAnswers = CompletableDeferred()
        words.load()
        runCurrent()
        words.switch("tides", true)
        runCurrent()
        corrections.listAnswers?.complete(Unit)
        runCurrent()
        assertEquals("a list from before the press comes after it", listOf(true, false, true), seen.distinctUntilChanged())
    }

    private fun <T> List<T>.distinctUntilChanged(): List<T> = filterIndexed { index, item -> index == 0 || item != this[index - 1] }

    @Test
    fun `of quick presses on the same switch the last one counts`() = runTest {
        for (last in listOf(false, true)) {
            val words = shownWords()
            corrections.answers = CompletableDeferred()
            for (isOn in listOf(false, true, false, true, last)) {
                words.switch("tides", isOn)
                runCurrent()
            }
            corrections.answers?.complete(Unit)
            runCurrent()
            assertEquals(last to last, words.shown?.get("tides") to kept["tides"])
            assertNull(words.state.value.refusal)
        }
    }

    @Test
    fun `the core gets one switch after the other`() = runTest {
        val words = shownWords()
        corrections.answers = CompletableDeferred()
        words.switch("tides", false)
        words.switch("harbour", false)
        runCurrent()
        words.switch("tides", true)
        runCurrent()
        assertEquals(listOf("tides" to false), corrections.asked)
        corrections.answers?.complete(Unit)
        runCurrent()
        assertEquals(listOf("tides" to false, "harbour" to false, "tides" to true), corrections.asked)
    }

    @Test
    fun `quick presses on several switches all count`() = runTest {
        val words = shownWords()
        words.switch("tides", false)
        words.switch("harbour", false)
        words.switch("tides", true)
        words.switch("tides", false)
        assertEquals(mapOf("tides" to false, "harbour" to false), words.shown)
        runCurrent()
        assertEquals(mapOf("tides" to false, "harbour" to false), words.shown)
        assertEquals(words.shown, kept)
    }

    @Test
    fun `pressed there and back before its turn, the core hears nothing`() = runTest {
        val words = shownWords()
        words.switch("tides", false)
        words.switch("tides", true)
        runCurrent()
        assertEquals(emptyList<Any>(), corrections.asked)
        assertEquals(mapOf("tides" to true, "harbour" to true), words.shown)
    }

    @Test
    fun `a switch that is refused goes back and says so, until something else is pressed`() = runTest {
        for (reason in listOf(ErrorName.CorrectionNotFound, ErrorName.StorageFull)) {
            val words = shownWords()
            corrections.failure = reason
            words.switch("tides", false)
            assertEquals(false, words.shown?.get("tides"))
            runCurrent()
            assertEquals(mapOf("tides" to true, "harbour" to true), words.shown)
            assertEquals(LectriceWordsState.Refusal("tides", reason), words.state.value.refusal)
            corrections.failure = null
            words.switch("harbour", true)
            assertNull(words.state.value.refusal)
        }
    }

    @Test
    fun `the page asks for the list when it opens, and a refusal is gone when it is left`() = runTest {
        val words = words()
        val page = ViewModelStore().apply { put("page", WordsViewModel(words)) }
        runCurrent()
        assertEquals(corrections.entries, words.state.value.entries)
        corrections.failure = ErrorName.StorageFull
        words.switch("tides", false)
        runCurrent()
        assertEquals("tides", words.state.value.refusal?.id)
        page.clear()
        assertNull(words.state.value.refusal)
    }

    @Test
    fun `whoever has pressed it back meanwhile isn't told of a refusal`() = runTest {
        val words = shownWords()
        corrections.answers = CompletableDeferred()
        words.switch("tides", false)
        runCurrent()
        words.switch("tides", true)
        corrections.failure = ErrorName.StorageFull
        corrections.answers?.complete(Unit)
        runCurrent()
        assertNull(words.state.value.refusal)
        assertEquals(true, words.shown?.get("tides"))
        assertEquals("it stands as it is wanted", listOf("tides" to false), corrections.asked)
    }

    @Test
    fun `a restored backup shows its switches, but not in place of one that was just pressed`() = runTest {
        val words = shownWords()
        corrections.entries = corrections.entries.map { it.copy(isOn = false) }
        corrections.onRestored()
        runCurrent()
        assertEquals(mapOf("tides" to false, "harbour" to false), words.shown)

        corrections.answers = CompletableDeferred()
        words.switch("harbour", true)
        runCurrent()
        corrections.entries = corrections.entries.map { it.copy(isOn = false) }
        corrections.onRestored()
        runCurrent()
        assertEquals(mapOf("tides" to false, "harbour" to true), words.shown)
        corrections.answers?.complete(Unit)
        runCurrent()
        assertEquals(mapOf("tides" to false, "harbour" to true), words.shown)
        assertEquals(words.shown, kept)
    }

    @Test
    fun `a list that is there stays when it can't be read again`() = runTest {
        val words = shownWords()
        corrections.failure = ErrorName.StorageFailed
        corrections.onRestored()
        runCurrent()
        assertEquals(corrections.entries, words.state.value.entries)
    }

    @Test
    fun `while nobody has seen the list, nobody asks for it`() = runTest {
        val words = words()
        runCurrent()
        corrections.onRestored()
        runCurrent()
        assertNull(words.state.value.entries)
    }
}
