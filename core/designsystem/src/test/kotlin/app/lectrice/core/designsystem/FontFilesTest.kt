package app.lectrice.core.designsystem

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * The fonts are shipped as their makers released them (`docs/fonts.md`): OpenDyslexic's licence keeps its name for the unchanged file.
 */
class FontFilesTest {
    @Test
    fun everyFontIsTheReleasedFile() {
        val found = File("src/main/res/font").listFiles().orEmpty().associate { it.name to sha256(it) }
        assertEquals(RELEASED.toSortedMap(), found.toSortedMap())
    }

    private fun sha256(file: File) = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }

    private companion object {
        val RELEASED = mapOf(
            "atkinson_hyperlegible_regular.ttf" to "7fb917c89019896d0b52ee84b7cbb3304c18cb90b19a62f5e32712bd23e97669",
            "atkinson_hyperlegible_italic.ttf" to "021beda4d3c6edfc78872e436d74009f9a1bcb294331908fe5747c61d3dcc514",
            "atkinson_hyperlegible_bold.ttf" to "5a3b0c8cc8ca545155150b4512a1fa248298df121c50d6557e651e61fbdab92f",
            "atkinson_hyperlegible_bold_italic.ttf" to "7a46f1b0ef2f64b61065c1a6b5a11fcb9b019b44062d88ba121a083cc39e86bf",
            "opendyslexic_regular.otf" to "32f5840fb2bf844bdabafe372591ddfb9286e98117f5b21950aaf54ea856919a",
            "opendyslexic_italic.otf" to "dfa0185bb0d47cb76cb5d082531822d0dca03152f5b6ec6c9f6e3f8d00b71782",
            "opendyslexic_bold.otf" to "5d690ea4c87ccb0d5d5d81487826a395e9b20a6c1d606f1f262c060d2bef4f03",
            "opendyslexic_bold_italic.otf" to "95894a308f534d152ce96fb764caddded0d56a82d67d4686eb1fb900368228ee",
        )
    }
}
