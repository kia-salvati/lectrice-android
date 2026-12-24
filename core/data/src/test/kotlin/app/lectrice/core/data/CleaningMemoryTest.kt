package app.lectrice.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CleaningMemoryTest {
    private val mb = 1024L * 1024

    @Test
    fun `there is room down to where the phone begins to end apps, and always for a short PDF`() {
        assertEquals(1_700 * mb, CleaningMemory.roomBytes(2_000 * mb, 300 * mb))
        assertEquals(64 * mb, CleaningMemory.roomBytes(320 * mb, 300 * mb))
        assertEquals(64 * mb, CleaningMemory.roomBytes(200 * mb, 300 * mb))
        assertNull("no answer counts as enough", CleaningMemory.roomBytes(0, 0))
    }
}
