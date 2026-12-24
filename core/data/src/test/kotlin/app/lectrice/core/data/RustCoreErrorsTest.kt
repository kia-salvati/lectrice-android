package app.lectrice.core.data

import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import uniffi.lectrice_ffi.CoreException
import uniffi.lectrice_ffi.InternalException

class RustCoreErrorsTest {
    @Test
    fun `a panic of the core is an error without the text it worked on`() {
        val error = assertThrows(LectriceError::class.java) {
            RustCore.function<Unit>("search_document") { throw InternalException("byte index 3 is not a char boundary of `an invented sentence`") }
        }
        assertEquals(ErrorName.Internal, error.name)
        assertFalse("the crash log prints every cause", error.stackTraceToString().contains("invented sentence"))
    }

    @Test
    fun `an error of the core keeps its name`() {
        val error = assertThrows(LectriceError::class.java) { RustCore.function<Unit>("get_document") { throw CoreException.Failed("DocumentNotFound", 2001u, true, "") } }
        assertEquals(ErrorName.DocumentNotFound, error.name)
    }

    /** The bindings throw it for half an emoji, which a broken paste or a cut text can hold. */
    @Test
    fun `a text that can't be handed over is an error with a name, too`() {
        val error = assertThrows(LectriceError::class.java) { RustCore.function<Unit>("search_document") { Charsets.UTF_8.newEncoder().encode(java.nio.CharBuffer.wrap("lamp\uD83D")) } }
        assertEquals(ErrorName.RequestInvalid, error.name)
    }
}
