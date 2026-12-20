package app.lectrice.core.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineMemoryTest {
    @Test
    fun `an engine fits when the free memory and what the loaded one gives back are enough`() {
        assertFalse(EngineMemory.fits(300_000_000, ModelSpec.Fast, loaded = null))
        assertTrue(EngineMemory.fits(500_000_000, ModelSpec.Fast, loaded = null))
        assertFalse(EngineMemory.fits(500_000_000, ModelSpec.Full, loaded = null))
        assertTrue(EngineMemory.fits(500_000_000, ModelSpec.Full, loaded = ModelSpec.Fast))
        assertTrue(EngineMemory.fits(null, ModelSpec.Full, loaded = null))
    }
}
