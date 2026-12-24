package app.lectrice.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The web page runs the same cases. */
class NotesTest {
    @Test
    fun `what a press does`() {
        for (case in cases(sharedCases("bookmark-press.json"))) {
            val state = when (case["sentence"]) {
                "empty" -> BookmarkState.Empty
                "saved" -> BookmarkState.Saved
                else -> BookmarkState.Noted
            }
            val answer = BookmarkPress.on(state, isSheetOpen = case["card"] == "open")
            assertEquals(case["name"] as String, case["does"], answer.name.lowercase())
        }
    }

    @Test
    fun `reading waits and goes on`() {
        for (case in cases(sharedCases("note-resume.json"))) {
            val player = FakeReading(isPlaying = case["before"] != "paused")
            player.notePause.onWriting()
            assertEquals("waits: ${case["name"]}", false, player.isPlaying)
            @Suppress("UNCHECKED_CAST")
            (case["meanwhile"] as List<String>).forEach(player::happens)
            player.notePause.onWritten()
            assertEquals(case["name"] as String, case["after"] == "playing", player.isPlaying)
        }
    }

    @Test
    fun `during a phone call it waits for the end of the call, too`() {
        val player = FakeReading(isPlaying = true)
        player.notePause.onWriting()
        player.isSoundAway = true
        player.notePause.onWritten()
        assertEquals("the call goes on", false, player.isPlaying)
        player.isSoundAway = false
        player.notePause.onSoundBack()
        assertEquals(true, player.isPlaying)
    }

    @Test
    fun `a call that ends while the note is written changes nothing`() {
        val player = FakeReading(isPlaying = true)
        player.notePause.onWriting()
        player.isSoundAway = true
        player.isSoundAway = false
        player.notePause.onSoundBack()
        assertEquals(false, player.isPlaying)
        player.notePause.onWritten()
        assertEquals(true, player.isPlaying)
    }

    @Test
    fun `a call that hides the app doesn't end the waiting`() {
        val player = FakeReading(isPlaying = true)
        player.notePause.onWriting()
        player.call { player.isAway(3_600_000) }
        assertEquals("the note is still open", false, player.isPlaying)
        player.notePause.onWritten()
        assertEquals(true, player.isPlaying)
    }

    @Test
    fun `after a short look at another app it goes on, after a longer one it stays paused`() {
        for ((awayMs, goesOn) in listOf(3_000L to true, NotePause.SHORT_LOOK_MS to true, NotePause.SHORT_LOOK_MS + 1 to false)) {
            val player = FakeReading(isPlaying = true)
            player.notePause.onWriting()
            repeat(2) { player.isAway(awayMs) }
            assertEquals("the note is still open", false, player.isPlaying)
            player.notePause.onWritten()
            assertEquals("$awayMs ms", goesOn, player.isPlaying)
        }
    }

    @Test
    fun `whatever is decided during a short look counts`() {
        for (decision in listOf("pause", "soundLost", "step")) {
            val player = FakeReading(isPlaying = true)
            player.notePause.onWriting()
            player.isAway(3_000) { player.happens(decision) }
            player.notePause.onWritten()
            assertEquals(decision, false, player.isPlaying)
        }
    }

    @Test
    fun `the time of a call doesn't count, the time before and after it does`() {
        val short = NotePause.SHORT_LOOK_MS
        val long = short + 1
        for ((beforeMs, afterMs, goesOn) in listOf(Triple(short, short, true), Triple(long, 0L, false), Triple(0L, long, false))) {
            val player = FakeReading(isPlaying = true)
            player.notePause.onWriting()
            player.isAway(beforeMs) {
                player.call { player.nowMs += 3_600_000 }
                player.nowMs += afterMs
            }
            player.notePause.onWritten()
            assertEquals("$beforeMs ms before the call, $afterMs ms after it", goesOn, player.isPlaying)
        }
    }

    @Test
    fun `another note in the same call, and a pause in it`() {
        val player = FakeReading(isPlaying = true)
        player.notePause.onWriting()
        player.isSoundAway = true
        player.notePause.onWritten()
        player.notePause.onWriting()
        player.notePause.onSoundBack()
        assertEquals("the second note is being written", false, player.isPlaying)
        player.notePause.onWritten()
        player.happens("pause")
        player.isSoundAway = false
        player.notePause.onSoundBack()
        assertEquals("paused on purpose", false, player.isPlaying)
    }

    /** Tells [notePause] what the real player tells it. */
    private class FakeReading(override var isPlaying: Boolean) : PausingPlayer {
        override var isSoundAway = false
        var nowMs = 5_000L
        val notePause = NotePause(this) { nowMs }

        override fun pause() {
            isPlaying = false
        }

        override fun play() {
            notePause.forget()
            isPlaying = true
        }

        /** In another app for [ms], and then [meanwhile]. */
        fun isAway(ms: Long, meanwhile: () -> Unit = {}) {
            notePause.onOutOfSight()
            nowMs += ms
            meanwhile()
            notePause.onInSight()
        }

        fun call(meanwhile: () -> Unit) {
            isSoundAway = true
            notePause.onSoundAway()
            meanwhile()
            isSoundAway = false
            notePause.onSoundBack()
        }

        fun happens(what: String) {
            when (what) {
                "speed" -> Unit
                "write" -> notePause.onWriting()
                "play" -> play()
                "pause", "soundLost" -> {
                    notePause.forget()
                    isPlaying = false
                }
                "step", "jump" -> notePause.forget()
                // For longer than a look elsewhere.
                "background" -> isAway(NotePause.SHORT_LOOK_MS + 1)
                else -> error("unknown: $what")
            }
        }
    }

    @Test
    fun `too much goes out of what was just typed, and never half an emoji`() {
        assertEquals(NoteText.Fitted("abc", 2), NoteText.fit("abc", caret = 2, maxChars = 3))
        assertEquals("a letter in the middle of a full note", NoteText.Fitted("abc", 1), NoteText.fit("aXbc", caret = 2, maxChars = 3))
        assertEquals("a pasted text", NoteText.Fitted("ab12", 4), NoteText.fit("ab12345", caret = 7, maxChars = 4))
        assertEquals("pasted before the end", NoteText.Fitted("12ab", 2), NoteText.fit("12345ab", caret = 5, maxChars = 4))
        assertEquals("the caret stands before what is too much", NoteText.Fitted("abc", 0), NoteText.fit("abcde", caret = 0, maxChars = 3))
        assertEquals("🐦 is one character", NoteText.Fitted("🐦🐦", 4), NoteText.fit("🐦🐦🐦", caret = 6, maxChars = 2))
    }

    @Test
    fun `what is left is told when it is little`() {
        assertNull(NoteText.roomLeft("a".repeat(899), maxChars = 1_000))
        assertEquals(100, NoteText.roomLeft("a".repeat(900), maxChars = 1_000))
        assertEquals(1, NoteText.roomLeft("🐦".repeat(999), maxChars = 1_000))
        assertEquals(0, NoteText.roomLeft("a".repeat(1_000), maxChars = 1_000))
    }

    @Test
    fun `an emptied field is no note`() {
        assertEquals(listOf(null, null, " a\n"), listOf("", " \n ", " a\n").map(NoteText::toKeep))
        assertEquals("half an emoji goes, a whole one stays", listOf("a🐦b", null), listOf("a\uD83D🐦\uDC26b", "\uD83D").map(NoteText::toKeep))
    }
}
