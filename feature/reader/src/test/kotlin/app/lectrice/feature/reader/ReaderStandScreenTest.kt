package app.lectrice.feature.reader

import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.designsystem.LocalScreenCover
import app.lectrice.core.designsystem.ScreenCover
import app.lectrice.core.designsystem.SmallPlayer
import app.lectrice.core.designsystem.SmallPlayerActions
import app.lectrice.core.model.BlockKind
import app.lectrice.core.model.BookmarkState
import app.lectrice.core.model.FigureImage
import app.lectrice.core.model.PageLook
import app.lectrice.core.model.Paper
import app.lectrice.core.model.PlaybackSpeed
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.SleepTimer
import app.lectrice.core.model.SmallPlayerWords
import app.lectrice.core.model.StatusPart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

/** The whole screen of a book that is heard, of one that is only shown, and what happens when the one becomes the other. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h800dp-xhdpi")
class ReaderStandScreenTest {
    @get:Rule val compose = createComposeRule()

    private val outline = List(6) { OutlineRow(it, "Chapter ${it + 1}", 1, "${it + 1}", it * 9, onPath = it == 3) }
    private val code = testBlocks[11].copy(kind = BlockKind.Code, boxText = "page.show();", cue = ReaderSentence(900, "Code example."))
    private val onlyShown = ReaderUiState(
        ReaderContent.Ready("The Invented Book", testBlocks.map { if (it.index == code.index) code else it }, outline, pageCount = 30, pageLabels = emptyMap()),
        stand = Stand.OnlyShown,
        startAt = LookAt(10, 31),
        bookmarks = listOf(BookmarkRow(8, note = null, "A sentence to keep", "3", isDeleted = false)),
        marks = mapOf(10 to mapOf(30 to BookmarkState.Noted)),
    )
    private val undecided = onlyShown.copy(stand = Stand.Undecided)
    private var state by mutableStateOf(onlyShown)
    private var isPlayerBelow by mutableStateOf(false)
    private var fontScale by mutableStateOf(1f)
    private var opening by mutableStateOf(0)
    private val cover = ScreenCover()
    private val done = mutableListOf<String>()
    private val actions = object : ReaderActions by nothingAsked(), SmallPlayerActions by nothingAsked() {
        // Both have these four.
        override fun playPause() { done += "play or pause" }
        override fun previous() { done += "previous" }
        override fun next() { done += "next" }
        override fun openLibrary() { done += "library" }

        override fun listen() { done += "listen" }
        override fun jumpToSentence(sentenceId: Int) { done += "sentence $sentenceId" }
        override fun goToChapter(sentenceId: Int) { done += "chapter $sentenceId" }
        override fun goToPlace(sentenceId: Int) { done += "bookmark $sentenceId" }
        override fun lookAtPlace(sentenceId: Int) { done += "look $sentenceId" }
        override fun looked() { state = state.copy(lookAt = null) }
        override fun find(query: String) {
            val row = { sentenceId: Int, what: String -> FoundRow(sentenceId, "", what, " found", "2") }
            state = state.copy(find = if (query.isEmpty()) FindUi() else FindUi(query, query, listOf(row(9, "chapter")), listOf(row(8, "note")), listOf(row(4, "place")), total = 1))
        }
    }

    /** The heard book at [sentenceId], as the view model tells it. */
    private fun heardAt(sentenceId: Int, isPlaying: Boolean = false) = state.copy(
        stand = Stand.Heard,
        startAt = LookAt(sentenceId / 3, sentenceId),
        currentSentenceId = sentenceId,
        currentBlockIndex = sentenceId / 3,
        currentPage = 4,
        back = BackUi("3", isOffered = true),
        player = PlayerInfo(
            if (isPlaying) PlaybackStatus.Playing else PlaybackStatus.Paused, error = null, isPlaying, isInterrupted = false, listOf(StatusPart("p. 4")), "Page 4 of 30. Open the Listen view", PlaybackSpeed.X1,
            SleepTimer.Off, sleepShort = null, sleepSummary = "Off", bookPercent = 50, bookTimeLeft = "5 min left", bookFraction = 0.5f, bufferedFraction = 0f, chapterTicks = emptyList(), sliderCaption = "50 %",
            chapterLineTitle = "Chapter 4", chapterLineDetail = "", hasToc = true, canPreviousSection = false, canNextSection = false, voice = null, ReadAloud(),
        ),
        listen = ListenInfo("The Invented Book", "Chapter 4", previous = null, current = "A sentence.", next = null, BlockKind.Paragraph, currentBoxText = null, "50 %", "5 min left", chapterFraction = 0f, sectionTicks = emptyList()),
        banner = ReaderBanner.VoiceFailed(),
        helper = HelperLineUi("Making audio on Laptop · 12 min ready", needsAttention = false, pillMark = true, pillSpoken = null),
    )

    /** What the view model leaves of it when another book is heard. */
    private fun notHeardAnyMore() = state.copy(stand = Stand.OnlyShown, currentSentenceId = null, currentBlockIndex = null, currentPage = null, back = null, player = null, listen = null, banner = null, helper = null)

    @Composable
    private fun Screen() = CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale), LocalScreenCover provides cover) {
        LectriceTheme(state.look.paper) {
            Box(Modifier.fillMaxSize()) {
                key(opening) { ReaderScreen(state, actions, onBack = {}, listenOverLockScreen = false, onOnlyListening = {}, exportPage = {}, isPlayerBelow = isPlayerBelow) }
                if (isPlayerBelow && !cover.isCovered) SmallPlayer(SmallPlayerWords.Plays, "Calm Software", "265", hasSleepTimer = false, isInLibrary = false, actions, Modifier.align(Alignment.BottomCenter))
            }
        }
    }

    private fun show() = compose.setContent { Screen() }

    /** Another screen of this book, which gets these states one after the other. */
    private fun open(vararg states: ReaderUiState) {
        opening++
        states.forEach {
            state = it
            compose.waitForIdle()
        }
    }

    private fun picture(name: String) = compose.onRoot().picture("stand-$name")

    private fun topOf(paragraph: Int): Dp = compose.onNodeWithText("Paragraph $paragraph ", substring = true).getBoundsInRoot().top

    /** Without a finger, whose mark would go on shining in the pictures. */
    private fun press(description: String) = compose.onNodeWithContentDescription(description).performSemanticsAction(SemanticsActions.OnClick).also { compose.waitForIdle() }

    private fun count(description: String) = compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().size

    private fun scrollAway() = compose.onNode(hasScrollToIndexAction()).performTouchInput { swipeUp(durationMillis = 600) }.also { compose.waitForIdle() }

    @Test
    fun `when another book takes over, the screen looks as if this one had never been heard, also with the Listen view open`() {
        show()
        val neverHeard = picture("never-heard")
        state = heardAt(31)
        assertEquals("the yellow sentence, the pill and the banner", false, neverHeard.sameAs(picture("heard")))
        state = notHeardAnyMore()
        assertEquals(true, neverHeard.sameAs(picture("not-any-more")))

        state = heardAt(31)
        press("Page 4 of 30. Open the Listen view")
        picture("listen")
        state = notHeardAnyMore()
        assertEquals(true, neverHeard.sameAs(picture("not-any-more-after-listen")))
    }

    @Test
    fun `it begins where the book was left, as high as the sentence of the heard book`() {
        show()
        open(heardAt(31))
        val heard = topOf(10)
        val straight = picture("opened")
        for (first in listOf(onlyShown, undecided)) {
            open(first)
            assertEquals(first.stand.name, heard, topOf(10))
        }
        open(undecided, heardAt(31))
        assertEquals("opened alone, as always", true, straight.sameAs(picture("opened-in-two-steps")))
    }

    /** After a pause it goes on some sentences earlier. */
    @Test
    fun `the player's first sentence has its place, too, when it isn't the one the book was left at`() {
        show()
        open(heardAt(30))
        val straight = picture("opened-earlier")
        open(undecided, heardAt(30))
        assertEquals(true, straight.sameAs(picture("opened-earlier-in-two-steps")))
    }

    @Test
    fun `whoever has scrolled stays there, whichever book is heard, until this one is listened to`() {
        val restoring = StateRestorationTester(compose)
        restoring.setContent { Screen() }
        open(heardAt(31, isPlaying = true).copy(followRequest = 1))
        scrollAway()
        assertEquals(1, count("Back to current sentence"))
        val there = topOf(14)

        state = notHeardAnyMore()
        assertEquals("another book took over", there to 0, topOf(14) to count("Back to current sentence"))
        restoring.emulateSavedInstanceStateRestore()
        assertEquals("back from another screen", there, topOf(14))

        state = heardAt(31).copy(followRequest = 2)
        compose.waitForIdle()
        assertEquals("listened to again: the sentence is in view", true, compose.onAllNodesWithText("Paragraph 10 ", substring = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun `whoever has scrolled before it was decided that the book is heard stays there, too`() {
        show()
        open(undecided)
        scrollAway()
        val there = topOf(14)
        state = heardAt(31)
        compose.waitForIdle()
        assertEquals(there to 1, topOf(14) to count("Back to current sentence"))
    }

    @Test
    fun `a sentence that is pressed far from the book's place stays where it is, before it is heard and then`() {
        show()
        scrollAway()
        val there = topOf(14)
        compose.onNodeWithText("Paragraph 14 ", substring = true).performTouchInput { click(topLeft + Offset(40f, 40f)) }
        state = state.copy(playsWhenLoaded = true)
        compose.waitForIdle()
        assertEquals("sentence 42", done.single())
        assertEquals(there, topOf(14))
        state = heardAt(42, isPlaying = true).copy(playsWhenLoaded = false, followRequest = 1)
        compose.waitForIdle()
        assertEquals(there, topOf(14))
    }

    @Test
    fun `a book that nobody has touched doesn't move when it gets heard at its place`() {
        show()
        val before = topOf(10)
        state = heardAt(31, isPlaying = true).copy(followRequest = 1)
        compose.waitForIdle()
        assertEquals(before, topOf(10))
        state = heardAt(40, isPlaying = true)
        compose.waitForIdle()
        assertNotEquals("from now on the page follows", before, runCatching { topOf(10) }.getOrNull())
    }

    @Test
    fun `somebody who came back from another screen and had scrolled away is still there, also in the heard book`() {
        val restoring = StateRestorationTester(compose)
        restoring.setContent { Screen() }
        open(heardAt(31).copy(followRequest = 1))
        scrollAway()
        val there = topOf(14)
        restoring.emulateSavedInstanceStateRestore()
        assertEquals(there to 1, topOf(14) to count("Back to current sentence"))
    }

    @Test
    fun `the player's sheet and the Listen view go with the voice and don't come back, the list of chapters stays`() {
        val restoring = StateRestorationTester(compose)
        restoring.setContent { Screen() }
        val sheet = "Player and settings"
        open(heardAt(31))
        press(sheet)
        assertTrue("open", count("Speed") > 0)
        state = notHeardAnyMore()
        compose.waitForIdle()
        state = heardAt(31)
        compose.waitForIdle()
        assertEquals("closed", 0, count("Speed"))

        compose.onNodeWithContentDescription("Play").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(600)
        assertEquals("the speeds beside a held ⏯", 1, count("Speed"))
        state = notHeardAnyMore()
        compose.waitForIdle()
        assertEquals(0, count("Speed"))
        state = heardAt(31)

        press("Page 4 of 30. Open the Listen view")
        assertEquals(1, count("Back to reading"))
        state = notHeardAnyMore().copy(stand = Stand.Undecided)
        restoring.emulateSavedInstanceStateRestore()
        state = heardAt(31)
        compose.waitForIdle()
        assertEquals("a saved one comes back with its book", 1, count("Back to reading"))
        state = notHeardAnyMore().copy(stand = Stand.Undecided)
        restoring.emulateSavedInstanceStateRestore()
        state = onlyShown
        compose.waitForIdle()
        state = heardAt(31)
        compose.waitForIdle()
        assertEquals("not after another book was heard", 0, count("Back to reading"))

        state = onlyShown
        press("Chapters and find")
        state = heardAt(31)
        compose.waitForIdle()
        state = notHeardAnyMore()
        compose.waitForIdle()
        compose.onNodeWithText("Chapter 6").assertExists()
    }

    @Test
    fun `chapters and bookmarks lead there, and a place that was found is only looked at`() {
        show()
        for (stand in listOf(onlyShown, heardAt(31))) {
            state = stand
            compose.waitForIdle()
            for ((query, lines) in listOf("" to listOf("Chapter 6", "A sentence to keep"), "found" to listOf("chapter found", "note found", "place found"))) for (line in lines) {
                if (stand.stand == Stand.OnlyShown) press("Chapters and find") else openChaptersFromThePill()
                if (query.isNotEmpty()) compose.onNodeWithContentDescription("Find a word or a chapter").performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString(query)) }
                compose.waitForIdle()
                compose.onNode(hasText(line, substring = true) and hasClickAction()).performClick()
                compose.waitForIdle()
                assertEquals("the list has closed", 0, count("Find a word or a chapter"))
            }
            assertEquals(stand.stand.name, listOf("chapter 45", "bookmark 8", "chapter 9", "bookmark 8", "look 4"), done)
            done.clear()
        }
    }

    @Test
    fun `the round button leads back to the words that were looked for`() {
        show()
        press("Chapters and find")
        compose.onNodeWithContentDescription("Find a word or a chapter").performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("found")) }
        compose.waitForIdle()
        compose.onNodeWithText("place found", substring = true).performClick()
        compose.waitForIdle()
        press("Chapters and find")
        compose.onNodeWithText("place found", substring = true).assertExists()
    }

    private fun openChaptersFromThePill() {
        press("Player and settings")
        press("Chapters")
    }

    @Test
    fun `a place that was found from the Listen view is shown in the text`() {
        show()
        state = heardAt(31)
        press("Page 4 of 30. Open the Listen view")
        press("Chapters")
        compose.onNodeWithContentDescription("Find a word or a chapter").performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("found")) }
        compose.waitForIdle()
        compose.onNodeWithText("place found", substring = true).performClick()
        state = state.copy(lookAt = LookAt(1, 4))
        compose.waitForIdle()
        assertEquals(0, count("Back to reading"))
        assertTrue("the place is in view, and the voice is elsewhere", topOf(1) > 0.dp && count("Back to current sentence") == 1)
    }

    @Test
    fun `a banner that was closed is there again when somebody comes to the heard book, and not before`() {
        val restoring = StateRestorationTester(compose)
        restoring.setContent { Screen() }
        open(heardAt(31).copy(bannerRequest = 1))
        press("Dismiss tip")
        assertEquals("closed", 0, count("Dismiss tip"))
        restoring.emulateSavedInstanceStateRestore()
        assertEquals("back from another screen", 0, count("Dismiss tip"))
        state = state.copy(bannerRequest = 2)
        compose.waitForIdle()
        assertEquals(1, count("Dismiss tip"))
    }

    @Test
    fun `the bottom of a book that is only shown has two buttons and nothing of a player`() {
        show()
        assertEquals(listOf(1, 1, 0, 0, 0, 0), listOf(LISTEN, "Chapters and find", "Play", "Previous sentence", "Next sentence", "Player and settings").map(::count))
        compose.mainClock.advanceTimeBy(5_000)
        press(LISTEN)
        press("Chapters and find")
        assertEquals(listOf("listen") to 1, done to count("Find a word or a chapter"))

        open(ReaderUiState(ReaderContent.Loading, stand = Stand.OnlyShown))
        assertEquals("there is nothing to listen to yet", 0, count("Chapters and find"))
        open(undecided)
        assertEquals("the book is the heard one in a moment", listOf(0, 1), listOf(LISTEN, "Play").map(::count))
        press("Play")
        assertEquals(listOf("listen", "play or pause"), done)
    }

    @Test
    fun `the two buttons stand above the small player, and without one where the pill stands`() {
        show()
        val bottom = { compose.onNodeWithContentDescription("Chapters and find").getBoundsInRoot().bottom }
        assertEquals(800.dp - 12.dp, bottom())
        isPlayerBelow = true
        compose.waitForIdle()
        assertEquals(compose.onNodeWithContentDescription("Player").getBoundsInRoot().top - 12.dp, bottom())
        state = state.copy(message = ReaderMessage.BookmarksNotLoaded)
        for (scale in listOf(1f, 2f)) {
            fontScale = scale
            compose.waitForIdle()
            val message = compose.onNodeWithText("bookmarks", substring = true, ignoreCase = true).getBoundsInRoot()
            assertTrue("a message stands above both, also where they stand above each other", message.bottom < compose.onNodeWithContentDescription("Chapters and find").getBoundsInRoot().top)
        }
    }

    /** What TalkBack was on is gone with "Listen to …"; without this it would begin at the top of the page. */
    @Test
    fun `whoever pressed Listen to goes on at the pill's button`() {
        shadowOf(RuntimeEnvironment.getApplication().getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
        show()
        state = heardAt(31, isPlaying = true)
        compose.waitForIdle()
        val focused = { compose.onAllNodes(isFocused()).fetchSemanticsNodes().size }
        assertEquals("a sentence was pressed: TalkBack stays there", 0, focused())
        val isWanted = { wanted: Boolean ->
            state = state.copy(playsWhenLoaded = wanted)
            compose.waitForIdle()
        }
        state = notHeardAnyMore()
        compose.waitForIdle()
        press(LISTEN)
        isWanted(true)
        isWanted(false)
        state = heardAt(31, isPlaying = true)
        compose.waitForIdle()
        assertEquals("it was taken back, and then a sentence was pressed", 0, focused())
        state = notHeardAnyMore()
        compose.waitForIdle()
        press(LISTEN)
        isWanted(true)
        state = heardAt(31, isPlaying = true).copy(playsWhenLoaded = false)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Pause").assertIsFocused()
    }

    @Test
    fun `code says what is read in its place by the settings, also while another book is heard`() {
        show()
        assertEquals(1, compose.onAllNodesWithText("Read as", substring = true).fetchSemanticsNodes().size)
        state = state.copy(readAloud = ReadAloud(skippedBlocks = true))
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodesWithText("Read as", substring = true).fetchSemanticsNodes().size)
    }

    @Test
    fun `the two viewers say that they cover the screen`() {
        var viewer by mutableStateOf(0)
        compose.setContent {
            CompositionLocalProvider(LocalScreenCover provides cover) {
                LectriceTheme(Paper.Light) {
                    when (viewer) {
                        1 -> FigureViewer(ReaderFigure(IMAGE, "A picture", "3", 3), IMAGE, FigurePictures({ null }), onSeePage = {}, onClose = {})
                        2 -> PageViewer(3, 30, "3", view = null, actions, onTurn = {}, onClose = {})
                    }
                }
            }
        }
        val covers = listOf(0, 1, 0, 2, 0).map {
            viewer = it
            compose.waitForIdle()
            cover.isCovered
        }
        assertEquals(listOf(false, true, false, true, false), covers)
    }

    private fun picturesOf(where: String) {
        isPlayerBelow = true
        show()
        for (scale in listOf(1f, 2f)) for (paper in listOf(Paper.Light, Paper.Dark, Paper.StrongDark)) for ((name, title) in TITLES) {
            fontScale = scale
            open(onlyShown.copy(content = (onlyShown.content as ReaderContent.Ready).copy(title = title), look = PageLook(paper, quietOthers = true), playsWhenLoaded = name == "short"))
            picture("shown-$where-${(scale * 100).toInt()}-${paper.id}-$name")
        }
    }

    @Test
    fun `pictures at 412 dp`() = picturesOf("412")

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun `pictures at 360 dp`() = picturesOf("360")

    @Test
    @Config(qualifiers = "w868dp-h412dp-land-xhdpi")
    fun `pictures on a phone on its side`() = picturesOf("side")

    private companion object {
        const val LISTEN = "Listen to \u2068The Invented Book\u2069"
        val IMAGE = FigureImage("fig-1", 800, 600, 1f)
        val TITLES = listOf(
            "short" to "The Invented Book",
            "long" to "A Field Guide to the Quiet Streets of Northern Towns, with many pictures and a map",
            "right-to-left" to "מדריך קצר לרחובות השקטים של ערי הצפון הישנות",
        )

        /** Nothing that matters is asked of it. Handed on by an object of its own, because a proxy doesn't know that it equals itself. */
        inline fun <reified T : Any> nothingAsked(): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, _, _ -> null } as T
    }
}
