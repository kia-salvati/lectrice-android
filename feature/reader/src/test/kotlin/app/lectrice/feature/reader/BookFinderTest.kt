package app.lectrice.feature.reader

import app.lectrice.core.model.ErrorName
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
