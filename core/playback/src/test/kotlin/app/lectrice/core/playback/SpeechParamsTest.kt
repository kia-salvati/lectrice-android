package app.lectrice.core.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechParamsTest {
    /** The core can't be stopped in a sentence. */
    @Test
    fun `a clip of the book before that comes late says nothing about this one`() {
        val params = SpeechParams()
        params.onClip("a", 60_000)
        assertEquals(60_000L to 0L, params.readyAheadMs("a") to params.readyAheadMs("b"))
    }
}
