package app.lectrice

import android.content.ComponentName
import android.content.res.Configuration
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import app.lectrice.ExpectedVoice.Companion.isHeardOrOver
import app.lectrice.core.data.ModelSpec
import app.lectrice.core.model.AppMessage
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.BookPlace
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.IncomingKind
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.PauseStyle
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.SleepTimer
import app.lectrice.core.model.suspendRunCatching
import app.lectrice.core.playback.PlaybackService
import app.lectrice.feature.library.LibraryViewModel
import app.lectrice.feature.reader.ReaderContent
import app.lectrice.feature.reader.ReaderUiState
import app.lectrice.feature.reader.ReaderViewModel
import app.lectrice.feature.reader.ReaderWish
import app.lectrice.feature.reader.Stand
import app.lectrice.feature.settings.BackupStep
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/** Where a [Step] can be made. */
internal enum class Needs { Nothing, Window, NoWindow, Library, Reader }

/** Something that somebody does, or that happens. [isQuiet]: whoever listens hears nothing of it. */
@UnstableApi
internal class Step(val name: String, val weight: Int, val needs: Needs = Needs.Window, val isQuiet: Boolean = false, val does: Walk.() -> Unit)

/** One phone and somebody who uses the app on it. After each step it is looked at what is always so, and now and then, when all is done, the rest. */
@UnstableApi
internal class Walk(val random: Random) {
    private val context = RuntimeEnvironment.getApplication() as WalkingApplication
    private val phone = WalkingPhone(context)
    val app: WalkingProcess get() = context.process
    val state: PlaybackState get() = app.player.state.value
    private val player: Player get() = app.player.player
    val expected = ExpectedVoice(hasChapters = phone.library::hasChapters)

    private var activity: ActivityController<WalkingActivity>? = null
    private var isInFront = false
    private val screens: OpenScreens get() = checkNotNull(activity).get().screens
    val navigator: Navigator get() = screens.navigator
    val reader: ReaderViewModel get() = checkNotNull(readerOnTop())
    val library: LibraryViewModel get() = checkNotNull(app.libraryPage)

    /** Android's own, for what it does without a window. */
    private val android = CoroutineScope(Dispatchers.Main.immediate)
    private var endCall: (() -> Unit)? = null
    private var hearing: Player.Listener? = null
    private val gates = mutableListOf<CompletableDeferred<Unit>>()
    private val answers = mutableListOf<Job>()
    private var backups = 0

    /** The sentences of each book that were the heard one's, by their numbers then. */
    private val heard = mutableMapOf<String, MutableSet<Int>>()
    private var placesSeen = 0

    private var last = PlaybackState()
    private var readsOnlyItsEnd: String? = null

    /** Where each book has to be found, unless it is heard. One that isn't in here was moved by the core. */
    private val left = ConcurrentHashMap<String, Int>()

    /**
     * The sentences that a book has read in one turn of the main thread, and the one before them. The sound runs ahead of the clock here, so a book
     * can read several and give way to another one before its page, which is on its way out, has seen more than the first.
     */
    private val readInOneTurn = mutableMapOf<String, OneTurn>()
    private class OneTurn(val number: Int, val sentences: Set<Int>)
    private var turns = 0

    /** The books that have another text or place since everything was at rest, so that a sentence can have another number. */
    private val moved: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** The switches of the words as they were pressed last. */
    private val wantedWords = mutableMapOf<String, Boolean>()
    /** So many sentences were asked for until the voice was silent and the app closed. Null while somebody is there. */
    private var askedUntilThen: Int? = null
    private var steps = 0
    private val screen: String get() = activity?.let { navigator.run { "$stack, wish ${wish?.wish} ${wish?.documentId}" } } ?: "no window"
    val path: String get() = "step $steps: ${expected.path.takeLast(18)}, $screen, in front $isInFront, view models of ${app.readers.map { it.first }}, $state"

    // ---- The process and its window

    fun start() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(FRAME)
        // The app's connection to the service isn't looked at here, only what comes through it ([WalkingProcess.session]).
        shadowOf(context).declareComponentUnbindable(ComponentName(context, PlaybackService::class.java))
        WalkingLibrary.START_BOOKS.forEachIndexed { index, id -> phone.library.books.places[id] = BookPlace(index * 30, null).also { left[id] = it.sentenceId } }
        phone.library.books.footnotes["a"] = setOf(20, 31)
        phone.library.onMoved = { id ->
            left -= id
            moved += id
        }
        startProcess()
        openWindow(null)
    }

    private fun startProcess() {
        context.process = WalkingProcess(context, phone)
        app.speech.install(*ModelSpec.entries.toTypedArray())
        app.speech.speaks = true
        // Some sentences are the last of a paragraph.
        app.speech.pauseMs = { if (it.sentenceId % 3u == 0u) it.pauses.ordinal * 400 else it.pauses.ordinal * 250 }
        app.main.launch(Dispatchers.Unconfined) { app.player.state.collect(::onState) }
        player.addListener(Hearing().also { hearing = it })
    }

    private inner class Hearing : Player.Listener {
        private var plays = false
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady != plays) expected.onPlays(playWhenReady, reason)
            plays = playWhenReady
        }
    }

    private fun onState(now: PlaybackState) {
        expected.onState(now)
        if (last.status == PlaybackStatus.Finished && now.isPlaying && now.isAt(last) && now.currentSentenceId != 0) readsOnlyItsEnd = "$now"
        last = now
        val id = now.documentId ?: return
        val sentence = now.currentSentenceId ?: return
        heard.getOrPut(id, ::mutableSetOf) += sentence
        val before = readInOneTurn[id]?.takeIf { it.number == turns }?.sentences ?: setOfNotNull(left[id])
        readInOneTurn[id] = OneTurn(turns, before + sentence)
        // Its number can be one of the text before.
        if (id !in moved) left[id] = sentence
    }

    private fun PlaybackState.isAt(other: PlaybackState) = documentId == other.documentId && currentSentenceId == other.currentSentenceId

    private fun openWindow(saved: Bundle?) {
        activity = Robolectric.buildActivity(WalkingActivity::class.java).run { if (saved == null) setup() else setup(saved) }
        isInFront = true
    }

    fun leaveForHome() {
        if (!isInFront) return
        readerOnTop()?.noteOutOfSight()
        checkNotNull(activity).pause().stop()
        isInFront = false
    }

    fun openApp() {
        if (isInFront) return
        val behind = activity ?: return openWindow(null)
        behind.restart().start().resume()
        isInFront = true
        readerOnTop()?.noteInSight()
    }

    /** What is still on its way doesn't come any more, unless somebody listens. */
    fun closeForGood(isSwiped: Boolean) {
        // A voice sample ends with that, and the book that has waited for it goes on.
        endWait(::leaveForHome)
        when {
            state.isPlaying -> closeWindow(isSwiped)
            // In a call the end of the sample starts nothing yet, but the end of the call will, unless a note was left with the window.
            endCall != null && state.isWaiting -> expected.either("it waits for the end of a call") { closeWindow(isSwiped) }
            else -> expected.silence { closeWindow(isSwiped) }
        }
    }

    private fun closeWindow(isSwiped: Boolean) {
        leaveForHome()
        if (isSwiped) app.swipe()
        checkNotNull(activity).run {
            get().finish()
            destroy()
        }
        activity = null
        app.onWindowClosed()
    }

    /** Android makes the window anew. */
    fun makeLetters(size: Float) {
        val now = checkNotNull(activity)
        now.configurationChange(Configuration(now.get().resources.configuration).apply { fontScale = size })
        now.visible()
    }

    /** Android ends it, with or without a window that comes back. */
    fun endProcess(comesBack: Boolean) {
        leaveForHome()
        // The place is on its way to the disk, which outlives the process.
        pass(2)
        val before = state.takeIf { it.wasPlayed && it.onItsWay == null }?.documentId
        val saved = activity?.run { Bundle().also(::saveInstanceState) }
        state.documentId?.let { left -= it }
        endCall?.invoke()
        endCall = null
        askedUntilThen = null
        // What it still says while it ends reaches nobody.
        hearing?.let(player::removeListener)
        app.kill()
        activity?.destroy()
        activity = null
        openGates()
        answers.clear()
        wantedWords.clear()
        expected.forgetAll()
        startProcess()
        if (!comesBack || saved == null) return
        // Its text takes longer than the list of the library.
        if (before != null) slow(before)
        openWindow(saved)
        pass(5)
        if (before == null || !phone.library.isThere(before)) return
        assertNull("the library has a card for a moment", app.libraryPage?.uiState?.value?.continueCard)
        openGates()
        eventually("the book that was heard before") { state.documentId == before }
        assertTrue("it isn't back as the one that was played: $state", state.wasPlayed && !state.isListenedTo)
        // An audiobook can end before the text does.
        if (state.source == AudioSource.Generated) assertEquals("read to its end: $state", state.currentSentenceId == lastSentenceOf(before), state.status == PlaybackStatus.Finished)
    }

    /** What Compose still wants to draw is drawn, else it waits for that in every test after this one, too, and draws nothing. */
    fun close() {
        if (activity != null) closeWindow(isSwiped = false)
        app.kill()
        android.cancel()
        pass(frames = 12)
    }

    // ---- What somebody does

    fun step(all: List<Step>) {
        val step = all.filter { isPossible(it.needs) }.flatMap { one -> List(one.weight) { one } }.random(random)
        steps++
        expected.nextStep(step.name)
        val was = state
        step.does(this)
        checkNow()
        repeat(random.nextInt(4)) { turn() }
        if (isInFront) waitForPage()
        expected.look()
        checkNow()
        checkNobodyIsReadTo()
        if (step.isQuiet && was.isListenedTo && was.onItsWay == null && !expected.isLeaving(was.documentId)) checkGoesOn(was)
        if (random.nextInt(REST_EVERY) == 0) rest()
    }

    /** Nobody is so quick that he presses something else before the page that he has opened is drawn. */
    private fun waitForPage() = eventually("the reader takes its wish") { navigator.wish.let { it == null || it.documentId != readerId() } }

    private fun isPossible(needs: Needs) = when (needs) {
        Needs.Nothing -> true
        Needs.NoWindow -> !isInFront
        Needs.Window -> isInFront
        Needs.Library -> isInFront && navigator.top == Screen.Library && !app.isCovered && app.libraryPage?.uiState?.value?.loading == false
        Needs.Reader -> isInFront && !app.isCovered && readerOnTop() != null
    }

    /** On top, and on the screen by now. */
    private fun readerOnTop(): ReaderViewModel? = activity?.let { readerId() }?.let { id -> app.readers.lastOrNull { it.first == id }?.second }

    private fun readerId(): String? = (navigator.top as? Screen.Reader)?.documentId

    fun anyBook(): String? = phone.library.booksThere().randomOrNull(random)

    fun anyOtherBook(): String? = (phone.library.booksThere() - setOfNotNull(state.documentId, state.onItsWay?.documentId)).randomOrNull(random)

    fun anySentence() = random.nextInt(SENTENCES)

    /** A new one, one that is in the library, or one that repairs a book there. */
    fun anyFile(): String = WalkingLibrary.ALL_BOOKS.random(random) + if (random.nextBoolean()) WalkingLibrary.REPAIRS else ""

    fun show(id: String, wish: ReaderWish) = navigator.showBook(id, wish)

    fun playPauseInSmallPlayer() {
        val button = listOf("Pause", "Play", "Start again").firstNotNullOfOrNull(::button) ?: return
        expected.toggle(state, button)
    }

    fun goBackToWaiting() {
        val button = button("Go back") ?: return
        expected.either("back to a book that may have been paused", button)
    }

    fun playPauseInReader() {
        val isAboutToPlay = state.onItsWay?.run { plays && documentId == readerId() } == true
        when {
            isAboutToPlay && reader.uiState.value.stand != Stand.OnlyShown -> expected.silence(reader::playPause)
            reader.uiState.value.stand == Stand.Heard -> expected.toggle(state, reader::playPause)
            else -> expected.ask(reader::playPause)
        }
    }

    /** Of the book in the reader. */
    fun lastSentence() = readerId()?.let(::lastSentenceOf) ?: 0

    private fun lastSentenceOf(id: String) = phone.library.books.texts.getValue(id).blocks.size - 1

    fun pressSentence(which: () -> Int = ::anySentence) {
        val press = { reader.jumpToSentence(which()) }
        if (reader.uiState.value.stand == Stand.OnlyShown) expected.ask(press) else press()
    }

    fun beginNote() {
        if (reader.uiState.value.content !is ReaderContent.Ready) return
        reader.openNote(anySentence())
        reader.writingNote()
        reader.writeNote("some words $steps")
    }

    /** Without a book in the player Android asks for the one that was played last, and plays it. (Also if somebody has paused meanwhile, but not here.) */
    fun playInSession() {
        if (app.session.mediaItemCount > 0) return expected.ask(app.session::play)
        expected.either("there may be no book") { android.launch { if (app.player.bringBack() && expected.kind != ExpectedVoice.Kind.Silence) app.session.play() } }
    }

    fun pullOutHeadset() {
        if (state.isPlaying || state.onItsWay?.plays == true) untilSilence(phone.sound::pullOutHeadset)
    }

    fun loseSound() {
        if (state.isPlaying && phone.sound.isWanted && endCall == null) untilSilence(phone.sound::lose)
    }

    /** It comes through Android and the player's thread. */
    private fun untilSilence(how: () -> Unit) = expected.silence {
        how()
        repeat(3) {
            turn()
            shadowOf(app.player.player.playbackLooper).idle()
        }
        eventually("silence") { !state.isPlaying && state.onItsWay?.plays != true }
    }

    fun call() {
        val end = endCall
        if (end != null) {
            end()
            endCall = null
        } else if (player.playWhenReady && phone.sound.isWanted) {
            endCall = phone.sound.beginCall()
        }
    }

    /** "End of chapter" is only offered in a book that has some. */
    fun setTimer(next: SleepTimer) {
        if (next == SleepTimer.EndOfChapter && state.documentId?.let(phone.library::hasChapters) != true) return
        expected.setTimer(next) { app.player.setSleepTimer(next) }
    }

    fun useModel(model: ModelSpec, works: Boolean) {
        app.speech.broken.clear()
        if (!works) app.speech.broken += model
        phone.settings.update { it.copy(activeModelId = model.info.id) }
        app.player.modelChanged()
    }

    /** What the reading waits for ends. A note on a page that was left is forgotten once that page is gone, and then nothing starts the reading. */
    fun endWait(how: () -> Unit) {
        if (state.isWaiting) eventually("the page that was left is gone") { activity == null || app.readers.size <= navigator.stack.count { it is Screen.Reader } }
        expected.endWait(how)
    }

    /** In Settings. The sample of one of them ends with the sheet. */
    fun choosePauses() = endWait {
        openPauses()
        pressOnPage(listOf("As in earlier versions", "Like a person who reads to you", "More time to take it in").random(random))
    }

    /** Pressed again, the speaker ends its sample. */
    fun hearPauses() = endWait {
        openPauses()
        val name = PauseStyle.entries.random(random).name
        pressOnPage("Hear $name", "Making a sample of $name", "Playing a sample of $name")
    }

    private fun openPauses() {
        navigator.push(Screen.Settings)
        pressOnPage("Pauses")
    }

    /** Quickly one after the other. The page can be left before the core has answered. */
    fun switchWords() {
        if (random.nextBoolean()) phone.corrections.answers = CompletableDeferred<Unit>().also(gates::add)
        navigator.push(Screen.Settings)
        navigator.push(Screen.Words)
        repeat(random.nextInt(1, 5)) {
            pressOnPage(phone.corrections.entries.random(random).name)
            app.words.state.value.entries?.associateTo(wantedWords) { it.id to it.isOn }
            pass(frames = random.nextInt(3))
        }
    }

    fun restoreBackup() {
        val backup = app.backup
        backup.dismiss()
        backup.open("${++backups * 37}")
        eventually("the backup's question") { backup.step.value is BackupStep.Asking }
        backup.restore(withSettings = random.nextBoolean())
    }

    /** Nobody presses so fast that the page of a book that was gone is still going, and is there again when the book is opened. */
    fun undo() {
        library.undoRemove()
        waitForLeftPage()
    }

    private fun waitForLeftPage() = eventually("the page that was left is gone") { app.readers.isEmpty() }

    /** Nobody types so fast that the page he left is still going. A restore can have given the books other names than the list has, so what he types is new there. */
    fun rename() {
        val id = anyBook() ?: return
        waitForLeftPage()
        library.askRename(id)
        val listed = library.uiState.value.rename?.title
        val name = generateSequence { "Invented $id ${random.nextInt(9)}" }.first { it != listed }
        library.rename(name)
        eventually("the name is kept") { phone.library.names[id] == name }
    }

    /** The question about it is in the library ([LibraryViewModel.acceptIncoming]). */
    fun send(file: String) = screens.ask { app.incoming.offer("content://$file", IncomingKind.Pdf, "$file.pdf") }

    /** In the library, or on the page about storage. */
    fun remove(id: String) = expected.remove(id) {
        if (isPossible(Needs.Library)) {
            // A book that was just added is in the list a moment later.
            eventually("$id in the list") { library.uiState.value.run { recent.any { it.documentId == id } || continueCard?.documentId == id } }
            library.askRemove(id)
            eventually("the question") { library.uiState.value.removeConfirm != null }
            library.confirmRemove(deleteExports = false)
        } else {
            val name = phone.library.names.getValue(id)
            answers += app.scope.launch { suspendRunCatching { app.removal.remove(id, name, deleteExports = false) } }
        }
    }

    fun slowBook() {
        anyBook()?.let(::slow)
    }

    private fun slow(id: String) {
        val gate = CompletableDeferred<Unit>().also(gates::add)
        phone.library.books.slow[id] = gate
        phone.audiobooks.slow[id] = gate
    }

    fun slowImport() {
        phone.library.slowImport = CompletableDeferred<Unit>().also(gates::add)
    }

    fun openGates() {
        gates.forEach { it.complete(Unit) }
        gates.clear()
        phone.library.books.slow.clear()
        phone.audiobooks.slow.clear()
        phone.library.slowImport = null
        phone.corrections.answers = null
    }

    fun breakSentence() {
        val broken = (state.currentSentenceId ?: 0) + random.nextInt(3)
        app.speech.instead = { if (it.sentenceId.toInt() == broken) throw LectriceError(ErrorName.Internal) else null }
    }

    /** The button that TalkBack finds with these words at its beginning. Null: there is none. */
    private fun button(words: String): (() -> Unit)? = buttonOf(nodes()) { it.startsWith(words) }

    private fun buttonOf(nodes: List<SemanticsNode>, isIt: (words: String) -> Boolean): (() -> Unit)? {
        val found = nodes.firstOrNull { node -> node.descriptions.any(isIt) && SemanticsActions.OnClick in node.config } ?: return null
        return { found.config[SemanticsActions.OnClick].action?.invoke() }
    }

    /** What is called one of [names] on a page of the settings, once it is there. Nothing when a PDF that was sent has opened over the page. */
    private fun pressOnPage(vararg names: String) =
        eventually("${names.first()} on the page") { navigator.top is Screen.Reader || buttonOf(pageNodes()) { it in names }?.invoke() != null }

    fun press(words: String) {
        button(words)?.invoke()
    }

    private val SemanticsNode.descriptions: List<String> get() = config.getOrNull(SemanticsProperties.ContentDescription) ?: config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    /** Without those of the settings' pages. */
    private fun nodes(): List<SemanticsNode> = windowNodes { !it.isSettingsPage }

    private fun pageNodes(): List<SemanticsNode> = windowNodes { true }.filter { it.isSettingsPage }.flatMap { below(it) { true } }

    private val SemanticsNode.isSettingsPage get() = config.getOrNull(SemanticsProperties.TestTag) == PRESSED_BY_NAME

    private fun windowNodes(goesInto: (SemanticsNode) -> Boolean): List<SemanticsNode> = roots(checkNotNull(activity).get().window.decorView).flatMap { below(it.semanticsOwner.rootSemanticsNode, goesInto) }

    /** Of the app's screens, or by the sheet of the pauses. */
    private fun isCovered(): Boolean = app.isCovered || pageNodes().any { "As in earlier versions" in it.descriptions }

    private fun roots(view: View): List<ViewRootForTest> = when (view) {
        is ViewRootForTest -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { roots(view.getChildAt(it)) }
        else -> emptyList()
    }

    private fun below(node: SemanticsNode, goesInto: (SemanticsNode) -> Boolean): List<SemanticsNode> =
        if (goesInto(node)) listOf(node) + node.children.flatMap { below(it, goesInto) } else emptyList()

    // ---- Time

    private fun turn() {
        turns++
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(1)
    }

    /** The clock goes on for everybody, one frame of the screen after the other. */
    fun pass(frames: Int) = repeat(frames) {
        ShadowSystemClock.advanceBy(FRAME)
        turn()
    }

    private fun eventually(what: String, isSo: () -> Boolean) {
        val deadline = System.nanoTime() + WAIT_NS
        while (true) {
            turn()
            if (isSo()) return
            check(System.nanoTime() < deadline) { "never: $what" }
            pass(1)
        }
    }

    private fun <T> eventuallyEqual(what: String, expected: () -> T, found: () -> T) {
        try {
            eventually(what) { expected() == found() }
        } catch (_: IllegalStateException) {
            assertEquals(what, expected(), found())
        }
    }

    // ---- What is always so

    private fun checkNow() {
        assertNull(expected.fault, expected.fault)
        assertNull("Play on a finished book reads only its last sentence", readsOnlyItsEnd)
        val now = state
        val id = now.documentId
        val items = (0 until player.mediaItemCount).map(player::getMediaItemAt)
        assertEquals("the player's sentences are of the heard book", setOfNotNull(id), items.map { it.mediaId.substringBefore(':') }.toSet())
        if (id != null) {
            assertEquals("the player is at the sentence", "$id:${now.currentSentenceId}", player.currentMediaItem?.mediaId)
            assertEquals("the lock screen has one name", setOf(now.title), items.map { it.mediaMetadata.albumTitle?.toString() }.toSet())
        }
        assertEquals("both know whether it plays", player.playWhenReady, now.isPlaying)
        assertFalse("nobody has asked for a voice", expected.kind == ExpectedVoice.Kind.Silence && (now.isListenedTo || now.onItsWay?.plays == true))
        assertFalse("it is heard and waits", id != null && id == app.player.waiting.value?.documentId)
        if (now.wasPlayed) assertEquals("a restart brings this book", id, phone.settings.settings.value.lastPlayedDocumentId)
        val saved = phone.library.books.saved.drop(placesSeen)
        placesSeen += saved.size
        for ((book, sentence) in saved) assertTrue("a place of $book that nobody heard: $sentence", sentence in heard[book].orEmpty())
        if (activity == null) return
        val shown = navigator.stack.filterIsInstance<Screen.Reader>()
        assertTrue("more than one reader: $shown", shown.size <= 1)
        for ((book, reader) in app.readers) if (reader.uiState.value.stand == Stand.OnlyShown) assertNothingOfTheVoice(book, reader.uiState.value)
    }

    /** The next sentences would be for nobody, whatever happens to the app meanwhile. */
    private fun checkNobodyIsReadTo() {
        val asked = askedUntilThen
        when {
            isInFront || player.playWhenReady -> askedUntilThen = null
            asked != null -> assertEquals("sentences that nobody waits for", asked, app.speech.asked.size)
            else -> {
                // One can be on its way.
                shadowOf(app.player.player.playbackLooper).idle()
                pass(3)
                if (!player.playWhenReady) askedUntilThen = app.speech.asked.size
            }
        }
    }

    private fun assertNothingOfTheVoice(id: String, ui: ReaderUiState) =
        assertEquals("$id is only shown", List(8) { null }, listOf(ui.player, ui.listen, ui.currentSentenceId, ui.currentBlockIndex, ui.currentPage, ui.back, ui.helper, ui.banner))

    /** Whoever listens hears the same book, and its next sentences. */
    private fun checkGoesOn(was: PlaybackState) {
        val opened = activity?.let { readerId() }
        // The voice has just ended by itself, for a reason. Nobody listens any more, so the book that is opened takes the player.
        if (expected.kind == ExpectedVoice.Kind.Silence && opened != null && opened != was.documentId && opened == state.documentId) return
        assertEquals("another book is heard", was.documentId, state.documentId)
        val sentences = checkNotNull(state.currentSentenceId) - checkNotNull(was.currentSentenceId)
        assertTrue("went back by $sentences", sentences >= 0 || was.documentId in moved)
        assertEquals("jumped", was.jumps.arrival, state.jumps.arrival)
    }

    // ---- What is so once everything that was asked for is done

    private fun rest() {
        openGates()
        eventually("an answer to everything") { state.onItsWay == null && app.imports.jobs.value.isEmpty() && answers.all(Job::isCompleted) }
        answers.clear()
        expected.look()
        if (expected.kind == ExpectedVoice.Kind.Voice) eventually("the voice") { state.isHeardOrOver }
        eventuallyEqual("the timer is on", { expected.timer != SleepTimer.Off }, { state.sleep != SleepTimer.Off })
        checkPlaces()
        checkNames()
        eventuallyEqual("the words are switched as they were pressed", { wantedWords }, { phone.corrections.entries.associate { it.id to it.isOn }.filterKeys(wantedWords::containsKey) })
        if (isInFront) checkScreens()
        eventuallyEqual("the words that are read are those of the newest text", { state.run { currentSentenceId?.let { phone.library.words(checkNotNull(documentId), it) } } }, { player.currentMediaItem?.mediaMetadata?.title?.toString() })
        checkNow()
        moved.clear()
        expected.rest()
        onState(state)
    }

    /** A book that isn't heard is where it was left. */
    private fun checkPlaces() {
        for (id in phone.library.booksThere()) {
            if (id == state.documentId) continue
            val place = left[id] ?: continue
            eventuallyEqual("the place of $id", { near(id, place) }, { near(id, phone.library.books.places[id]?.sentenceId ?: 0) })
        }
    }

    /** A restored backup gives other ones. */
    private fun checkNames() {
        state.documentId?.let { id -> eventuallyEqual("the name of the heard book", { phone.library.names[id] }, { state.title }) }
        app.player.waiting.value?.let { book -> eventuallyEqual("the name of the book that waits", { phone.library.names[book.documentId] }, { app.player.waiting.value?.title }) }
    }

    private fun near(id: String, sentenceId: Int?) = phone.library.placeNear(id, sentenceId)

    private fun checkScreens() {
        navigator.stack.filterIsInstance<Screen.Reader>().singleOrNull()?.let { shown -> assertFalse("a removed book is shown", app.removal.pending.value.any { it.documentId == shown.documentId }) }
        if (navigator.top is Screen.Reader) checkReader()
        checkSmallPlayer()
        eventuallyEqual("the message about the book that waits", { app.player.waiting.value?.documentId?.takeUnless { isCovered() } }, { (app.messages.seen.value as? AppMessage.Waits)?.documentId })
        if (navigator.top == Screen.Library) checkLibrary()
    }

    private fun checkReader() {
        eventuallyEqual("the reader that lives", { listOfNotNull(readerId()) }, { app.readers.map { it.first } })
        val id = readerId() ?: return
        val ui = { reader.uiState.value }
        eventually("the text of $id") { ui().content is ReaderContent.Ready }
        eventuallyEqual("the name of $id", { phone.library.names[id] }, { (ui().content as? ReaderContent.Ready)?.title })
        eventuallyEqual("the stand of $id", { if (state.documentId == id) Stand.Heard else Stand.OnlyShown }, { ui().stand })
        eventuallyEqual("the newest text of $id", { phone.library.books.texts.getValue(id).blocks.size }, { (ui().content as? ReaderContent.Ready)?.blocks?.size })
        if (state.documentId == id) {
            eventuallyEqual("the yellow sentence", { state.currentSentenceId }, { ui().currentSentenceId })
            eventuallyEqual("what the pill says", { state.isPlaying }, { ui().player?.isPlaying })
        } else {
            left[id]?.let { place ->
                val places = (readInOneTurn[id]?.sentences.orEmpty() + place).mapTo(mutableSetOf()) { near(id, it) }
                eventually("$id is shown where it was left, at one of $places") { near(id, ui().startAt?.sentenceId) in places }
            }
        }
        eventually("no spinner") { !ui().playsWhenLoaded }
    }

    /** What nobody covers, and TalkBack finds. */
    private fun checkSmallPlayer() {
        fun isWanted() = state.wasPlayed && !isCovered() && navigator.top.let { it !is Screen.Reader || it.documentId != state.documentId }
        eventuallyEqual("the small players", { if (isWanted()) 1 else 0 }, { nodes().count { "Player" in it.descriptions } })
        if (isWanted()) eventually("its name and page") { nodes().any { node -> node.descriptions.any { it.startsWith("Back to") && state.title.orEmpty() in it && "page ${state.pageLabel}" in it } } }
    }

    private fun checkLibrary() {
        eventually("the library") { app.libraryPage != null }
        val page = { library.uiState.value }
        eventuallyEqual("the books of the library", { phone.library.booksThere().toSet() }, { page().run { recent.map { it.documentId } + listOfNotNull(continueCard?.documentId) }.toSet() })
        eventuallyEqual("the row of the small player", { state.documentId.takeIf { state.wasPlayed } }, { page().recent.firstOrNull { it.inPlayer != null }?.documentId })
        if (state.wasPlayed) eventually("no card beside the small player") { page().continueCard == null }
    }

    /** Whatever was before, a book that somebody listens to is read, sentence after sentence, until he pauses it. */
    fun end() {
        expected.nextStep("at last")
        if (endCall != null) call()
        openApp()
        app.isCovered = false
        app.speech.broken.clear()
        app.speech.instead = { null }
        rest()
        setTimer(SleepTimer.Off)
        val id = anyBook() ?: return
        phone.settings.setAudioSource(id, AudioSource.Generated)
        expected.ask { show(id, ReaderWish.Listen) }
        waitForPage()
        rest()
        assertEquals(id, state.documentId)
        // The book can have been read to its end meanwhile, and a mere jump starts no voice then.
        expected.ask { reader.playFrom(5) }
        rest()
        val from = checkNotNull(state.currentSentenceId)
        eventually("the sentence after $from") { checkNotNull(state.currentSentenceId) > from }
        expected.silence(app.player::pause)
        rest()
    }

    private companion object {
        const val SENTENCES = 200
        const val REST_EVERY = 8
        const val WAIT_NS = 30_000_000_000L
        val FRAME: Duration = Duration.ofMillis(16)
    }
}
