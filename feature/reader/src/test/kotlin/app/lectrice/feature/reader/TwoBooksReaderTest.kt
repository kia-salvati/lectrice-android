package app.lectrice.feature.reader

import androidx.lifecycle.ViewModelStore
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.AudiobookKind
import app.lectrice.core.model.AudiobookLink
import app.lectrice.core.model.AudiobookMode
import app.lectrice.core.model.Bookmark
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.HelperLink
import app.lectrice.core.model.HelperState
import app.lectrice.core.model.JumpHistory
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.OnItsWay
import app.lectrice.core.model.PairedComputer
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.PrepareScope
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.TocEntry
import app.lectrice.core.model.UnsavedNotes
import app.lectrice.core.model.VoiceRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The reader shows one book, and the player may hold another one. */
@OptIn(ExperimentalCoroutinesApi::class)
class TwoBooksReaderTest {
    private val dispatcher = StandardTestDispatcher()

    /** The book on the screen, left at sentence 1. Invented: chapter 1 holds sentences 0–3, chapter 2 sentences 4–5. */
    private val shown = inventedDocument().copy(toc = listOf(TocEntry(0, "1. First", 1, 0, 1), TocEntry(1, "2. Second", 1, 4, 3)), lastSentenceId = 1)
    private val ownPlace = LookAt(blockIndex = 0, sentenceId = 1)
    private val appScope = CoroutineScope(dispatcher)
    private val settings = FakeSettings()
    private val playback = BooksPlayback(appScope, settings)
    private val prepares = FakePrepares()
    private val audiobooks = FakeAudiobooks()
    private val laptop = PairedComputer("0123456789abcdef", "Laptop", null, null, 1, null)
    private val helper = FakeHelper().apply { state.value = HelperState(enabled = true, link = HelperLink.Connected, computers = listOf(laptop), active = laptop) }

    /** Another book, in the middle of a sentence that this one has, too, and with all that a player can have to say. */
    private val another = PlaybackState(
        documentId = "another", currentSentenceId = 3, status = PlaybackStatus.Playing, wasPlayed = true, source = AudioSource.Audiobook, audiobookMissing = true,
        jumps = JumpHistory(backTo = 5, arrival = 7), skippedCount = 2, readyAheadMs = 60_000, title = "Another Book",
    )
    private val anotherPaused = another.copy(status = PlaybackStatus.Paused)

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun newReader(library: LibraryRepository = FakeLibrary(shown), bookmarks: FakeBookmarks = FakeBookmarks(), voices: VoiceRepository = FakeVoices()) = ReaderViewModel(
        shown.id, library, playback, settings, voices, NoSamples, FakeVoice(), FakeModels(slowPhone = true), RecordingNavigation(),
        PreparePresenter(shown.id, prepares, FakeModels(slowPhone = true), helper) { 0L },
        AudiobookSourcePresenter(shown.id, audiobooks, playback, settings),
        helper, bookmarks, FakeSearch(), FakePages(), UnsavedNotes(bookmarks, FakeNotesFile(), appScope, dispatcher) {}, appScope, MutableStateFlow(null),
        clockMs = { 0L },
        computation = dispatcher,
    )

    private fun TestScope.reader(wish: ReaderWish? = ReaderWish.Look, library: LibraryRepository = FakeLibrary(shown), bookmarks: FakeBookmarks = FakeBookmarks()) = newReader(library, bookmarks).also {
        if (wish != null) it.open(wish)
        advanceUntilIdle()
    }

    private fun TestScope.readerWhile(playing: PlaybackState, wish: ReaderWish? = ReaderWish.Look, library: LibraryRepository = FakeLibrary(shown)): ReaderViewModel {
        playback.state.value = playing
        return reader(wish, library)
    }

    private fun leave(model: ReaderViewModel) = ViewModelStore().apply { put("reader", model) }.clear()

    private fun assertNothingOfTheVoice(state: ReaderUiState) = assertEquals(
        listOf(Stand.OnlyShown, null, null, null, null, null, null, null, null),
        state.run { listOf(stand, player, listen, currentSentenceId, currentBlockIndex, currentPage, back, helper, banner) },
    )

    private fun link(mode: AudiobookMode = AudiobookMode.Sentences) {
        audiobooks.links.value = mapOf(shown.id to AudiobookLink(shown.id, "/e1.m4b", AudiobookKind.OwnExport, mode, remapped = false, matchedPercent = 100, fileSpeedPercent = 100, durationMs = 1, voiceId = null, displayName = "e1.m4b", sizeBytes = 1, lastModified = 0, linkedAt = 0))
    }

    // ---- What is on the screen ----------------------------------------------------------------------------------

    @Test
    fun `a book that is opened while another one is listened to is only shown, at its own place, and nothing of the voice is in it`() = runTest(dispatcher) {
        val model = readerWhile(another)

        assertTrue(model.uiState.value.content is ReaderContent.Ready)
        assertNothingOfTheVoice(model.uiState.value)
        assertEquals(ownPlace, model.uiState.value.startAt)
        assertEquals("the reading isn't touched", another to 0, playback.state.value to playback.asked)
        assertEquals("no message about a sentence of the other book", null, model.uiState.value.message)

        playback.state.value = another.copy(currentSentenceId = 4, jumps = JumpHistory(backTo = 0, arrival = 8), skippedCount = 3)
        advanceUntilIdle()
        assertNothingOfTheVoice(model.uiState.value)
        assertEquals(ownPlace to null, model.uiState.value.startAt to model.uiState.value.message)
    }

    @Test
    fun `the first picture of the screen is right already`() = runTest(dispatcher) {
        playback.state.value = another
        val model = newReader()
        model.open(ReaderWish.Listen)
        assertNothingOfTheVoice(model.uiState.value)
        assertTrue(model.uiState.value.playsWhenLoaded)
    }

    @Test
    fun `what waits for a note, a sample or another voice is listened to as well`() = runTest(dispatcher) {
        val model = readerWhile(anotherPaused.copy(isWaiting = true))
        assertNothingOfTheVoice(model.uiState.value)
        playback.slow = CompletableDeferred()
        model.listen()
        advanceUntilIdle()
        assertNothingOfTheVoice(model.uiState.value)
        assertEquals("another" to true, playback.state.value.documentId to model.uiState.value.playsWhenLoaded)
    }

    /** Its reader was left. */
    @Test
    fun `a third book that is on its way to be listened to counts as listened to`() = runTest(dispatcher) {
        for (before in listOf(PlaybackState(), anotherPaused)) {
            playback.state.value = before
            playback.slow = CompletableDeferred()
            playback.listenTo("third") { inventedDocument("third") }
            assertNothingOfTheVoice(reader().uiState.value)
            playback.slow?.complete(Unit)
            advanceUntilIdle()
            assertEquals("third" to true, playback.state.value.run { documentId to isPlaying })
        }
    }

    @Test
    fun `the pill, the yellow sentence and the way back go when another book takes over, and the page stays where it is`() = runTest(dispatcher) {
        val model = readerWhile(another.copy(documentId = shown.id, currentSentenceId = 4))
        playback.state.update { it.copy(jumps = JumpHistory(backTo = 1, arrival = 8)) }
        runCurrent()
        model.uiState.value.run {
            assertEquals(listOf(Stand.Heard, 4, 2, 3), listOf(stand, currentSentenceId, currentBlockIndex, currentPage))
            listOf(player, listen, back?.takeIf { it.isOffered }, helper, banner).forEach(::assertNotNull)
        }
        val before = model.uiState.value

        playback.state.value = another
        advanceUntilIdle()

        assertNothingOfTheVoice(model.uiState.value)
        assertEquals(LookAt(2, 4) to before.followRequest, model.uiState.value.startAt to model.uiState.value.followRequest)
        assertEquals(before.content, model.uiState.value.content)

        model.goBack()
        assertEquals(0, playback.backs)
    }

    @Test
    fun `at a normal opening the book is never only shown, however long its text and the player take`() = runTest(dispatcher) {
        for (wish in ReaderWish.entries) for (before in listOf(PlaybackState(), anotherPaused)) {
            playback.state.value = before
            playback.slow = CompletableDeferred()
            val library = WaitingLibrary(shown)
            val model = readerWhile(before, wish, library)
            val stands = mutableListOf(model.uiState.value.stand)
            val watch = model.uiState.onEach { stands += it.stand }.launchIn(CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
            advanceUntilIdle()
            assertEquals("while its text loads", setOf(Stand.Undecided), stands.toSet())
            library.isReady.complete(Unit)
            advanceUntilIdle()
            assertTrue(model.uiState.value.content is ReaderContent.Ready)
            assertEquals("while the player takes it in", setOf(Stand.Undecided), stands.toSet())
            assertEquals(null to ownPlace, model.uiState.value.player to model.uiState.value.startAt)
            assertEquals(wish == ReaderWish.Listen, model.uiState.value.playsWhenLoaded)
            playback.slow?.complete(Unit)
            advanceUntilIdle()

            assertEquals(listOf(Stand.Undecided, Stand.Heard), stands.distinct())
            assertEquals(wish == ReaderWish.Listen, playback.state.value.isPlaying)
            assertFalse(model.uiState.value.playsWhenLoaded)
            watch.cancel()
            leave(model)
        }
    }

    @Test
    fun `a book that the player can't take in is shown all the same`() = runTest(dispatcher) {
        playback.slow = CompletableDeferred()
        val model = reader()
        assertEquals(Stand.Undecided, model.uiState.value.stand)

        playback.slow?.completeExceptionally(IllegalStateException())
        advanceUntilIdle()

        assertEquals(Stand.OnlyShown, model.uiState.value.stand)
        assertTrue(model.uiState.value.content is ReaderContent.Ready)
    }

    /** As in the app: what a new view model starts runs at once, as far as it gets. */
    @Test
    fun `a reader whose book is there at once is ready when it is made`() = runTest(dispatcher) {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        for (wish in ReaderWish.entries) {
            playback.state.value = anotherPaused
            val model = reader(wish)
            assertEquals(listOf(Stand.Heard, 1, wish == ReaderWish.Listen), model.uiState.value.run { listOf(stand, currentSentenceId, player?.isPlaying) })
            playback.state.value = another
            assertNothingOfTheVoice(model.uiState.value)
            model.listen()
            advanceUntilIdle()
            assertEquals(Stand.Heard, model.uiState.value.stand)
            leave(model)
        }
    }

    @Test
    fun `the heard book comes with its sentence, and the name of its voice follows`() = runTest(dispatcher) {
        playback.state.value = another.copy(documentId = shown.id)
        val library = WaitingLibrary(shown)
        val areThere = CompletableDeferred<Unit>()
        val model = newReader(library, voices = object : VoiceRepository {
            override suspend fun listVoices() = FakeVoices().listVoices().also { areThere.await() }
        })
        model.open(ReaderWish.Look)
        advanceUntilIdle()
        library.isReady.complete(Unit)
        advanceUntilIdle()
        assertEquals(3 to null, model.uiState.value.run { currentSentenceId to player?.voice })

        areThere.complete(Unit)
        advanceUntilIdle()
        assertEquals("Heart", model.uiState.value.player?.voice?.name)
    }

    @Test
    fun `the button shows that the voice reads this book also while its text still loads, and pauses it`() = runTest(dispatcher) {
        val library = WaitingLibrary(shown)
        val model = readerWhile(another.copy(documentId = shown.id, audiobookMissing = false), library = library)
        assertEquals(Stand.Heard to true, model.uiState.value.stand to model.uiState.value.playsWhenLoaded)

        model.playPause()
        advanceUntilIdle()
        assertFalse(playback.state.value.isPlaying || model.uiState.value.playsWhenLoaded)

        library.isReady.complete(Unit)
        advanceUntilIdle()
        assertEquals(false, model.uiState.value.player?.isPlaying)
    }

    // ---- Listening ----------------------------------------------------------------------------------------------

    @Test
    fun `Listen to takes over at the book's own place, and the other one reads on until it is there`() = runTest(dispatcher) {
        for (wish in ReaderWish.entries) {
            playback.slow = CompletableDeferred()
            val model = readerWhile(another, wish)
            val follows = model.uiState.value.followRequest
            model.listen()
            model.listen()
            model.playPause()
            advanceUntilIdle()
            assertEquals("another" to true, playback.state.value.run { documentId to isPlaying })
            assertNothingOfTheVoice(model.uiState.value)
            assertTrue("its button waits", model.uiState.value.playsWhenLoaded)

            playback.slow?.complete(Unit)
            advanceUntilIdle()
            assertEquals(shown.id to 1, playback.opened)
            model.uiState.value.run { assertEquals(listOf(Stand.Heard, 1, false, true), listOf(stand, currentSentenceId, playsWhenLoaded, player?.isPlaying)) }
            assertEquals("the view comes to the sentence, wherever it was", follows + 1, model.uiState.value.followRequest)
            leave(model)
        }
    }

    @Test
    fun `a sentence that is pressed is listened to from there, and the last one that is pressed counts`() = runTest(dispatcher) {
        val presses: List<ReaderViewModel.() -> Unit> = listOf({ jumpToSentence(3) }, { playFrom(3) }, { tapBlock(1); jumpToSentence(3) })
        for (press in presses) {
            val model = readerWhile(another)
            playback.slow = CompletableDeferred()
            model.press()
            advanceUntilIdle()
            assertEquals("another", playback.state.value.documentId)
            playback.slow?.complete(Unit)
            advanceUntilIdle()
            assertEquals(shown.id to 3, playback.opened)
            assertEquals("no move of the book that was heard", null, playback.jumpedTo)
            assertEquals("and there is a way back to its own place", BackUi("1", isOffered = false), model.uiState.value.back)
            leave(model)
        }
    }

    @Test
    fun `a sentence that isn't read aloud is listened to from the next one that is`() = runTest(dispatcher) {
        val model = readerWhile(another, library = FakeLibrary(shown, silent = setOf(2)))
        model.jumpToSentence(2)
        advanceUntilIdle()
        assertEquals(shown.id to 3, playback.opened)
    }

    @Test
    fun `a press on a sentence while the book comes in paused is lost, as it was, but Play from here isn't`() = runTest(dispatcher) {
        playback.slow = CompletableDeferred()
        val model = readerWhile(anotherPaused)
        model.jumpToSentence(3)
        assertEquals(emptyList<Pair<String, Int?>>(), playback.listened)
        model.playFrom(3)
        model.jumpToSentence(5)
        playback.slow?.complete(Unit)
        advanceUntilIdle()
        assertEquals("once it is to be listened to, the last press counts", shown.id to 5, playback.opened)
        assertEquals(1, playback.plays)
    }

    @Test
    fun `chapters, bookmarks and places that were found only move the view of a book that is only shown`() = runTest(dispatcher) {
        val model = readerWhile(another)
        val follows = model.uiState.value.followRequest
        val looks: List<Pair<LookAt, ReaderViewModel.() -> Unit>> = listOf(LookAt(2, 4) to { goToChapter(4) }, LookAt(1, 3) to { goToPlace(3) }, LookAt(2, 5) to { lookAtPlace(5) })
        for ((place, look) in looks) {
            model.look()
            advanceUntilIdle()
            assertEquals(place, model.uiState.value.lookAt)
            model.looked()
        }
        assertEquals(another to 0, playback.state.value to playback.asked)
        assertEquals(emptyList<Pair<String, Int?>>() to follows, playback.listened to model.uiState.value.followRequest)
    }

    @Test
    fun `a place that was found only moves the view of the heard book, too, and a chapter takes the voice along`() = runTest(dispatcher) {
        val model = reader()
        model.lookAtPlace(4)
        assertEquals(LookAt(2, 4) to 0, model.uiState.value.lookAt to playback.asked)

        model.looked()
        model.goToChapter(4)
        assertEquals(null to 4, model.uiState.value.lookAt to playback.jumpedTo)
    }

    @Test
    fun `nothing else that is pressed in a book that is only shown reaches the one that is heard`() = runTest(dispatcher) {
        val model = readerWhile(another)
        model.next()
        model.previous()
        model.nextSection()
        model.previousSection()
        model.seekTo(1f)
        model.goBack()
        model.pressBookmark()
        model.prepare(PrepareScope.ThisChapter)
        advanceUntilIdle()

        assertEquals(another to 0, playback.state.value to playback.asked)
        assertEquals("the sentence of another book says nothing about this one", 0, prepares.requests.size)
        assertNull(model.uiState.value.message)
        assertEquals(0, model.uiState.value.marks.size)
    }

    @Test
    fun `the button of a book on its way takes back that it plays`() = runTest(dispatcher) {
        playback.slow = CompletableDeferred()
        val model = readerWhile(anotherPaused)
        for (isWanted in listOf(true, false, true, false)) {
            model.playPause()
            advanceUntilIdle()
            assertEquals(Stand.Undecided to isWanted, model.uiState.value.stand to model.uiState.value.playsWhenLoaded)
        }
        playback.slow?.complete(Unit)
        advanceUntilIdle()
        assertEquals("somebody opened it, so it comes, paused", listOf(Stand.Heard, 0, 0), listOf(model.uiState.value.stand, playback.plays, playback.toggles))
    }

    /** Its audio source was changed, so the player takes it in once more. */
    @Test
    fun `the heard book that is on its way itself stays the heard one, and its button takes back that it plays`() = runTest(dispatcher) {
        val model = readerWhile(anotherPaused.copy(documentId = shown.id))
        playback.state.value = playback.state.value.copy(onItsWay = OnItsWay(shown.id, plays = true))
        advanceUntilIdle()
        assertEquals(Stand.Heard to true, model.uiState.value.stand to model.uiState.value.playsWhenLoaded)
        assertNotNull(model.uiState.value.player)

        model.playPause()
        assertEquals(1 to 0, playback.pauses to playback.toggles)
    }

    @Test
    fun `a book that is left while it is on its way to be listened to comes in, and a look at it ends`() = runTest(dispatcher) {
        for (listens in listOf(true, false)) {
            playback.slow = CompletableDeferred()
            val model = readerWhile(if (listens) another else anotherPaused)
            if (listens) model.listen()
            leave(model)
            playback.slow?.complete(Unit)
            advanceUntilIdle()
            assertEquals(if (listens) shown.id else "another", playback.state.value.documentId)
        }
    }

    // ---- Coming to the heard book, and coming back after the process was ended ------------------------------------

    @Test
    fun `whoever comes to the heard book sees its sentence, and a banner that was closed`() = runTest(dispatcher) {
        val model = readerWhile(another.copy(documentId = shown.id))
        val before = model.uiState.value
        for (wish in ReaderWish.entries) model.open(wish)
        advanceUntilIdle()
        assertEquals(before.followRequest + 2 to before.bannerRequest + 2, model.uiState.value.run { followRequest to bannerRequest })
        assertEquals("only Listen plays", 1, playback.plays)
    }

    /** A headset is pulled out in that moment, for instance. The player is at the state again that it told last, and doesn't tell it twice. */
    @Test
    fun `Play that is taken back at once leaves no button that says it plays`() = runTest(dispatcher) {
        val model = readerWhile(anotherPaused.copy(documentId = shown.id, audiobookMissing = false))
        val before = playback.state.value
        model.open(ReaderWish.Listen)
        playback.pause()
        advanceUntilIdle()
        assertEquals(before, playback.state.value)
        assertEquals(false, model.uiState.value.player?.isPlaying)
    }

    @Test
    fun `a book that is opened once more takes the place of one that rests by now`() = runTest(dispatcher) {
        val model = readerWhile(another)
        playback.state.value = anotherPaused
        advanceUntilIdle()
        assertEquals("a pause alone changes nothing", Stand.OnlyShown, model.uiState.value.stand)

        model.open(ReaderWish.Look)
        advanceUntilIdle()
        assertEquals(listOf(Stand.Heard, shown.id to 1, 0), listOf(model.uiState.value.stand, playback.opened, playback.plays))
    }

    @Test
    fun `a screen that is only back asks nothing of the player, and waits for the book that is brought back`() = runTest(dispatcher) {
        val model = reader(wish = null)
        assertTrue(model.uiState.value.content is ReaderContent.Ready)
        assertEquals("nothing is known yet", Stand.Undecided to emptyList<String>(), model.uiState.value.stand to playback.looks)
        playback.state.value = PlaybackState(onItsWay = OnItsWay("another", plays = false))
        advanceUntilIdle()
        assertEquals(Stand.Undecided, model.uiState.value.stand)

        playback.state.value = anotherPaused
        advanceUntilIdle()
        assertNothingOfTheVoice(model.uiState.value)
        assertEquals(emptyList<String>() to 0, playback.looks to playback.asked)

        playback.state.value = PlaybackState()
        advanceUntilIdle()
        assertEquals("the heard book was removed: this one still offers its voice", Stand.OnlyShown, model.uiState.value.stand)
    }

    @Test
    fun `a screen that is back shows the voice again if its book is brought back, and looks when it is told that none is`() = runTest(dispatcher) {
        val broughtBack = reader(wish = null)
        playback.state.value = anotherPaused.copy(documentId = shown.id)
        advanceUntilIdle()
        assertEquals(Stand.Heard to 3, broughtBack.uiState.value.stand to broughtBack.uiState.value.currentSentenceId)
        leave(broughtBack)

        playback.state.value = PlaybackState()
        val model = reader(wish = null)
        model.open(ReaderWish.Look)
        advanceUntilIdle()
        assertEquals(Stand.Heard to 1, model.uiState.value.stand to model.uiState.value.currentSentenceId)
    }

    // ---- What belongs to the book, not to the voice ---------------------------------------------------------------

    @Test
    fun `the heard book is read again when its text was made anew, before the page shows it`() = runTest(dispatcher) {
        playback.slow = CompletableDeferred()
        val model = readerWhile(another.copy(documentId = shown.id), library = FakeLibrary(shown, isOutdated = true))
        assertEquals(listOf(shown.id) to ReaderContent.Recleaning, playback.readAgain to model.uiState.value.content)
        playback.slow?.complete(Unit)
        advanceUntilIdle()
        assertTrue(model.uiState.value.content is ReaderContent.Ready)

        reader()
        assertEquals("a text that is as it was isn't read twice", 1, playback.readAgain.size)
    }

    @Test
    fun `what is read aloud follows the player in the heard book and the settings in another one`() = runTest(dispatcher) {
        val withCode = ReadAloud(skippedBlocks = true)
        val withNotes = ReadAloud(footnotes = true)
        val library = FakeLibrary(shown)
        val model = readerWhile(another.copy(readAloud = withNotes), library = library)
        assertEquals(ReadAloud(), model.uiState.value.readAloud)

        settings.update { it.copy(readAloud = withCode) }
        advanceUntilIdle()
        assertEquals(withCode to withCode, model.uiState.value.readAloud to library.orders.last())

        playback.state.value = another.copy(documentId = shown.id, readAloud = withNotes)
        advanceUntilIdle()
        assertEquals("an audiobook reads what it was made with", withNotes to withNotes, model.uiState.value.readAloud to library.orders.last())
    }

    @Test
    fun `Prepare is offered by the sound of the book on the screen`() = runTest(dispatcher) {
        val model = readerWhile(another)
        assertNotNull("the heard one plays from a file, this one doesn't", model.uiState.value.prepare)

        link()
        model.setAudioSource(AudioSource.Audiobook)
        model.listen()
        advanceUntilIdle()
        assertNull("both do", model.uiState.value.prepare)
        leave(model)

        assertNull(readerWhile(another.copy(source = AudioSource.Generated)).uiState.value.prepare)
    }

    @Test
    fun `the sound is chosen for the book on the screen, never for the heard one`() = runTest(dispatcher) {
        link()
        val playing = another.copy(source = AudioSource.Generated, audiobookMissing = false)
        val model = readerWhile(playing)
        val chosen = { advanceUntilIdle(); settings.audioSource(shown.id) to settings.audioSource("another") }

        model.setAudioSource(AudioSource.Audiobook)
        assertEquals(AudioSource.Audiobook to AudioSource.Generated, chosen())
        model.removeAudiobookLink()
        assertEquals("it goes back to speech with its link", AudioSource.Generated to AudioSource.Generated, chosen())
        model.linkAudiobook("content://audio/1")
        assertEquals(AudioSource.Audiobook to AudioSource.Generated, chosen())
        assertEquals(playing, playback.state.value)
    }

    @Test
    fun `without its audiobook the heard book keeps its sound when the link of another one goes`() = runTest(dispatcher) {
        link()
        val model = readerWhile(another)
        model.removeAudiobookLink()
        advanceUntilIdle()
        assertEquals("speech is what it has already", null to another, playback.source to playback.state.value)
    }

    @Test
    fun `a note in a book that is only shown lets the heard one wait and go on`() = runTest(dispatcher) {
        playback.state.value = another
        val model = reader(bookmarks = FakeBookmarks(Bookmark(3, 1, null)))
        model.openNote(3)
        model.writingNote()
        playback.state.value = anotherPaused.copy(isWaiting = true)
        advanceUntilIdle()
        assertNothingOfTheVoice(model.uiState.value)
        model.closeNote()
        advanceUntilIdle()
        assertEquals(listOf("wait", "go on"), playback.noted)

        model.openNote(3)
        leave(model)
        assertEquals("left with it open, nothing goes on by itself", listOf("wait", "go on", "forget"), playback.noted)
    }

    @Test
    fun `a book whose text can't be loaded asks nothing of the player`() = runTest(dispatcher) {
        val model = readerWhile(another, library = FakeLibrary(shown, failure = ErrorName.Internal))
        model.listen()
        model.playPause()
        advanceUntilIdle()
        assertEquals(emptyList<Pair<String, Int?>>() to 0, playback.listened to playback.asked)
        assertEquals(another, playback.state.value)
    }
}
