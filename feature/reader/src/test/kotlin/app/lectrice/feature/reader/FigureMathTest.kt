package app.lectrice.feature.reader

import app.lectrice.core.model.FigureImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FigureMathTest {
    private val diagram = FigureImage("fig-1", width = 1280, height = 600, columnShare = 1f)

    @Test
    fun aFigureKeepsItsShareOfTheColumnAndItsProportions() {
        val full = FigureMath.inText(columnWidth = 984, diagram)
        assertEquals(984 to 461, full.width to full.height)

        val small = FigureMath.inText(columnWidth = 1000, FigureImage("fig-2", 160, 140, columnShare = 0.3f))
        assertEquals(300 to 262, small.width to small.height)
    }

    @Test
    fun aFigureIsNeverWiderThanTheColumnNorInvisible() {
        assertEquals(1000, FigureMath.inText(1000, diagram.copy(columnShare = 1.4f)).width)
        assertEquals(50, FigureMath.inText(1000, diagram.copy(columnShare = 0f)).width)
        assertEquals(1000, FigureMath.inText(1000, diagram.copy(columnShare = Float.NaN)).width)
        val sliver = FigureMath.inText(columnWidth = 0, FigureImage("fig-3", 4000, 1, columnShare = 1f))
        assertEquals(1 to 1, sliver.width to sliver.height)
    }

    @Test
    fun aFileWithoutASizeIsNotDrawable() {
        assertNull(FigureMath.drawable(null))
        assertNull(FigureMath.drawable(diagram.copy(width = 0)))
        assertNull(FigureMath.drawable(diagram.copy(height = -1)))
        assertEquals(diagram, FigureMath.drawable(diagram))
    }

    @Test
    fun aFigureFarLongerThanWideHasALimit() {
        val tower = FigureImage("fig-4", width = 1, height = 2400, columnShare = 1f)
        assertEquals(FigureMath.MAX_HEIGHT, FigureMath.inText(columnWidth = 2400, tower).height)
        assertEquals(FigureMath.MAX_HEIGHT, FigureMath.inText(2400, tower.copy(height = Int.MAX_VALUE)).height)
        assertNull(FigureMath.drawable(tower))
        assertNull(FigureMath.drawable(tower.copy(width = 2400, height = 1)))
        assertEquals(50, FigureMath.drawable(tower.copy(width = 1, height = 50))?.height)
    }

    @Test
    fun theTextBitmapIsTheSmallestPowerOfTwoStillAsWideAsDrawn() {
        assertEquals(1, FigureMath.sampleForWidth(sourceWidth = 1280, drawnWidth = 984))
        assertEquals(2, FigureMath.sampleForWidth(sourceWidth = 2000, drawnWidth = 1000))
        assertEquals(2, FigureMath.sampleForWidth(sourceWidth = 3999, drawnWidth = 1000))
        assertEquals(4, FigureMath.sampleForWidth(sourceWidth = 4000, drawnWidth = 1000))
        assertEquals(16, FigureMath.sampleForWidth(sourceWidth = 4800, drawnWidth = 300))
        assertEquals(1, FigureMath.sampleForWidth(sourceWidth = 200, drawnWidth = 984))
        assertEquals(1, FigureMath.sampleForWidth(sourceWidth = 4000, drawnWidth = 0))
    }

    @Test
    fun aPictureIsScaledDownToItsWidthButNeverUp() {
        assertEquals(984, FigureMath.exactWidth(sourceWidth = 1900, drawnWidth = 984))
        assertNull(FigureMath.exactWidth(sourceWidth = 984, drawnWidth = 984))
        assertNull(FigureMath.exactWidth(sourceWidth = 600, drawnWidth = 984))
        assertNull(FigureMath.exactWidth(sourceWidth = 600, drawnWidth = 0))
    }

    @Test
    fun theViewerBitmapHasALongSideOfAtMost2400() {
        assertEquals(1, FigureMath.sampleForLongSide(2400, 1200))
        assertEquals(2, FigureMath.sampleForLongSide(2401, 1200))
        assertEquals(2, FigureMath.sampleForLongSide(1200, 4800))
        assertEquals(4, FigureMath.sampleForLongSide(9000, 300))
    }

    @Test
    fun oneBitmapNeverTakesMoreThanTheBudget() {
        assertEquals(1, FigureMath.sampleWithinBudget(1, 1000, 1000, budgetBytes = 4_000_000))
        assertEquals(2, FigureMath.sampleWithinBudget(1, 1000, 1001, budgetBytes = 4_000_000))
        assertEquals(4, FigureMath.sampleWithinBudget(4, 1000, 1000, budgetBytes = 4_000_000))
        assertEquals(4, FigureMath.sampleWithinBudget(1, 1440, 40_000))
    }

    @Test
    fun theCacheIsASixteenthOfTheMemoryUpTo24Megabytes() {
        assertEquals(8 * MB, FigureMath.cacheBytes(128L * MB))
        assertEquals(24 * MB, FigureMath.cacheBytes(512L * MB))
        assertEquals(24 * MB, FigureMath.cacheBytes(Long.MAX_VALUE))
    }

    @Test
    fun aLoadedFigureIsDecodedFromItsOwnFile() = runTest {
        val asked = mutableListOf<String>()
        val picture = FigureMath.load(diagram, fetch = { id -> asked += id; byteArrayOf(1, 2, 3) }, decode = { bytes -> "picture of ${bytes.size} bytes" })

        assertEquals("picture of 3 bytes", picture)
        assertEquals(listOf("fig-1"), asked)
    }

    @Test
    fun everyFailureEndsInTheCouldNotBeShownState() = runTest {
        val decodes: suspend (ByteArray) -> String? = { "picture" }

        assertNull(FigureMath.load(null, fetch = { fail("no file to fetch"); null }, decode = decodes))
        assertNull(FigureMath.load(diagram.copy(width = 0), fetch = { fail("no size, no fetch"); null }, decode = decodes))
        assertNull(FigureMath.load(diagram, fetch = { null }, decode = decodes))
        assertNull(FigureMath.load(diagram, fetch = { byteArrayOf() }, decode = decodes))
        assertNull(FigureMath.load(diagram, fetch = { throw IllegalStateException("gone") }, decode = decodes))
        assertNull(FigureMath.load<String>(diagram, fetch = { byteArrayOf(1) }, decode = { null }))
        assertNull(FigureMath.load<String>(diagram, fetch = { byteArrayOf(1) }, decode = { throw IllegalArgumentException("not an image") }))
    }

    @Test
    fun aCancelledLoadStaysCancelled() = runTest {
        val cancelled = runCatching { FigureMath.load<String>(diagram, fetch = { throw CancellationException("scrolled away") }, decode = { "picture" }) }

        assertTrue(cancelled.exceptionOrNull() is CancellationException)
    }

    private companion object {
        const val MB = 1024 * 1024
    }
}
