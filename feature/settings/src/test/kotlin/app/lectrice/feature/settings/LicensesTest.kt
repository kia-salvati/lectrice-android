package app.lectrice.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LicensesTest {
    @Test
    fun everyComponentHasItsTexts() {
        val folder = File("../../app/src/main/assets/licenses")
        Licenses.components.flatMap { it.files }.forEach { name -> assertTrue("missing $name", File(folder, name).isFile) }
    }

    /** Fails after an update of a Rust library: run `node scripts/licenses.mjs`. */
    @Test
    fun theRustLibrariesAreTheOnesInTheLockFile() {
        val locked = Regex("name = \"(.+)\"\nversion = \"(.+)\"").findAll(File("../../Cargo.lock").readText()).map { "${it.groupValues[1]} ${it.groupValues[2]}" }.toSet()
        val listed = File("../../app/src/main/assets/licenses/rust-crates.txt").readText().split("\n\n")[1].lines().map { it.substringBefore(" (") }
        assertEquals(emptyList<String>(), listed.filterNot(locked::contains))
        assertTrue("only ${listed.size}", listed.size > 100)
    }
}
