package app.lectrice.core.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The same cases as the page's test (`frontend/tests/utils.test.ts`). */
class ListItemsTest {
    @Test
    fun `a list item with a printed number or letter gets no bullet`() {
        listOf("1. Light the lamp", "12) Close the gate", "2 - Caching", "(a) Copper", "c. Copper lamps").forEach { assertTrue(it, ListItems.hasOwnMarker(it)) }
        listOf("Light the lamp", "1.5 litres of oil", "2026. A good year", "A. Keeper wrote it", "e.g. a lamp", "").forEach { assertFalse(it, ListItems.hasOwnMarker(it)) }
    }
}
