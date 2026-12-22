package app.lectrice.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class VoicesTest {
    @Test
    fun `the picked voice is used unless the model lacks it`() {
        val voices = listOf("af_heart", "bf_emma").map { Voice(it, it, VoiceLanguage.EnUs, VoiceGender.Female) }
        assertEquals("bf_emma", Voices.usable("bf_emma", voices))
        assertEquals("af_heart", Voices.usable("af_gone", voices))
        assertEquals("the voices aren't known yet", "bf_emma", Voices.usable("bf_emma", emptyList()))
    }
}
