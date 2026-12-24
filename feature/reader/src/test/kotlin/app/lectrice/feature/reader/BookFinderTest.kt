package app.lectrice.feature.reader

import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.SearchMatch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BookFinderTest {
    @Test
    fun `typing asks once, for what stands there when it pauses`() = runTest {
        val search = FakeSearch(total = 3)
        val finder = BookFinder("d", search, backgroundScope)
        listOf("l", "la", "lam", "lamp").forEach { finder.find(it); advanceTimeBy(100) }
        assertEquals(emptyList<Any>(), search.asked)
        advanceTimeBy(200)
        assertEquals(listOf("lamp" to 0), search.asked)
        assertEquals(3, finder.found.value.page?.items?.size)
        assertFalse(finder.found.value.isSearching)
    }

    @Test
    fun `a newer word ends the older search, whose places stay until the next answer`() = runTest {
        val search = FakeSearch(total = 3, takesMs = 1_000)
        val finder = BookFinder("d", search, backgroundScope)
        finder.find("lamp")
        advanceTimeBy(1_200)
        finder.find("lamps")
        advanceTimeBy(500)
        assertEquals("lamp", finder.found.value.page?.items?.first()?.matched)
        finder.find("light")
        advanceTimeBy(1_200)
        assertEquals(listOf("lamp", "light"), search.answered)
    }

    @Test
    fun `one letter finds nothing, and clearing the field drops what was found`() = runTest {
        val search = FakeSearch(total = 3)
        val finder = BookFinder("d", search, backgroundScope)
        finder.find(" a ")
        advanceTimeBy(1_000)
        assertEquals(0, search.asked.size)
        finder.find("ab")
        advanceTimeBy(1_000)
        finder.find("")
        assertEquals(BookFinder.Found(), finder.found.value)
    }

    @Test
    fun `a changed note is looked for at once, and the notes stay with the next hundred places`() = runTest {
        val search = FakeSearch(total = 150)
        val finder = BookFinder("d", search, backgroundScope)
        finder.refresh()
        advanceTimeBy(200)
        assertEquals("nothing is looked for", 0, search.asked.size)
        finder.find("lamp")
        advanceTimeBy(500)
        assertEquals(0, finder.found.value.page?.notes?.size)

        search.notes = listOf(SearchMatch(4, 1, "Ask about the ", "lamp", ""))
        finder.refresh()
        assertEquals("what is shown stays", 100, finder.found.value.page?.items?.size)
        advanceTimeBy(200)
        assertEquals(1, finder.found.value.page?.notes?.size)
        finder.loadMore()
        advanceTimeBy(200)
        assertEquals(150 to 1, finder.found.value.page?.run { items.size to notes.size })
    }

    @Test
    fun `the end of the list brings the next hundred, until all are there`() = runTest {
        val search = FakeSearch(total = 250)
        val finder = BookFinder("d", search, backgroundScope)
        finder.find("lamp")
        repeat(5) {
            finder.loadMore()
            advanceTimeBy(1_000)
        }
        assertEquals(listOf(0, 100, 200), search.asked.map { it.second })
        assertEquals(250, finder.found.value.page?.items?.size)
    }

    @Test
    fun `a failed search says so and can be tried again`() = runTest {
        val search = FakeSearch(total = 1).apply { failure = ErrorName.StorageFailed }
        val finder = BookFinder("d", search, backgroundScope)
        finder.find("lamp")
        advanceTimeBy(1_000)
        assertTrue(finder.found.value.isFailed)
        assertNull(finder.found.value.page)
        search.failure = null
        finder.retry()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(false to 1, finder.found.value.isFailed to finder.found.value.page?.total)
    }
}
