package app.lectrice.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCatalogTest {
    @Test
    fun `every offered model says which model and build it is`() {
        val models = ModelSpec.entries.map { it.info }

        models.forEach { assertTrue(it.id, it.modelName.isNotBlank() && it.buildName.isNotBlank()) }
        assertEquals("no two cards say the same", models.size, models.map { it.buildLine }.toSet().size)
    }

    /** The daily check on GitHub reads the catalog's source, not the app. */
    @Test
    fun `the link check reads the same models as the app offers`() {
        val list = ProcessBuilder("../../scripts/check-model-links.sh", "--list").redirectErrorStream(true).start()
        val lines = list.inputStream.bufferedReader().readLines()

        assertEquals(ModelSpec.entries.map { "${it.info.id} ${it.info.downloadBytes} ${it.archiveSha256} ${it.url}" }, lines)
        assertEquals(0, list.waitFor())
    }

    @Test
    fun `unfinished downloads of two models never share a file`() {
        assertEquals(ModelSpec.entries.size, ModelSpec.entries.map { it.downloadName }.toSet().size)
    }
}
