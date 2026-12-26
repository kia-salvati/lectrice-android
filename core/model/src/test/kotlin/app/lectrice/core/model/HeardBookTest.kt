package app.lectrice.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

/** The web page runs the same cases. */
class HeardBookTest {
    @Test
    fun `which book is heard, and which one waits`() {
        for (case in cases(sharedCases("heard-book.json"))) {
            val name = case["name"] as String
            val heard = (case["heard"] as Map<*, *>?)?.let(::heardBook)
            val (does, book) = (case["does"] as Map<*, *>).entries.single()
            val isListen = does == "listen"

            val stays = !isListen && HeardBookRules.staysHeard(heard, book as String)
            val after = case["after"] as Map<*, *>
            assertEquals(name, after["heard"] to after["starts"], if (stays) heard?.documentId to null else book to isListen)

            val waits = (case["waits"] as Map<*, *>?)?.let { LeftBook(it["book"] as String, playsAgain = it["goBackPlays"] as Boolean) }
            assertEquals("waits: $name", waits, if (isListen) HeardBookRules.leftBehind(heard) else null)
        }
    }

    private fun heardBook(case: Map<*, *>) =
        HeardBook(case["book"] as String, isListenedTo = case["is"] in setOf("playing", "preparing", "waiting"), wasPlayed = case["played"] as Boolean)
}
