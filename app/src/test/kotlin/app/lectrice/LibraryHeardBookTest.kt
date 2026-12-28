package app.lectrice

import android.provider.Settings
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import app.lectrice.core.model.AppMessage
import app.lectrice.core.model.BookProgress
import app.lectrice.core.model.Paper
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.feature.library.DamagedLine
import app.lectrice.feature.library.ImportRow
import app.lectrice.feature.library.InPlayer
import app.lectrice.feature.library.LibraryBanner
import app.lectrice.feature.library.LibraryUiState
import app.lectrice.feature.library.RemoveConfirm
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The library while there is a small player, and what is said before the heard book is removed. Leaves pictures. */
@RunWith(RobolectricTestRunner::class)
@Config(application = AppWithoutCore::class)
class LibraryHeardBookTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = AppForTests()
    private var window: TestWindow? = null

    private val plays = PlaybackState(documentId = "row-5", status = PlaybackStatus.Playing, wasPlayed = true, title = "Invented Book 6", pageLabel = "265")

    /** With the card, and nothing in the player. Long enough that the end of the list is far away. */
    private val plain = app.library.let { it.copy(recent = List(40) { index -> it.recent.first().copy(documentId = "row-$index", title = "Invented Book ${index + 1}", hue = index % 6) }) }

    /** As the view model puts it, with this row in the player. */
    private fun heard(index: Int, mark: InPlayer = InPlayer.Sounds, whole: LibraryUiState = plain): LibraryUiState {
        val row = whole.recent.first { it.documentId == "row-$index" }
        return whole.copy(continueCard = null, recent = listOf(row.copy(progress = BookProgress.Started(46), inPlayer = mark)) + whole.recent.first().copy(documentId = "a", title = "The Invented Book") + (whole.recent - row))
    }

    private fun open(qualifiers: String = "w412dp-h892dp-xhdpi") {
        window = TestWindow(app, compose, qualifiers)
    }

    @After
    fun close() {
        window?.close()
        window = null
        compose.waitForIdle()
    }

    private fun then(change: () -> Unit) {
        change()
        compose.waitForIdle()
    }

    private val inSmallPlayer = hasAnyAncestor(hasContentDescription("Player"))

    private fun press(words: String) = then { compose.onNode((hasContentDescription(words, substring = true) or hasText(words, substring = true)) and hasClickAction() and !inSmallPlayer).performSemanticsAction(SemanticsActions.OnClick) }

    // ===== its row =====

    private fun looksOfItsRow(state: LibraryUiState): Int {
        compose.mainClock.autoAdvance = false
        app.library = state
        val row = compose.onNode(hasContentDescription("in the player", substring = true))
        val looks = List(30) {
            compose.waitForIdle()
            compose.mainClock.advanceTimeByFrame()
            row.captureToImage().asAndroidBitmap().let { bitmap -> IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }.toList() }
        }
        compose.mainClock.autoAdvance = true
        app.library = plain
        compose.waitForIdle()
        // Its first frame can be the one before the change.
        return looks.drop(2).distinct().size
    }

    @Test
    fun `its bars move while the voice is heard, and stand still else`() {
        open()
        assertTrue(looksOfItsRow(heard(5, InPlayer.Sounds)) > 5)
        assertEquals(1, looksOfItsRow(heard(5, InPlayer.Silent)))
    }

    @Test
    fun `its bars stand still when Android's animations are off`() {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        open()
        assertEquals(1, looksOfItsRow(heard(5, InPlayer.Sounds)))
    }

    // ===== the list under the finger =====

    /** Each book that is seen, and where. */
    private fun rows(): Map<String, Float> = compose.onAllNodes(hasContentDescription("percent read", substring = true)).fetchSemanticsNodes()
        .associate { it.config[SemanticsProperties.ContentDescription].first().substringBefore(',') to it.boundsInRoot.top }

    private fun scrollBy(px: Float) = then { compose.onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, px) } }

    private val full = plain.copy(listFailed = true, banner = LibraryBanner.VoiceNotInstalled, damaged = DamagedLine(1, "The Ferry", listOf("ferry.pdf")), imports = List(2) { ImportRow(it.toLong(), "$it.pdf", running = it == 0) })

    @Test
    fun `another book comes to the top - the rows that somebody looks at stay where they are`() {
        open()
        val changes = listOf(
            "the card goes" to (plain to heard(5)),
            "the card goes, with more above the books" to (full to heard(5, whole = full)),
            "another book is heard" to (heard(5) to heard(7)),
            "the small player goes" to (heard(5) to plain),
        )
        // Also with the book that went up, or was up, as the first one that is seen.
        for ((name, change) in changes) for (px in listOf(300f, 500f, 700f, 1_100f, 1_500f, 1_600f, 1_700f)) {
            then { app.library = LibraryUiState() }
            then { app.library = change.first }
            scrollBy(px)
            val before = rows()
            then { app.library = change.second }
            val after = rows()
            val books = listOf(change.first, change.second).mapNotNull { it.recent.firstOrNull { row -> row.inPlayer != null }?.title }
            val others = (before.keys.intersect(after.keys) - books.toSet() - "The Invented Book").sortedBy { before.getValue(it) }
            assertEquals("$name at $px: the first one", before[others.first()], after[others.first()])
            // Below the book that went up, or came back, they close the gap or make room.
            val gap = books.flatMap { listOfNotNull(before[it], after[it]) }.filter { it > before.getValue(others.first()) }.minOrNull() ?: Float.MAX_VALUE
            val stay = others.filter { before.getValue(it) < gap }
            assertEquals("$name at $px", stay.associateWith { before[it] }, stay.associateWith { after[it] })
        }
    }

    @Test
    fun `at the top it stays at the top`() {
        open()
        val top = { compose.onNodeWithText("Lectrice").fetchSemanticsNode().boundsInRoot.top }
        val before = top()
        for (state in listOf(heard(5), heard(7), plain)) {
            then { app.library = state }
            assertEquals(before, top())
        }
    }

    // ===== the menu of the round button =====

    @Test
    fun `a message stands above the import menu, not on it`() {
        open()
        for (state in listOf(PlaybackState(), plays)) for (scale in listOf(1f, 2f)) {
            app.fontScale = scale
            then { app.player.state.value = state }
            press("Open PDF")
            then { app.messages.post(AppMessage.Added("d", "invented.pdf")) }
            compose.onRoot().picture("library-menu-message-${state.wasPlayed}-${(scale * 100).toInt()}")
            val message = compose.onNodeWithText("invented.pdf", substring = true, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val menu = compose.onNode(hasText("PDF", substring = true) and hasClickAction()).fetchSemanticsNode().boundsInRoot
            assertTrue("$message above $menu", message.bottom <= menu.top)
            press("Open PDF")
            then { app.messages.press(AppMessage.Added("d", "invented.pdf")) }
        }
    }

    // ===== the question before a removal =====

    private val stops = hasText("The voice stops reading it.")

    private fun isSaid() = compose.onAllNodes(stops).fetchSemanticsNodes().isNotEmpty()

    private val confirm = RemoveConfirm("row-5", "Invented Book 6", freesBytes = 64_000_000, hasRunningExport = false, exportCount = 0, exportBytes = 0)

    @Test
    fun `both questions say that the voice stops, as long as it is this book's`() {
        app.player.state.value = plays
        open()
        for ((listenedTo, says) in listOf("row-5" to true, null to false, "row-1" to false, "row-5" to true)) {
            then { app.library = heard(5).copy(removeConfirm = confirm, listenedToId = listenedTo) }
            assertEquals("library, $listenedTo", says, isSaid())
        }
        then { app.library = heard(5) }

        then { app.navigator.push(Screen.Storage()) }
        press("Invented Book 6")
        press("Remove from library")
        for ((listenedTo, says) in listOf("row-5" to true, null to false, "row-1" to false)) {
            then { app.storage = app.storage.copy(listenedToId = listenedTo) }
            assertEquals("storage, $listenedTo", says, isSaid())
        }
    }

    private fun withExports() = app.storage.copy(books = app.storage.books.map { if (it.documentId == "row-5") it.copy(hasRunningExport = true, exportCount = 1) else it })

    /** There is no Undo in Storage. */
    @Test
    fun `Storage's question says what can't be taken back, and that an export ends`() {
        app.storage = withExports()
        open()
        then { app.navigator.push(Screen.Storage()) }
        press("Invented Book 6")
        press("Remove from library")
        val isSaid = { words: String -> compose.onAllNodes(hasText(words, substring = true)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(true to true, isSaid("This can’t be undone") to isSaid("Its export in progress is cancelled."))
        then { app.storage = app.storage.copy(books = app.storage.books.map { it.copy(hasRunningExport = false) }) }
        assertEquals(true to false, isSaid("This can’t be undone") to isSaid("Its export in progress is cancelled."))
    }

    // ===== pictures =====

    @Test
    fun pictures() {
        val states = mapOf(
            "plays" to (plays to InPlayer.Sounds), "paused" to (plays.copy(status = PlaybackStatus.Paused) to InPlayer.Silent),
            "finished" to (plays.copy(status = PlaybackStatus.Finished) to InPlayer.Silent), "stopped" to (plays.copy(status = PlaybackStatus.VoiceFailed) to InPlayer.Silent),
        )
        for (size in listOf("w360dp-h640dp-xhdpi", "w412dp-h892dp-xhdpi")) {
            open(size)
            for (scale in listOf(1f, 2f)) for (paper in listOf(Paper.Light, Paper.Dark, Paper.StrongDark)) {
                app.fontScale = scale
                app.paper = paper
                val name = "library-${size.substring(1, 4)}-${(scale * 100).toInt()}-${paper.id}"
                for ((state, shown) in states) {
                    then { app.player.state.value = shown.first; app.library = heard(5, shown.second) }
                    compose.onRoot().picture("$name-$state")
                }
                then { app.library = heard(5).copy(removeConfirm = confirm, listenedToId = "row-5") }
                compose.onRoot().picture("$name-question")
                then { app.library = heard(5) }
                then { app.storage = app.storage.copy(listenedToId = "row-5"); app.navigator.push(Screen.Storage()) }
                press("Invented Book 6")
                press("Remove from library")
                compose.onRoot().picture("$name-question-storage")
                val before = app.storage
                then { app.storage = withExports() }
                compose.onRoot().picture("$name-question-storage-exports")
                app.storage = before
                then { app.navigator.resetTo(Screen.Library) }
            }
            close()
        }
    }
}
