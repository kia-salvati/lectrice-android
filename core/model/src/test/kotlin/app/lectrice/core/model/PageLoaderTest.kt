package app.lectrice.core.model

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PageLoaderTest {
    /** Draws for a second, and takes a moment to end when it is given up, as the worker does. */
    private class SlowPages(private val failing: Set<Int> = emptySet(), private val drawMs: Long = 1_000) : PageRepository {
        val drawn = mutableListOf<Pair<Int, PageSize>>()
        var running = 0
        var mostAtOnce = 0

        override suspend fun page(documentId: String, pageIndex: Int, size: PageSize): PageImage {
            running++
            mostAtOnce = maxOf(mostAtOnce, running)
            try {
                delay(drawMs)
                if (pageIndex in failing) throw LectriceError(ErrorName.PdfReadFailed)
                drawn += pageIndex to size
                return PageImage(if (size == PageSize.Fit) 1_000 else 1_700, 1_440, ByteArray(1))
            } finally {
                withContext(NonCancellable) { delay(50) }
                running--
            }
        }
    }

    @Test
    fun `leafing on draws one page at a time and only the last one asked for`() = runTest {
        val pages = SlowPages()
        val loader = PageLoader(pages, "d", backgroundScope)
        (1..5).forEach { page ->
            loader.show(page)
            advanceTimeBy(200)
        }
        advanceTimeBy(2_000)
        assertEquals(listOf(5 to PageSize.Fit), pages.drawn)
        assertEquals(1, pages.mostAtOnce)
        assertEquals(5, loader.view.value?.imageIndex)
    }

    @Test
    fun `the page before stays until the new one is there, and closing drops it and ends the drawing`() = runTest {
        val pages = SlowPages()
        val loader = PageLoader(pages, "d", backgroundScope)
        loader.show(1)
        advanceTimeBy(1_100)
        loader.show(2)
        advanceTimeBy(500)
        assertEquals(listOf(2, 1, true), loader.view.value?.let { listOf(it.pageIndex, it.imageIndex, it.isLoading) })

        loader.close()
        advanceTimeBy(100)
        assertNull(loader.view.value)
        assertEquals(0, pages.running)
    }

    @Test
    fun `a sharper picture takes the place of the first one, and its failure leaves that one`() = runTest {
        val failing = mutableSetOf<Int>()
        val pages = SlowPages(failing)
        val loader = PageLoader(pages, "d", backgroundScope)
        loader.show(3)
        advanceTimeBy(1_100)
        loader.sharpen()
        runCurrent()
        assertEquals("it can be read meanwhile", false, loader.view.value?.isLoading)
        failing += 3
        advanceTimeBy(1_100)
        assertEquals(1_000, loader.view.value?.image?.width)

        failing.clear()
        loader.sharpen()
        advanceTimeBy(1_100)
        assertEquals(1_700, loader.view.value?.image?.width)

        val drawn = pages.drawn.size
        loader.sharpen()
        advanceTimeBy(1_100)
        assertEquals("it is as sharp as it gets", drawn, pages.drawn.size)
    }

    @Test
    fun `it says when it takes long, why it failed, and can be asked again`() = runTest {
        val failing = mutableSetOf(4)
        val loader = PageLoader(SlowPages(failing, drawMs = 5_000), "d", backgroundScope)
        loader.show(4)
        advanceTimeBy(3_001)
        assertTrue(loader.view.value?.isSlow == true)
        advanceTimeBy(2_100)
        assertEquals(PageView(4, isLoading = false, error = ErrorName.PdfReadFailed), loader.view.value)

        failing.clear()
        loader.show(4)
        advanceTimeBy(5_100)
        assertEquals(4, loader.view.value?.imageIndex)
    }
}
