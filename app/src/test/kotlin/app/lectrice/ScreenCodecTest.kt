package app.lectrice

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenCodecTest {
    private val documentId = "ab".repeat(32)
    private val otherId = "cd".repeat(32)

    @Test
    fun `every screen survives a round trip`() {
        val stack = listOf(
            Screen.Library, Screen.Reader(documentId), Screen.Settings, Screen.Words, Screen.Welcome, Screen.ChooseModel, Screen.Download,
            Screen.ModelPage, Screen.Storage(), Screen.Storage(1_234), Screen.Licenses, Screen.ComputerHelper, Screen.Export(otherId),
        )

        assertEquals(stack, ScreenCodec.decode(ScreenCodec.encode(stack)))
    }

    @Test
    fun `entries that don't parse are dropped`() {
        assertEquals(listOf(Screen.Library), ScreenCodec.decode(listOf("Library", "Reader:", "Export:", "Gone", "")))
    }

    @Test
    fun `of several readers, which earlier versions could have, the upper one is left`() {
        assertEquals(listOf(Screen.Library, Screen.Reader(otherId)), ScreenCodec.decode(listOf("Library", "Reader:$documentId", "Reader:$otherId")))
        assertEquals(
            listOf(Screen.Library, Screen.Reader(documentId), Screen.ComputerHelper),
            ScreenCodec.decode(listOf("Library", "Reader:$documentId", "Storage:1234", "Reader:$documentId", "ComputerHelper")),
        )
    }
}
