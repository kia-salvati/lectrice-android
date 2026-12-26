package app.lectrice.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.lectrice.core.model.AppMessage
import app.lectrice.core.model.Paper
import app.lectrice.core.model.SmallPlayerWords
import app.lectrice.core.model.shortTitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The small player, "Listen to …" and the messages on narrow and wide phones, with usual and large letters. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w900dp-h2400dp-xhdpi")
class BottomDrawingsTest {
    @get:Rule val compose = createComposeRule()
    private var width by mutableStateOf(412)
    private var fontScale by mutableStateOf(1f)
    private var paper by mutableStateOf(Paper.Light)
    private var words by mutableStateOf(SmallPlayerWords.Plays)
    private var title by mutableStateOf(SHORT)
    private var isInLibrary by mutableStateOf(false)
    private var hasSleepTimer by mutableStateOf(false)
    private var isOnItsWay by mutableStateOf(false)
    private var message by mutableStateOf<AppMessage?>(null)
    private val done = mutableListOf<String>()
    private val actions = object : SmallPlayerActions {
        override fun openBook() { done += "book" }
        override fun playPause() { done += "play" }
        override fun previous() { done += "previous" }
        override fun next() { done += "next" }
        override fun openLibrary() { done += "library" }
    }

    private fun show(content: @Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            LectriceTheme(paper) { Box(Modifier.width(width.dp).background(LectriceTheme.colors.bg).testTag(SCREEN)) { content() } }
        }
    }

    @Composable
    private fun Player(words: SmallPlayerWords = this.words, title: String = this.title, isInLibrary: Boolean = this.isInLibrary) =
        SmallPlayer(words, title, "265", hasSleepTimer, isInLibrary, actions)

    @Composable
    private fun Messages(message: AppMessage? = this.message) =
        MessageBar(message, onAction = { done += "action $it" }, onHold = { done += "hold $it" }, Modifier.padding(horizontal = 16.dp))

    private fun eachSize(check: (String) -> Unit) {
        for (wide in listOf(360, 412, 868)) for (scale in listOf(1f, 2f)) {
            width = wide
            fontScale = scale
            compose.waitForIdle()
            check("$wide dp, ${(scale * 100).toInt()} %")
        }
    }

    private fun nodes(matcher: SemanticsMatcher, merged: Boolean = true): List<SemanticsNode> = compose.onAllNodes(matcher, useUnmergedTree = !merged).fetchSemanticsNodes()

    private fun SemanticsNode.layout(): TextLayoutResult = mutableListOf<TextLayoutResult>().also { config[SemanticsActions.GetTextLayoutResult].action!!(it) }.single()

    private fun SemanticsNode.shownText() = config[SemanticsProperties.Text].joinToString("") { it.text }

    private val density get() = compose.density.density

    /** Texts that lose something at their end or at the edge of their box. */
    private fun cutTexts(): List<SemanticsNode> = nodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), merged = false).filter { node ->
        val text = node.layout()
        val widest = (0 until text.lineCount).maxOf { text.getLineRight(it) - text.getLineLeft(it) }
        text.isLineEllipsized(text.lineCount - 1) || text.multiParagraph.didExceedMaxLines || text.multiParagraph.height > node.size.height + 1 || widest > node.size.width + 1
    }

    private fun assertTouchTargets(where: String) {
        val small = nodes(hasClickAction()).filter { it.size.width < 48 * density - 1 || it.size.height < 48 * density - 1 }
        assertEquals("$where: too small for a finger", emptyList<Any>(), small.map { it.config.getOrNull(SemanticsProperties.ContentDescription) to it.size })
    }

    @Test
    fun `in every state and size only the name is cut, and it keeps 120 dp`() {
        var cutNames = 0
        show { Player() }
        for (state in SmallPlayerWords.entries) for (name in listOf(SHORT, LONG, RIGHT_TO_LEFT, "")) for (library in listOf(false, true)) for (timer in listOf(false, true)) {
            words = state
            title = name
            isInLibrary = library
            hasSleepTimer = timer
            eachSize { size ->
                val where = "$state, “${shortTitle(name)}”, library $library, timer $timer, $size"
                for (cut in cutTexts()) {
                    assertEquals(where, isolated(shortTitle(name)), cut.shownText())
                    cutNames++
                    assertTrue("$where: the name has ${cut.size.width / density} dp", cut.size.width >= 120 * density - 1)
                }
                assertTouchTargets(where)
            }
        }
        assertTrue("a long name is cut somewhere, else this looks at nothing", cutNames > 0)
    }

    @Test
    fun `it stands where the reader's pill stands, and in the library beside the round button`() {
        show { Player() }
        val pill = { compose.onNodeWithContentDescription("Player").getBoundsInRoot() }
        assertEquals(listOf(12.dp, 400.dp, 56.dp), pill().let { listOf(it.left, it.right, it.height) })
        isInLibrary = true
        fontScale = 2f
        compose.waitForIdle()
        assertEquals(listOf(12.dp, (412 - 84).dp, 72.dp), pill().let { listOf(it.left, it.right, it.height) })
        assertEquals(12.dp, compose.onNodeWithTag(SCREEN).getBoundsInRoot().bottom - pill().bottom)
    }

    @Test
    fun `the first part gives way first`() {
        val widths = PlayerPart.entries.associateWith { 10 }
        assertEquals(widths.keys, partsThatFit(widths, room = 180, name = 100))
        assertEquals(widths.keys - PlayerPart.Bars, partsThatFit(widths, room = 179, name = 100))
        assertEquals(widths.keys - PlayerPart.Bars - PlayerPart.Page, partsThatFit(widths, room = 169, name = 100))
        assertEquals(emptySet<PlayerPart>(), partsThatFit(widths, room = 20, name = 100))
    }

    @Test
    fun `the presses`() {
        show { Player() }
        compose.onNodeWithContentDescription("Previous sentence").performClick()
        compose.onNodeWithContentDescription("Pause").performClick()
        compose.onNodeWithContentDescription("Next sentence").performClick()
        compose.onNodeWithText(isolated(SHORT)).performClick()
        assertEquals(listOf("previous", "play", "next", "book"), done)
        done.clear()
        words = SmallPlayerWords.Finished
        width = 868
        compose.onNodeWithText("Start again").performClick()
        compose.onNodeWithText("Library").performClick()
        assertEquals(listOf("play", "library"), done)
        isInLibrary = true
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodesWithText("Library").fetchSemanticsNodes().size)
        words = SmallPlayerWords.Stopped
        compose.waitForIdle()
        assertEquals("only the way to the book", 1, nodes(hasClickAction()).size)
    }

    @Test
    fun `TalkBack gets the whole title, and what had to give way as actions`() {
        title = LONG
        hasSleepTimer = true
        show { Player() }
        val name = { nodes(hasClickAction()).single { it.config.getOrNull(SemanticsProperties.ContentDescription)?.single()?.startsWith("Back to") == true }.config }
        assertEquals(listOf("Back to \u2068$LONG\u2069, page 265, sleep timer on"), name()[SemanticsProperties.ContentDescription])
        assertEquals(emptyList<String>(), name()[SemanticsActions.CustomActions].map { it.label })
        width = 360
        fontScale = 2f
        words = SmallPlayerWords.Finished
        compose.waitForIdle()
        assertEquals(listOf("Library"), name()[SemanticsActions.CustomActions].map { it.label })
        words = SmallPlayerWords.Paused
        isInLibrary = true
        compose.waitForIdle()
        val hidden = name()[SemanticsActions.CustomActions]
        assertEquals(listOf("Previous sentence", "Next sentence"), hidden.map { it.label })
        hidden.forEach { it.action() }
        assertEquals(listOf("previous", "next"), done)
    }

    private fun said() = nodes(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)).single().config[SemanticsProperties.ContentDescription].single()

    @Test
    fun `only a change of the state is said, never the page`() {
        show { Player() }
        val all = SmallPlayerWords.entries.map { state ->
            words = state
            compose.waitForIdle()
            said()
        }
        assertEquals(listOf("Playing", "Playing", "Paused", "Preparing audio…", "Finished", "The voice stopped"), all)
    }

    @Test
    fun `listen to another book, in every size`() {
        show { ListenButton(title, isOnItsWay, onListen = { done += "listen" }, onChapters = { done += "chapters" }) }
        for (name in listOf(SHORT, LONG, RIGHT_TO_LEFT, "")) {
            title = name
            eachSize { size ->
                // Wide letters at their largest on the narrowest phone: the title loses its end in the second line, "Listen to" nothing.
                if (name != RIGHT_TO_LEFT || width != 360 || fontScale != 2f) assertEquals("“${shortTitle(name)}”, $size", emptyList<String>(), cutTexts().map { it.shownText() })
                assertTouchTargets("listen, $size")
            }
        }
        title = LONG
        compose.onNodeWithContentDescription("Listen to \u2068$LONG\u2069").performClick()
        compose.onNodeWithContentDescription("Chapters and find").performClick()
        isOnItsWay = true
        compose.onNodeWithContentDescription("Listen to \u2068$LONG\u2069").assertIsDisplayed()
        assertEquals(listOf("listen", "chapters"), done)
    }

    @Test
    fun `every message in every size, its button and what is said`() {
        show { Messages() }
        assertEquals("", said())
        for (each in MESSAGES) {
            message = each
            eachSize { size ->
                assertEquals("$each, $size", emptyList<String>(), cutTexts().map { it.shownText() })
                assertTouchTargets("$each, $size")
            }
        }
        val waits = AppMessage.Waits("a", LONG, "265")
        message = waits
        compose.waitForIdle()
        assertEquals("\u2068$LONG\u2069 waits at page 265", said())
        done.clear()
        compose.onNodeWithContentDescription("Go back to \u2068$LONG\u2069").performClick()
        assertEquals(listOf("action $waits"), done.filter { it.startsWith("action") })
        message = null
        compose.waitForIdle()
        assertEquals("", said())
    }

    @Test
    fun `under the text, the button of a message stands at the right end`() {
        message = AppMessage.Waits("a", LONG, "265")
        show { Messages() }
        val text = { compose.onNodeWithText("waits at", substring = true).getBoundsInRoot() }
        val button = { compose.onNodeWithText("Go back").getBoundsInRoot() }
        assertEquals("beside it", text().right + 8.dp, button().left)
        width = 360
        fontScale = 2f
        compose.waitForIdle()
        assertTrue(button().top >= text().bottom)
        assertEquals(360.dp - 16.dp - 8.dp, button().right)
    }

    @Test
    fun `a finger holds a message, also when it goes under the finger`() {
        message = AppMessage.ComputerLost
        show { Messages() }
        compose.waitForIdle()
        done.clear()
        val text = compose.onNodeWithText("Your computer", substring = true)
        text.performTouchInput { down(center) }
        compose.waitForIdle()
        assertEquals(listOf("hold true"), done)
        text.performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(listOf("hold true", "hold false"), done)
        text.performTouchInput { down(center) }
        compose.waitForIdle()
        message = null
        compose.waitForIdle()
        assertEquals("hold false", done.last())
    }

    @Test
    fun `what covers a screen says so for as long as it is there`() {
        val cover = ScreenCover()
        var covers by mutableStateOf(0)
        show { CompositionLocalProvider(LocalScreenCover provides cover) { repeat(covers) { key(it) { CoversScreen() } } } }
        val seen = listOf(0, 1, 2, 1, 0).map { count ->
            covers = count
            compose.waitForIdle()
            cover.isCovered
        }
        assertEquals(listOf(false, true, true, true, false), seen)
    }

    @Test
    fun `without a frame nothing is taken and nothing is covered`() {
        var room = 1.dp
        show { room = LocalBottomRoom.current; CoversScreen(); assertNull(LocalScreenCover.current) }
        compose.waitForIdle()
        assertEquals(0.dp, room)
    }

    @Test
    fun `pictures of all of it`() {
        show {
            Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                SmallPlayerWords.entries.forEach { Player(it, SHORT, isInLibrary = false) }
                listOf(SmallPlayerWords.Plays, SmallPlayerWords.Paused, SmallPlayerWords.Finished, SmallPlayerWords.Stopped).forEach { Player(it, LONG, isInLibrary = true) }
                Player(SmallPlayerWords.Paused, RIGHT_TO_LEFT, isInLibrary = false)
                listOf(SHORT, LONG, RIGHT_TO_LEFT).forEach { ListenButton(it, isOnItsWay = it == LONG, {}, {}) }
            }
        }
        hasSleepTimer = true
        eachPicture("player")
    }

    @Test
    fun `pictures of the messages`() {
        show { Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { MESSAGES.forEach { key(it) { Messages(it) } } } }
        eachPicture("messages")
    }

    private fun eachPicture(name: String) {
        for (each in listOf(Paper.Light, Paper.Dark, Paper.StrongDark)) {
            paper = each
            eachSize { size -> compose.onNodeWithTag(SCREEN).picture("$name-${each.id}-${size.filter { it.isLetterOrDigit() }}") }
        }
    }

    private companion object {
        const val SCREEN = "screen"
        const val SHORT = "The Long Book"
        const val RIGHT_TO_LEFT = "מדריך קצר לרחובות השקטים של ערי הצפון הישנות"
        val LONG = "A Field Guide to the Quiet Streets of Northern Towns ".repeat(4).take(200).trim()
        val MESSAGES = listOf(
            AppMessage.Waits("a", SHORT, "265"),
            AppMessage.Waits("a", LONG, "265"),
            AppMessage.Waits("a", RIGHT_TO_LEFT, "265"),
            AppMessage.Added("b", "Autumn-Report.pdf"),
            AppMessage.AlreadyThere("b"),
            AppMessage.SeveralAdded(5),
            AppMessage.SentenceLeftOut,
            AppMessage.ComputerLost,
            AppMessage.NotAdded,
            AppMessage.PlaceNotSaved(isStorageFull = true),
            AppMessage.PlaceNotSaved(isStorageFull = false),
            AppMessage.NoChapters,
            AppMessage.NotOpened(LONG),
            AppMessage.ModelNotLoaded("Full quality", "Fast", lowMemory = false),
            AppMessage.ModelNotLoaded("Full quality", "Fast", lowMemory = true),
        )
    }
}
