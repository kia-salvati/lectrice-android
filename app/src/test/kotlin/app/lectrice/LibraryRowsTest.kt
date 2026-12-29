package app.lectrice

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import app.lectrice.core.model.BookProgress
import app.lectrice.core.model.Paper
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.RoughTime
import app.lectrice.core.model.StatusPart
import app.lectrice.feature.library.CardPlayLabel
import app.lectrice.feature.library.ContinueCard
import app.lectrice.feature.library.InPlayer
import app.lectrice.feature.library.LibraryBanner
import app.lectrice.feature.library.LibraryUiState
import app.lectrice.feature.library.RecentRow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What a row of the library says of its book, and that all of it can be read. Leaves pictures. */
@RunWith(RobolectricTestRunner::class)
@Config(application = AppWithoutCore::class)
class LibraryRowsTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = AppForTests()
    private var window: TestWindow? = null

    private fun row(id: String, title: String, progress: BookProgress, seconds: Double?, pages: String, opened: String, inPlayer: InPlayer? = null) =
        RecentRow(id, title, title.filter { it.isUpperCase() }.take(2), title.length % 6, progress, RoughTime.of(progress, seconds), pages, opened, inPlayer)

    private val longTitle = "The Very Long Voyage of a Small Paper Boat Around Every Harbour of the North"
    private val rows = listOf(
        row("begun", "Harbour Notes", BookProgress.Started(34), 14_000.0, "589 pages", "opened 2 hours ago"),
        row("long", longTitle, BookProgress.Started(8), 40_000.0, "1,204 pages", "opened 11 months ago"),
        row("new", "Copper Lamps", BookProgress.New, 21_500.0, "312 pages", "opened just now"),
        row("read", "Quiet Gardens", BookProgress.Finished, null, "48 pages", "opened last week"),
        row("nearly", "Kites", BookProgress.Started(99), 20.0, "1 page", "opened yesterday"),
        row("older", "Winter Bread", BookProgress.Started(7), null, "230 pages", "opened 3 weeks ago"),
    )

    private val card = ContinueCard(
        "card", "The Lighthouse Keeper’s Garden", BookProgress.Started(49), listOf(StatusPart("Ch. 7"), StatusPart("Salt and Roses", shrinks = true), StatusPart("p. 265")), "4 h 12 min left",
        CardPlayLabel.FromPage("The Lighthouse Keeper’s Garden", "265"),
    )

    private fun open(size: String) {
        app.library = LibraryUiState(loading = false, recent = rows)
        window = TestWindow(app, compose, size)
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

    /** The texts that are drawn, with how they are laid out. */
    private fun drawn(words: String): List<Pair<SemanticsNode, TextLayoutResult>> =
        compose.onAllNodes(hasText(words, substring = true), useUnmergedTree = true).fetchSemanticsNodes().filter { it.layoutInfo.isPlaced }.map { node ->
            node to mutableListOf<TextLayoutResult>().also { node.config[SemanticsActions.GetTextLayoutResult].action!!(it) }.single()
        }

    private fun SemanticsNode.words() = config[SemanticsProperties.Text].single().text

    /** The lines of a text as they stand on the screen. */
    private fun TextLayoutResult.lines() = (0 until lineCount).map { layoutInput.text.text.substring(getLineStart(it), getLineEnd(it)) }

    private fun facts(): List<List<String>> = drawn("page").map { (_, layout) -> layout.lines().map { it.trim() } }

    // ===== what it says =====

    @Test
    fun `the time has room beside the pages also on a narrow phone, and the date goes first`() {
        open("w360dp-h780dp-xhdpi")
        val expected = listOf(
            listOf("589 pages · 3 h 55 min left"), listOf("1,204 pages · 11 h 5 min left"), listOf("312 pages · about 6 h"), listOf("48 pages · opened last week"),
            listOf("1 page · under a minute left"), listOf("230 pages", "opened 3 weeks ago"),
        )
        assertEquals(expected, facts())
        close()
        open("w800dp-h780dp-xhdpi")
        assertEquals("with room for all of it", listOf("589 pages · 3 h 55 min left · opened 2 hours ago"), facts().first())
    }

    @Test
    fun `nothing is cut, no word is broken and the percent stay in their place, whatever the size of the letters`() {
        for (size in listOf("w360dp-h2400dp-xhdpi", "w412dp-h2400dp-xhdpi")) {
            open(size)
            for (scale in listOf(1f, 1.3f, 1.5f, 1.8f, 2f)) {
                then { app.fontScale = scale }
                val texts = listOf("page", "\u00A0%", "New", "Finished").flatMap(::drawn)
                assertEquals("$size at $scale", rows.size * 2, texts.size)
                for ((node, layout) in texts) {
                    val name = "“${node.words()}” $size at $scale"
                    assertTrue("$name is cut", !layout.didOverflowHeight && (0 until layout.lineCount).all { layout.getLineRight(it) <= layout.size.width + 1 })
                    assertTrue("$name: ${layout.lines()}", layout.lines().dropLast(1).all { it.last().isWhitespace() })
                    assertTrue(name, node.boundsInRoot.right <= compose.onRoot().fetchSemanticsNode().boundsInRoot.right - 16 * layout.layoutInput.density.density)
                }
                val words = drawn("\u00A0%") + drawn("New") + drawn("Finished")
                assertTrue("$size at $scale", words.all { (_, layout) -> layout.lineCount == 1 })
            }
            app.fontScale = 1f
            close()
        }
    }

    @Test
    fun `a row is as high as before, with one line under the title`() {
        open("w360dp-h780dp-xhdpi")
        val row = compose.onNode(hasText("Harbour Notes")).fetchSemanticsNode()
        assertEquals(72f, row.boundsInRoot.height / row.layoutInfo.density.density, 0.5f)
    }

    // ===== TalkBack =====

    private fun spoken(): List<String> = compose.onAllNodes(hasText("page", substring = true)).fetchSemanticsNodes().mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.single() }

    @Test
    fun `TalkBack reads a row as one sentence`() {
        open("w412dp-h2400dp-xhdpi")
        val expected = listOf(
            "Harbour Notes, 34 percent read, 3 hours 55 minutes left, 589 pages, opened 2 hours ago",
            "$longTitle, 8 percent read, 11 hours 5 minutes left, 1,204 pages, opened 11 months ago",
            "Copper Lamps, new, about 6 hours long, 312 pages, opened just now",
            "Quiet Gardens, finished, 48 pages, opened last week",
            "Kites, 99 percent read, under a minute left, 1 page, opened yesterday",
            "Winter Bread, 7 percent read, 230 pages, opened 3 weeks ago",
        )
        assertEquals(expected, spoken())
        then { app.library = app.library.copy(recent = listOf(rows[0], rows[3]).map { it.copy(inPlayer = InPlayer.Sounds) }) }
        assertEquals(
            listOf("Harbour Notes, in the player, 34 percent read, 3 hours 55 minutes left, 589 pages, opened 2 hours ago", "Quiet Gardens, in the player, finished, 48 pages, opened last week"),
            spoken(),
        )
    }

    /** The actions of TalkBack's menu at the row or the card of a book. */
    private fun actionsAt(title: String) = compose.onAllNodes(hasText(title)).fetchSemanticsNodes().firstNotNullOf { it.config.getOrNull(SemanticsActions.CustomActions) }

    @Test
    fun `TalkBack offers what the sheet of a held book does, and an export only where there is a voice`() {
        open("w412dp-h2400dp-xhdpi")
        then { app.library = app.library.copy(continueCard = card) }
        for (title in listOf("Harbour Notes", card.title)) assertEquals(title, listOf("Export audiobook", "Rename…", "Remove from library"), actionsAt(title).map { it.label })
        actionsAt("Harbour Notes").first().action()
        actionsAt(card.title).first().action()
        assertEquals(listOf<Any?>("begun", "card"), app.libraryAsked.filter { it.first == "exportBook" }.map { it.second })

        then { app.library = app.library.copy(banner = LibraryBanner.VoiceNotInstalled) }
        assertEquals(listOf("Rename…", "Remove from library"), actionsAt("Harbour Notes").map { it.label })
    }

    // ===== which rows are seen =====

    private fun seen(): Set<*> = app.libraryAsked.last { it.first == "rowsSeen" }.second as Set<*>

    @Test
    fun `the library tells which rows are seen, and none while the list moves or is gone`() {
        open("w412dp-h892dp-xhdpi")
        then { app.library = app.library.copy(recent = List(60) { rows[0].copy(documentId = "row-$it", title = "Invented Book ${it + 1}") }) }
        assertTrue("${seen()}", "row-0" in seen() && "row-30" !in seen())

        compose.mainClock.autoAdvance = false
        compose.onNode(hasScrollAction()).performTouchInput { swipeUp(durationMillis = 100) }
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        assertEquals("it is still moving", emptySet<Any>(), seen())
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertTrue("${seen()}", "row-0" !in seen() && seen().any { it.toString().startsWith("row-") })

        then { app.navigator.push(Screen.Settings) }
        assertEquals(emptySet<Any>(), seen())
        then { app.navigator.pop() }
        assertTrue(seen().isNotEmpty())
    }

    // ===== pictures =====

    @Test
    fun pictures() {
        val heard = PlaybackState(documentId = "begun", status = PlaybackStatus.Playing, wasPlayed = true, title = "Harbour Notes", pageLabel = "265")
        for (size in listOf("w360dp-h780dp-xhdpi", "w412dp-h892dp-xhdpi", "w800dp-h600dp-xhdpi")) {
            open(size)
            for (paper in listOf(Paper.Light, Paper.Dark)) for (scale in listOf(1f, 1.5f, 2f)) {
                val name = "rows-${size.substring(1, 4)}-${(scale * 100).toInt()}-${paper.id}"
                then { app.paper = paper; app.fontScale = scale }
                compose.onRoot().picture(name)
                then { app.player.state.value = heard; app.library = app.library.copy(recent = listOf(rows[0].copy(inPlayer = InPlayer.Sounds)) + rows.drop(1)) }
                compose.onRoot().picture("$name-heard")
                val ended = row("begun", "Harbour Notes", BookProgress.Finished, null, "589 pages", "opened 2 hours ago", InPlayer.Silent)
                then { app.player.state.value = heard.copy(status = PlaybackStatus.Finished); app.library = app.library.copy(recent = listOf(ended) + rows.drop(1)) }
                compose.onRoot().picture("$name-heard-ended")
                then { app.player.state.value = PlaybackState(); app.library = app.library.copy(recent = rows, continueCard = card) }
                compose.onRoot().picture("$name-card")
                then { app.library = app.library.copy(continueCard = null) }
                compose.scrollToEnd()
                compose.onRoot().picture("$name-end")
                compose.onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -20_000f) }
            }
            app.fontScale = 1f
            app.paper = Paper.Light
            close()
        }
    }
}
