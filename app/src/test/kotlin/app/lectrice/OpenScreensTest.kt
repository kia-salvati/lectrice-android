package app.lectrice

import android.app.Application
import android.content.res.Configuration
import android.os.Bundle
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import app.lectrice.core.model.BookThatWaits
import app.lectrice.core.model.PendingRemoval
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.PlaybackNotice
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.feature.reader.ReaderWish
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy
import java.time.Duration

/** What stays when the Activity is made anew, what ends with it, and what is there again after the app's process was ended. */
@RunWith(RobolectricTestRunner::class)
@Config(application = AppWithoutCore::class)
class OpenScreensTest {
    private val app get() = RuntimeEnvironment.getApplication() as AppWithoutCore
    private val player get() = app.player
    private val played = PlaybackState(documentId = "a", status = PlaybackStatus.Paused, wasPlayed = true)
    private val onlyOpened = played.copy(wasPlayed = false)
    private val activities = mutableListOf<ActivityController<ScreensActivity>>()

    private val ActivityController<ScreensActivity>.navigator: Navigator get() = get().screens.navigator

    private fun letTimePass() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))

    private fun started(saved: Bundle? = null): ActivityController<ScreensActivity> =
        Robolectric.buildActivity(ScreensActivity::class.java).run { if (saved == null) setup() else setup(saved) }.also {
            activities += it
            letTimePass()
        }

    /** What Compose still wants to draw is drawn, else it waits for that in the next test, too. */
    @After
    fun end() {
        activities.forEach { it.close() }
        letTimePass()
    }

    private fun ActivityController<ScreensActivity>.then(change: Navigator.() -> Unit) = apply {
        navigator.change()
        letTimePass()
    }

    private fun ActivityController<ScreensActivity>.withLargerLetters() = apply {
        configurationChange(Configuration(get().resources.configuration).apply { fontScale += 0.3f })
        visible()
        letTimePass()
    }

    /** Android ends the Activity to get room, and keeps what it saved. */
    private fun ActivityController<ScreensActivity>.ended(): Bundle = Bundle().also { saved ->
        pause().stop().saveInstanceState(saved).destroy()
        letTimePass()
    }

    /** The process, too: nothing of it is left. */
    private fun ActivityController<ScreensActivity>.endedWithItsProcess(): Bundle = ended().also {
        app.readers.clear()
        app.player = PlayerWithOneBook()
    }

    private fun reader(documentId: String): ReaderStandIn = app.readers.last { it.documentId == documentId }

    private fun PlayerWithOneBook.isBack(answer: Boolean) {
        if (answer) state.value = played
        broughtBack.complete(answer)
        letTimePass()
    }

    @Test
    fun `larger letters keep the screens and their view models, and none is left behind`() {
        val activity = started().then { showBook("a", ReaderWish.Listen) }
        val reader = reader("a")
        val before = activity.get()
        activity.withLargerLetters()

        assertNotSame("a new Activity", before, activity.get())
        assertEquals(listOf(Screen.Library, Screen.Reader("a")), activity.navigator.stack)
        assertEquals("one reader, which isn't told again", listOf(reader) to listOf(ReaderWish.Listen), app.readers to reader.wishes)
        assertEquals("the player isn't told either", 0 to 0, player.closed to player.askedToBringBack)

        activity.then { pop() }
        assertEquals("it ends when its screen is left", true, reader.isCleared)
    }

    @Test
    fun `what a book was opened for is still known after larger letters, also if it was opened while nobody saw the app`() {
        val activity = started().then { showBook("a", ReaderWish.Look) }
        activity.pause().stop()
        activity.navigator.showBook("b", ReaderWish.Listen)
        activity.start().resume().withLargerLetters()

        assertEquals(listOf(ReaderWish.Listen), reader("b").wishes)
        assertEquals("the reader that it took the place of has ended", true, reader("a").isCleared)
    }

    @Test
    fun `a reader is told what its book is opened for each time, also when it is on the screen`() {
        val activity = started().then { showBook("a", ReaderWish.Listen) }.then { showBook("a", ReaderWish.Look) }.then { push(Screen.ComputerHelper) }.then { showBook("a", ReaderWish.Look) }

        assertEquals(listOf(ReaderWish.Listen, ReaderWish.Look, ReaderWish.Look), reader("a").wishes)
        assertEquals(1, app.readers.size)
        assertEquals(listOf(Screen.Library, Screen.Reader("a")), activity.navigator.stack)
    }

    @Test
    fun `when the window is gone for good, every view model ends and the player hears of it once`() {
        val activity = started().then { showBook("a", ReaderWish.Look) }.withLargerLetters()
        activity.pause().stop().destroy()

        assertEquals(listOf(true), app.readers.map { it.isCleared })
        assertEquals(1, player.closed)
    }

    @Test
    fun `a new start brings nothing back`() {
        assertEquals(listOf(Screen.Library), started().navigator.stack)
        assertEquals(0, player.askedToBringBack)
    }

    @Test
    fun `after the process was ended the heard book comes back, and the shown one stays only shown`() {
        val activity = started().then { showBook("b", ReaderWish.Look) }
        player.state.value = played
        val again = started(activity.endedWithItsProcess())

        assertEquals(listOf(Screen.Library, Screen.Reader("b")), again.navigator.stack)
        assertEquals("it waits", 1 to emptyList<ReaderWish>(), player.askedToBringBack to reader("b").wishes)
        player.isBack(true)
        assertEquals("opened, it would take the place of the heard one", emptyList<ReaderWish>(), reader("b").wishes)
        again.withLargerLetters()
        assertEquals(1 to emptyList<ReaderWish>(), player.askedToBringBack to reader("b").wishes)
    }

    @Test
    fun `the heard book comes back into the library, too`() {
        player.state.value = played
        started(started().endedWithItsProcess())

        assertEquals(1, player.askedToBringBack)
    }

    @Test
    fun `if the heard book can't come back, the shown one is opened`() {
        val activity = started().then { showBook("b", ReaderWish.Look) }
        player.state.value = played
        started(activity.endedWithItsProcess())
        player.isBack(false)

        assertEquals(listOf(ReaderWish.Look), reader("b").wishes)
    }

    @Test
    fun `if nothing was played, the shown book is opened at once, and no other one comes back`() {
        val activity = started().then { showBook("a", ReaderWish.Look) }
        player.state.value = onlyOpened
        started(activity.endedWithItsProcess())

        assertEquals(0 to listOf(ReaderWish.Look), player.askedToBringBack to reader("a").wishes)
    }

    @Test
    fun `a book that was begun with a headset meanwhile doesn't give way to the shown one`() {
        val activity = started().then { showBook("b", ReaderWish.Look) }
        val saved = activity.endedWithItsProcess()
        player.state.value = played
        started(saved)

        assertEquals(emptyList<ReaderWish>(), reader("b").wishes)
    }

    @Test
    fun `an Activity that was ended without its process finds the heard book in the player`() {
        val activity = started().then { showBook("b", ReaderWish.Look) }
        player.state.value = played
        val saved = activity.ended()
        assertEquals("an opening that was on its way was taken back", 1, player.closed)
        started(saved)
        player.isBack(true)

        assertEquals(1 to emptyList<ReaderWish>(), player.askedToBringBack to reader("b").wishes)
    }

    @Test
    fun `ended again before the heard book is back, it is asked for again`() {
        val activity = started().then { showBook("b", ReaderWish.Look) }
        player.state.value = played
        val again = started(activity.endedWithItsProcess())
        started(again.endedWithItsProcess())

        assertEquals(1 to emptyList<ReaderWish>(), player.askedToBringBack to reader("b").wishes)
    }

    @Test
    fun `a reader below another page looks when it is seen again, if the heard book is gone by then`() {
        val activity = started().then { showBook("b", ReaderWish.Look) }.then { push(Screen.Storage(1_234)) }
        player.state.value = played
        val again = started(activity.endedWithItsProcess())
        player.isBack(true)
        assertEquals("nobody has seen it yet", emptyList<ReaderStandIn>(), app.readers)

        // Removed on that page.
        player.state.value = PlaybackState()
        again.then { pop() }
        assertEquals(listOf(ReaderWish.Look), reader("b").wishes)
    }

    @Test
    fun `the first start after an update finds the screens that an earlier version has saved`() {
        val saved = Bundle().apply { putStringArrayList("lectrice.stack", arrayListOf("Library", "Reader:a", "Reader:b")) }

        assertEquals(listOf(Screen.Library, Screen.Reader("b")), started(saved).navigator.stack)
        assertEquals(0 to listOf(ReaderWish.Look), player.askedToBringBack to reader("b").wishes)
    }

    /** What was added without a window isn't told in the next one. */
    @Test
    fun `it says when somebody starts the app anew, and not when its screens are only back`() {
        val activity = started().withLargerLetters()
        assertEquals(1, app.newStarts)
        val saved = activity.ended()
        started(saved)
        assertEquals(1, app.newStarts)
        started()
        assertEquals(2, app.newStarts)
    }

    @Test
    fun `a file from another app isn't lost when the letters get larger before its sender has answered`() {
        val activity = started().then { push(Screen.Settings) }
        val answer = CompletableDeferred<Boolean>()
        activity.get().screens.ask { answer.await() }
        assertEquals(true, activity.get().screens.isAsking)
        activity.withLargerLetters()
        answer.complete(true)
        letTimePass()
        assertEquals("where the question is", listOf(Screen.Library) to false, activity.navigator.stack to activity.get().screens.isAsking)
    }

    @Test
    fun `a file that isn't taken changes nothing`() {
        val activity = started().then { push(Screen.Settings) }
        activity.get().screens.ask { false }
        letTimePass()
        assertEquals(listOf(Screen.Library, Screen.Settings), activity.navigator.stack)
    }

    @Test
    fun `the reader of a removed book ends, also below the page where it was removed`() {
        val activity = started().then { showBook("a", ReaderWish.Look) }.then { push(Screen.Storage(1_234)) }
        app.removed.value = listOf(PendingRemoval("b", "Another Book", deleteExports = false), PendingRemoval("a", "The Invented Book", deleteExports = false))
        letTimePass()

        assertEquals(listOf(Screen.Library, Screen.Storage(1_234)), activity.navigator.stack)
        assertEquals(true, reader("a").isCleared)
    }
}

/** The app's stack, stores and wishes as in [MainActivity], without the screens themselves: they need the core. */
class ScreensActivity : ComponentActivity() {
    lateinit var screens: OpenScreens
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as AppWithoutCore
        screens = openScreens(savedInstanceState, { Screen.Library }, app.player, app.removed) { app.newStarts++ }
        setContent {
            val screen = screens.navigator.top
            screens.stores.Scope(screen, screens.navigator.stack) {
                if (screen !is Screen.Reader) return@Scope
                val reader = viewModel(key = screen.documentId) { ReaderStandIn(screen.documentId).also(app.readers::add) }
                screens.HandWish(screen.documentId, reader.wishes::add)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        screens.save(outState)
    }
}

class AppWithoutCore : Application() {
    var player = PlayerWithOneBook()
    val removed = MutableStateFlow<List<PendingRemoval>>(emptyList())
    var newStarts = 0

    /** Every reader that was made. */
    val readers = mutableListOf<ReaderStandIn>()
}

class ReaderStandIn(val documentId: String) : ViewModel() {
    val wishes = mutableListOf<ReaderWish>()
    var isCleared = false
        private set

    override fun onCleared() {
        isCleared = true
    }
}

/** Only what the app's frame asks of the player. */
class PlayerWithOneBook : PlaybackController by (Proxy.newProxyInstance(PlaybackController::class.java.classLoader, arrayOf(PlaybackController::class.java)) { _, call, _ -> error(call.name) } as PlaybackController) {
    override val state = MutableStateFlow(PlaybackState())
    val broughtBack = CompletableDeferred<Boolean>()
    var askedToBringBack = 0
        private set
    var closed = 0
        private set
    val pressed = mutableListOf<String>()

    override fun togglePlayPause() {
        pressed += "play or pause"
    }

    override fun previous() {
        pressed += "previous"
    }

    override fun next() {
        pressed += "next"
    }

    override val waiting = MutableStateFlow<BookThatWaits?>(null)
    override val notices = MutableSharedFlow<PlaybackNotice>(extraBufferCapacity = 8)

    override fun goBackToWaiting() {
        pressed += "back to ${waiting.value?.documentId}"
        waiting.value = null
    }

    override fun forgetWaiting() {
        pressed += "forget ${waiting.value?.documentId}"
        waiting.value = null
    }

    /** The books whose text it was told to read again, each until [hasReadAgain]. */
    val readAgain = mutableListOf<String>()
    var hasReadAgain = CompletableDeferred(Unit)

    override suspend fun readAgain(documentId: String) {
        readAgain += documentId
        hasReadAgain.await()
    }

    override suspend fun stopFor(documentId: String) = Unit

    override suspend fun bringBack(): Boolean {
        askedToBringBack++
        return broughtBack.await()
    }

    override fun closed() {
        closed++
    }
}
