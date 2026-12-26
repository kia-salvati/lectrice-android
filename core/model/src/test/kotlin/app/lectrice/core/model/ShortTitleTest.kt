package app.lectrice.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

/** The web page runs the same cases. */
class ShortTitleTest {
    @Test
    fun `a title where there is little room`() {
        for (case in cases(sharedCases("short-title.json"))) {
            assertEquals(case["name"] as String, case["short"], shortTitle(case["title"] as String, case["max"].int()))
        }
    }
}
