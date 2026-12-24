package app.lectrice

import app.lectrice.core.data.AndroidTransferRepository
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** What Android may take to another phone or to a cloud. `scripts/check-transfer-rules.sh` looks at the same in an APK. */
class TransferRulesTest {
    private fun read(path: String): Element = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main", path)).documentElement

    private fun Element.children(): List<Element> = (0 until childNodes.length).map(childNodes::item).filterIsInstance<Element>()

    private fun Element.rule() = Triple(tagName, getAttribute("domain"), getAttribute("path"))

    private val onlyOurFolder = listOf(Triple("include", "file", "${AndroidTransferRepository.CARRIED_DIR}/"))

    @Test
    fun `a transfer takes the one folder, and a cloud nothing`() {
        val sections = read("res/xml/data_extraction_rules.xml").children().associateBy { it.tagName }
        assertEquals("another phone system gets nothing", setOf("cloud-backup", "device-transfer"), sections.keys)
        assertEquals(onlyOurFolder, sections.getValue("device-transfer").children().map { it.rule() })
        val domains = listOf("root", "file", "database", "sharedpref", "external")
        val all = domains + (domains - "external").map { "device_$it" }
        assertEquals(all.map { Triple("exclude", it, ".") }, sections.getValue("cloud-backup").children().map { it.rule() })
    }

    @Test
    fun `the older rules take the same folder, from phone to phone only`() {
        val rules = read("res/xml/full_backup_rules.xml").children()
        assertEquals(onlyOurFolder, rules.map { it.rule() })
        assertEquals("deviceToDeviceTransfer", rules.single().getAttribute("requireFlags"))
    }

    @Test
    fun `the app names both, and backups stay off`() {
        val app = read("AndroidManifest.xml").children().single { it.tagName == "application" }
        assertEquals(
            listOf("false", "@xml/data_extraction_rules", "@xml/full_backup_rules"),
            listOf("allowBackup", "dataExtractionRules", "fullBackupContent").map { app.getAttribute("android:$it") },
        )
    }
}
