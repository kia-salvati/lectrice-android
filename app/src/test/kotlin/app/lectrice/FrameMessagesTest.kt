package app.lectrice

import android.app.KeyguardManager
import android.content.Intent
import android.os.Looper
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.core.graphics.Insets
import app.lectrice.core.model.AppMessage
import app.lectrice.core.model.BookThatWaits
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.HelperNotice
import app.lectrice.core.model.Paper
import app.lectrice.core.model.PlaybackNotice
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.VoiceStop
import app.lectrice.feature.library.IncomingConfirm
import app.lectrice.feature.library.LibrarySnackbar
import app.lectrice.feature.reader.BookmarkMessage
import app.lectrice.feature.reader.ReaderBanner
import app.lectrice.feature.reader.ReaderMessage
import app.lectrice.feature.reader.ReaderWish
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** The app's messages on the real screens: on each of them, at a place where they cover nothing that is pressed, and only while somebody can see them. */
@RunWith(RobolectricTestRunner::class)
@Config(application = AppWithoutCore::class)
class FrameMessagesTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = AppForTests()
    private val player get() = app.player
    private val navigator get() = app.navigator
    private var window: TestWindow? = null

    private val plays = PlaybackState(documentId = "a", status = PlaybackStatus.Playing, wasPlayed = true, title = "Calm Software", pageLabel = "265")
    private val c = BookThatWaits("c", "The Long Book", "31")

    private fun open(state: PlaybackState = plays, qualifiers: String = "w412dp-h800dp-xhdpi", bars: Insets = Insets.of(0, 24, 0, 24)): TestWindow {
        player.state.value = state
        return TestWindow(app, compose, qualifiers, bars).also { window = it }
    }

    @After
    fun close() {
        window?.close()
        compose.waitForIdle()
    }

    private fun then(change: () -> Unit) {
        change()
        compose.waitForIdle()
    }

    private fun pass(ms: Long) = then { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)) }

    private fun show(screen: Screen) = then {
        navigator.resetTo(Screen.Library)
        if (screen is Screen.Reader) navigator.showBook(screen.documentId, ReaderWish.Look) else if (screen != Screen.Library) navigator.push(screen)
    }

    private fun isSeen(words: String): Boolean = compose.onAllNodes(hasText(words, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private val everyScreen = listOf(Screen.Library, Screen.Reader("a"), Screen.Reader("b"), Screen.Settings, Screen.Words, Screen.ChooseModel, Screen.Download, Screen.ModelPage, Screen.Storage(), Screen.Export("b"), Screen.Licenses, Screen.ComputerHelper)

    // ===== on every screen =====

    @Test
    fun `computer lost, a sentence left out and a place that isn't saved are told where no reader is`() {
        open()
        for (screen in listOf(Screen.Library, Screen.Settings, Screen.Storage())) {
            show(screen)
            for ((tell, words) in listOf<Pair<() -> Unit, String>>(
                { app.helperNotices.tryEmit(HelperNotice.ComputerLost); Unit } to "Your computer isn’t reachable",
                { player.notices.tryEmit(PlaybackNotice.SentenceLeftOut); Unit } to "One sentence couldn’t be read",
                { app.placeProblem.value = ErrorName.StorageFull } to "Your place isn’t being saved",
            )) {
                then(tell)
                assertTrue("$words on $screen", isSeen(words))
                pass(4_100)
                assertEquals("$words on $screen", false, isSeen(words))
            }
            app.placeProblem.value = null
        }
    }

    @Test
    fun `it goes along to every screen, and its button leads back`() {
        open()
        then { player.waiting.value = c }
        for (screen in everyScreen) {
            show(screen)
            assertTrue("on $screen", isSeen("The Long Book"))
        }
        compose.onNodeWithContentDescription("Go back to", substring = true).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(listOf("back to c"), player.pressed)
        assertEquals("the shown book stays", Screen.ComputerHelper, navigator.top)
        assertEquals(false, isSeen("The Long Book"))
    }

    @Test
    fun `Open shows the book that was added`() {
        open()
        show(Screen.Settings)
        for (message in listOf(AppMessage.Added("d", "invented.pdf"), AppMessage.AlreadyThere("d"))) {
            then { app.messages.post(message) }
            compose.onNode(hasText("Open") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForIdle()
            assertEquals(Screen.Reader("d"), navigator.top)
            assertEquals(null, app.messages.seen.value)
        }
    }

    /** Else it is new each time, and TalkBack may miss it. */
    @Test
    fun `the place that TalkBack listens to is there without a message, too`() {
        open(PlaybackState())
        val nodes = { compose.onAllNodes(hasContentDescription("The Long Book", substring = true)).fetchSemanticsNodes().map { it.id } }
        val before = compose.onAllNodes(hasContentDescription("")).fetchSemanticsNodes().map { it.id }
        then { player.waiting.value = c }
        assertTrue("${nodes()} in $before", nodes().any { it in before })
    }

    // ===== only while somebody can see it =====

    @Test
    fun `time stands still under a sheet, a question and the keyboard`() {
        open()
        val whole = app.library
        then { player.waiting.value = c }
        for (cover in listOf<Pair<() -> Unit, () -> Unit>>(
            { app.library = whole.copy(incomingConfirm = IncomingConfirm(1, "invented.pdf", isAudiobook = false)) } to { app.library = whole },
            { window!!.keyboard(300) } to { window!!.keyboard(0) },
        )) {
            then(cover.first)
            assertEquals(false, isSeen("The Long Book"))
            pass(30_000)
            then(cover.second)
            assertTrue(isSeen("The Long Book"))
        }
        pass(9_000)
        assertTrue(isSeen("The Long Book"))
        pass(1_100)
        assertEquals(false to listOf("forget c"), isSeen("The Long Book") to player.pressed)
    }

    /** What is drawn stops with the app, so nothing that is drawn can be what tells the clock. */
    @Test
    fun `time stands still while the app isn't in front, from the first moment`() {
        val window = open()
        then { player.waiting.value = c }
        window.activity.pause().stop()
        pass(60_000)
        assertEquals(emptyList<String>(), player.pressed)
        then { window.activity.restart().start().resume() }
        assertTrue(isSeen("The Long Book"))
        window.activity.pause().stop()
        pass(121_000)
        assertEquals("until nobody needs it any more", listOf("forget c"), player.pressed)
        then { window.activity.restart().start().resume() }
        assertEquals(false, isSeen("The Long Book"))
    }

    @Test
    fun `nothing is told over the lock screen, and it is there after unlocking`() {
        val window = open()
        val keyguard = shadowOf(RuntimeEnvironment.getApplication().getSystemService(KeyguardManager::class.java))
        show(Screen.Reader("a"))
        then { player.waiting.value = c }
        window.activity.pause().stop()
        keyguard.setKeyguardLocked(true)
        compose.mainClock.autoAdvance = false
        window.activity.restart().start().resume()
        repeat(6) {
            compose.mainClock.advanceTimeByFrame()
            assertEquals("in frame $it", null to false, app.messages.seen.value to isSeen("The Long Book"))
        }
        compose.mainClock.autoAdvance = true
        pass(30_000)
        assertEquals(emptyList<String>(), player.pressed)

        keyguard.setKeyguardLocked(false)
        then { RuntimeEnvironment.getApplication().sendBroadcast(Intent(Intent.ACTION_USER_PRESENT)) }
        pass(1)
        assertTrue(isSeen("The Long Book"))
    }

    @Test
    fun `not on Welcome`() {
        open()
        then { player.waiting.value = c }
        then { navigator.resetTo(Screen.Welcome) }
        assertEquals(false, isSeen("The Long Book"))
    }

    // ===== the screen's own message =====

    /** It answers what somebody has just done, and its Undo runs out. */
    @Test
    fun `each screen's own message goes before the book that waits, which loses no time by it`() {
        open()
        val undo = LibrarySnackbar.Removed(listOf("Invented Book 3"))
        for ((name, screen, own) in listOf<Triple<String, Screen, () -> Unit>>(
            Triple("Undo", Screen.Library) { app.library = app.library.copy(snackbar = undo) },
            Triple("Undo", Screen.Reader("b")) { app.reader = { copy(bookmarkMessage = BookmarkMessage.Added(3)) } },
            Triple("Lectrice prepares", Screen.Reader("b")) { app.reader = { copy(message = ReaderMessage.PrepareQueued) } },
            Triple("Cleared nothing", Screen.Storage()) { app.storage = app.storage.copy(message = "Cleared nothing.") },
            Triple("can’t follow the text", Screen.Export("b")) { app.export = ExportPagesForTests.all.getValue("ready-message") },
        )) {
            show(screen)
            then { player.waiting.value = c }
            pass(4_000)
            then(own)
            assertEquals("$name on $screen", true to false, isSeen(name) to isSeen("The Long Book"))
            pass(30_000)
            assertEquals("$name on $screen", emptyList<String>(), player.pressed)
            then { app.fillPages(); app.reader = { this } }
            assertEquals("$name on $screen", false to true, isSeen(name) to isSeen("The Long Book"))
            pass(5_500)
            assertTrue("$name on $screen", isSeen("The Long Book"))
            pass(600)
            assertEquals("$name on $screen", false, isSeen("The Long Book"))
            player.waiting.value = null
            player.pressed.clear()
        }
    }

    @Test
    fun `the same in the Listen view`() {
        open()
        openListenView()
        then { player.waiting.value = c }
        then { app.reader = { heard().copy(bookmarkMessage = BookmarkMessage.Added(3)) } }
        assertEquals(true to false, isSeen("Undo") to isSeen("The Long Book"))
        then { app.reader = heard }
        assertEquals(false to true, isSeen("Undo") to isSeen("The Long Book"))
    }

    @Test
    fun `its time runs from the first moment, also while a book waits`() {
        open()
        then { player.waiting.value = c }
        // It is counted on the screen, by Compose's clock.
        val stays = { ms: Long -> then { compose.mainClock.advanceTimeBy(ms) } }
        show(Screen.Export("b"))
        then { app.export = ExportPagesForTests.all.getValue("ready-message") }
        stays(4_500)
        assertTrue("messageShown" in app.exportAsked)
        show(Screen.Reader("b"))
        then { app.reader = { copy(bookmarkMessage = BookmarkMessage.Added(3)) } }
        assertEquals("not held", false, app.readerAsked.last { it.first == "holdBookmarkMessage" }.second)
    }

    /** Both have the same place. */
    @Test
    fun `not for one frame does the app's message stand on it`() {
        // Bars that stand still, so that only the messages change.
        open(plays.copy(status = PlaybackStatus.Paused))
        then { player.waiting.value = c }
        compose.mainClock.autoAdvance = false
        app.library = app.library.copy(snackbar = LibrarySnackbar.Removed(listOf("Invented Book 3")))
        val drawn = List(6) {
            compose.mainClock.advanceTimeByFrame()
            compose.onRoot().captureToImage().asAndroidBitmap().takeIf { isSeen("Undo") }
        }.filterNotNull()
        compose.mainClock.autoAdvance = true
        assertTrue("${drawn.size} frames", drawn.size >= 3)
        drawn.forEachIndexed { index, picture -> assertTrue("frame $index", picture.sameAs(drawn.last())) }
    }

    // ===== where =====

    private val density get() = compose.density.density

    private fun message(): Rect = compose.onNode(hasText("Go back") and hasClickAction()).fetchSemanticsNode().boundsInRoot

    private fun boundsOf(name: String): Rect = compose.onNodeWithContentDescription(name, substring = true).fetchSemanticsNode().boundsInRoot

    private val heard = AppForTests.heardReader

    private fun openListenView() {
        app.reader = heard
        show(Screen.Reader("a"))
        compose.onNodeWithContentDescription("Open the Listen view", substring = true).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Back to reading").assertExists()
    }

    @Test
    fun `in the Listen view it stands above the buttons, in the column of the text`() {
        open()
        then { player.waiting.value = c }
        openListenView()
        val gap = (boundsOf("Previous sentence").top - message().bottom) / density
        assertTrue("$gap dp", gap in 4f..140f)
        assertTrue("below what is read", message().top > compose.onNodeWithText("This is the sentence", substring = true, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.bottom)
        compose.onNodeWithContentDescription("Back to reading").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertTrue("above the pill again", (boundsOf("Previous sentence").top - message().bottom) / density in 4f..28f)
    }

    @Test
    fun `the Listen view's hint has the same place and waits`() {
        open()
        then { player.waiting.value = c }
        openListenView()
        app.reader = { heard().copy(listenHintSeen = false) }
        compose.waitForIdle()
        assertEquals(true to false, isSeen("The Long Book") to isSeen("Got it"))
        then { player.waiting.value = null }
        assertTrue(isSeen("Got it"))
    }

    @Test
    fun `it isn't drawn over the speeds beside the held Pause`() {
        open()
        app.reader = heard
        show(Screen.Reader("a"))
        then { player.waiting.value = c }
        val pause = compose.onNodeWithContentDescription("Pause")
        pause.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(700)
        compose.waitForIdle()
        assertEquals(true to false, isSeen("1.25×") to isSeen("The Long Book"))
        then { pause.performTouchInput { up() } }
        assertTrue(isSeen("The Long Book"))
    }

    @Test
    fun `in the Listen view of a turned phone it leaves the buttons free`() {
        open(qualifiers = "w892dp-h412dp-land-xhdpi", bars = Insets.of(0, 24, 48, 0))
        then { player.waiting.value = c }
        openListenView()
        val whole = compose.onNode(hasContentDescription("The Long Book", substring = true) and !hasClickAction() and hasText("The Long Book", substring = true)).fetchSemanticsNode().boundsInRoot
        assertTrue("$whole", whole.left >= 0 && message().right <= boundsOf("Previous sentence").left)
    }

    @Test
    fun `pictures in every place`() {
        for ((name, qualifiers) in listOf("360" to "w360dp-h640dp-xhdpi", "412" to "w412dp-h892dp-xhdpi", "892" to "w892dp-h412dp-land-xhdpi")) {
            open(qualifiers = qualifiers)
            then { player.waiting.value = c }
            then { app.messages.hold(true) }
            for ((look, paper) in listOf("light" to Paper.Light, "dark" to Paper.Dark, "strong" to Paper.StrongDark)) for (scale in listOf(1f, 2f)) {
                app.paper = paper
                app.fontScale = scale
                val picture = { place: String -> compose.onRoot().picture("message-$name-$look-${(scale * 100).toInt()}-$place") }
                for ((place, screen) in listOf("library" to Screen.Library, "settings" to Screen.Settings, "models" to Screen.ChooseModel, "shown" to Screen.Reader("b"))) {
                    app.reader = { this }
                    show(screen)
                    picture(place)
                }
                app.reader = heard
                show(Screen.Reader("a"))
                picture("heard")
                openListenView()
                picture("listen")
            }
            window!!.close()
            compose.waitForIdle()
        }
    }

    /** With a message of the app's at its place below, in the last one. */
    @Test
    fun `pictures of the Listen view whose voice has stopped`() {
        val reasons = mapOf(
            "sentences" to ReaderBanner.VoiceFailed(why = VoiceStop.SentencesFailed), "memory" to ReaderBanner.VoiceFailed(lowMemory = true), "file" to ReaderBanner.AudiobookMissing,
        )
        for ((name, qualifiers) in listOf("360" to "w360dp-h640dp-xhdpi", "412" to "w412dp-h892dp-xhdpi", "892" to "w892dp-h412dp-land-xhdpi")) {
            open(qualifiers = qualifiers)
            for ((look, paper) in listOf("light" to Paper.Light, "dark" to Paper.Dark, "strong" to Paper.StrongDark)) for (scale in listOf(1f, 2f)) {
                app.paper = paper
                app.fontScale = scale
                show(Screen.Library)
                openListenView()
                val picture = { of: String -> compose.onRoot().picture("stopped-$name-$look-${(scale * 100).toInt()}-$of") }
                for ((reason, banner) in reasons) {
                    then { app.reader = { heard().run { copy(banner = banner, player = player?.copy(status = PlaybackStatus.VoiceFailed, isPlaying = false)) } } }
                    picture(reason)
                }
                then { player.waiting.value = c }
                picture("file-message")
                then { player.waiting.value = null }
            }
            window!!.close()
            compose.waitForIdle()
        }
    }

    @Test
    fun `it stands right above the player, the round button, the reader's bar and its pill`() {
        open()
        then { player.waiting.value = c }
        for (scale in listOf(1f, 2f)) {
            app.fontScale = scale
            // With large letters the round button of the reader stands above "Listen to …".
            for ((screen, below) in listOf(Screen.Library to "Player", Screen.Settings to "Player", Screen.Licenses to "Player", Screen.Reader("b") to "Chapters and find", Screen.Reader("a") to "Previous sentence")) {
                show(screen)
                val gap = (boundsOf(below).top - message().bottom) / density
                assertTrue("$screen at $scale: $gap dp", gap in 4f..28f)
            }
            show(Screen.Library)
            assertTrue("the round button", message().bottom <= boundsOf("Open PDF").top)
        }
    }

    @Test
    fun `without a player it stands at the bottom, but above the round button`() {
        open(PlaybackState())
        then { player.waiting.value = c }
        assertTrue(message().bottom <= boundsOf("Open PDF").top)
        show(Screen.Licenses)
        assertTrue("${message().bottom / density}", message().bottom / density in 740f..(800f - 24 - 12))
    }
}
