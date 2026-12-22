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
}
