package app.lectrice.feature.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FigureZoomTest {
    /** A 1000 × 1600 area; a 2:1 picture fits it 1000 × 500. */
    private val frame = FigureZoom.Frame.fitted(areaWidth = 1000f, areaHeight = 1600f, imageWidth = 640, imageHeight = 320)

    @Test
    fun thePictureIsFittedInsideTheAreaInItsOwnProportions() {
        assertEquals(1000f to 500f, frame.pictureWidth to frame.pictureHeight)

        val tall = FigureZoom.Frame.fitted(1000f, 1600f, imageWidth = 180, imageHeight = 420)
        assertEquals(685.7f, tall.pictureWidth, 0.1f)
        assertEquals(1600f, tall.pictureHeight, 0.1f)

        val nothing = FigureZoom.Frame.fitted(0f, 0f, 640, 320)
        assertEquals(0f to 0f, nothing.pictureWidth to nothing.pictureHeight)
    }

    @Test
    fun pinchingStaysBetweenFitAndFiveTimes() {
        assertEquals(5f, FigureZoom().transformed(factor = 40f, 0f, 0f, 0f, 0f, frame).scale, TOLERANCE)
        assertEquals(1f, FigureZoom(scale = 3f).transformed(factor = 0.01f, 0f, 0f, 0f, 0f, frame).scale, TOLERANCE)
        // At 5× the picture is 5000 × 2500 in a 1000 × 1600 area.
        assertEquals(FigureZoom(5f, 2000f, -450f), FigureZoom(scale = 9f, x = 4000f, y = -4000f).within(frame))
    }

    @Test
    fun aFittedPictureCannotBeDragged() {
        assertEquals(FigureZoom(), FigureZoom().transformed(factor = 1f, 0f, 0f, panX = 300f, panY = -200f, frame))
    }

    @Test
    fun aZoomedPictureMovesOnlyUntilItsEdgeMeetsTheAreasEdge() {
        // At 2× the picture is 2000 × 1000 in a 1000 × 1600 area: 500 px of travel sideways, none up or down.
        val dragged = FigureZoom(scale = 2f).transformed(factor = 1f, 0f, 0f, panX = 9000f, panY = 9000f, frame)
        assertEquals(FigureZoom(2f, 500f, 0f), dragged)

        val back = dragged.transformed(factor = 1f, 0f, 0f, panX = -700f, panY = 0f, frame)
        assertEquals(FigureZoom(2f, -200f, 0f), back)

        // At 4× it is 4000 × 2000: 1500 px sideways, 200 px up and down.
        val far = FigureZoom(scale = 4f).transformed(factor = 1f, 0f, 0f, panX = -9000f, panY = -9000f, frame)
        assertEquals(FigureZoom(4f, -1500f, -200f), far)
    }

    @Test
    fun pinchingKeepsThePointUnderTheFingersInPlace() {
        // The point 100 px right of the middle is the picture's point 100; after 2× around it, it is still drawn there.
        val zoomed = FigureZoom().transformed(factor = 2f, centreX = 100f, centreY = 0f, 0f, 0f, frame)

        assertEquals(2f, zoomed.scale, TOLERANCE)
        assertEquals(100f, 100f * zoomed.scale + zoomed.x, TOLERANCE)
    }

    @Test
    fun doubleTapGoesTo2Point5TimesAtThatPointAndBackToFit() {
        val zoomed = FigureZoom().doubleTapped(tapX = 200f, tapY = 0f, frame)
        assertEquals(2.5f, zoomed.scale, TOLERANCE)
        assertEquals(200f, 200f * zoomed.scale + zoomed.x, TOLERANCE)
        assertTrue(zoomed.zoomed)

        assertEquals(FigureZoom(), zoomed.doubleTapped(tapX = -50f, tapY = 30f, frame))
        assertEquals(FigureZoom(), FigureZoom(scale = 1.3f, x = 40f).doubleTapped(0f, 0f, frame))
    }

    @Test
    fun aDoubleTapNearTheEdgeStillKeepsThePictureWithinItsEdges() {
        val zoomed = FigureZoom().doubleTapped(tapX = 500f, tapY = 250f, frame)

        // 2500 × 1250 in 1000 × 1600: 750 px sideways, none up or down.
        assertEquals(FigureZoom(2.5f, -750f, 0f), zoomed)
    }

    @Test
    fun aTapBesideThePictureIsNotOnIt() {
        assertTrue(frame.onPicture(0f, 249f, FigureZoom()))
        assertFalse(frame.onPicture(0f, 260f, FigureZoom()))
        assertTrue(frame.onPicture(0f, 260f, FigureZoom(scale = 2f)))
        assertFalse(frame.onPicture(-490f, 0f, FigureZoom(scale = 1f, x = 20f)))
    }

    private companion object {
        const val TOLERANCE = 0.001f
    }
}
