package app.lectrice.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProgressTest {
    @Test
    fun percentRead() {
        assertNull(Progress.percentRead(null, 10))
        assertEquals(10, Progress.percentRead(0, 10))
        assertEquals(100, Progress.percentRead(9, 10))
        assertEquals("a text that has become shorter", 100, Progress.percentRead(12, 10))
        assertEquals("two sentences are left", 99, Progress.percentRead(997, 1_000))
    }

    @Test
    fun percentDone() {
        assertEquals(0, Progress.percentDone(0, 140_395_500))
        assertEquals(41, Progress.percentDone(57_700_000, 140_395_500))
        assertEquals("one byte is missing", 99, Progress.percentDone(140_395_499, 140_395_500))
        assertEquals(100, Progress.percentDone(140_395_500, 140_395_500))
        assertEquals(0, Progress.percentDone(5, 0))
    }

    @Test
    fun timeLeft() {
        assertEquals("under a minute left", Progress.formatTimeLeft(30.0))
        assertEquals("12 min left", Progress.formatTimeLeft(12 * 60.0))
        assertEquals("3 h 5 min left", Progress.formatTimeLeft(185 * 60.0))
        assertEquals("8 h 10 min", Progress.formatDuration(490 * 60.0))
        assertEquals("2 h", Progress.formatDuration(120 * 60.0))
    }

    @Test
    fun relativeTime() {
        val now = 1_800_000_000L
        assertEquals("just now", Progress.formatRelativeTime(now - 30, now))
        assertEquals("2 hours ago", Progress.formatRelativeTime(now - 2 * 3600 - 5, now))
        assertEquals("yesterday", Progress.formatRelativeTime(now - 25 * 3600, now))
        assertEquals("last week", Progress.formatRelativeTime(now - 8 * 86_400, now))
        assertEquals("1 minute ago", Progress.formatRelativeTime(now - 61, now))
    }
}
