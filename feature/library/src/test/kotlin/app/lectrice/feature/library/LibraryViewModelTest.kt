package app.lectrice.feature.library

import app.lectrice.core.model.AppSettings
import app.lectrice.core.model.AudioExport
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.AudiobookImport
import app.lectrice.core.model.AudiobookMode
import app.lectrice.core.model.AudiobookRepository
import app.lectrice.core.model.AudiobookTimeline
import app.lectrice.core.model.Block
import app.lectrice.core.model.BlockKind
import app.lectrice.core.model.BookProgress
import app.lectrice.core.model.DamagedBook
import app.lectrice.core.model.Document
import app.lectrice.core.model.DocumentOverview
import app.lectrice.core.model.DocumentSummary
import app.lectrice.core.model.DocumentUsage
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.ExportRepository
import app.lectrice.core.model.ExportStatus
import app.lectrice.core.model.FileTimes
import app.lectrice.core.model.ImportQueue
import app.lectrice.core.model.ImportResult
import app.lectrice.core.model.IncomingFiles
import app.lectrice.core.model.IncomingKind
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.LibraryNotice
import app.lectrice.core.model.LibraryNotices
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.OnItsWay
import app.lectrice.core.model.PauseStyle
import app.lectrice.core.model.PdfInfo
import app.lectrice.core.model.PdfSource
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.PlaybackSpeed
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.ReadingLength
import app.lectrice.core.model.ReadingParts
import app.lectrice.core.model.ReadingProgress
import app.lectrice.core.model.RemovalController
import app.lectrice.core.model.Sentence
import app.lectrice.core.model.SettingsStore
import app.lectrice.core.model.StorageUsage
import app.lectrice.core.model.SummaryPage
import app.lectrice.core.model.TimedSentence
import app.lectrice.core.model.UncountedBooks
import app.lectrice.core.model.VoiceAvailability
import app.lectrice.core.model.VoiceState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.lang.reflect.Proxy

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val library = FakeLibrary()
    private val exports = FakeExports()
    private val settings = FakeSettings()
    private val incoming = IncomingFiles()
    private val navigation = FakeNavigation()
    private val notices = LibraryNotices()
    private val retitled = mutableListOf<Pair<String, String>>()
    private val sources = mutableListOf<Pair<String, AudioSource>>()
    private val player = MutableStateFlow(PlaybackState())
    private lateinit var removal: RemovalController
    private val uncounted = UncountedBooks()

    /** One that is older than the library's screen. */
    private var imports: ImportQueue? = null

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    /** [seen]: what the screen could have drawn from the start on. */
    private fun TestScope.viewModel(seen: MutableList<LibraryUiState> = mutableListOf()): LibraryViewModel {
        val playback = object : PlaybackController by unused() {
            override val state = player
            override suspend fun stopFor(documentId: String) {
                if (player.value.documentId == documentId) player.value = PlaybackState()
            }
            override fun retitle(documentId: String, title: String) {
                retitled += documentId to title
            }
            override fun setAudioSource(documentId: String, source: AudioSource) {
                sources += documentId to source
            }
        }
        val voice = object : VoiceAvailability {
            override val state = MutableStateFlow<VoiceState>(VoiceState.Installed)
            override fun retry() = Unit
        }
        removal = RemovalController(library, playback, settings, backgroundScope)
        val model = LibraryViewModel(
            library, playback, imports ?: ImportQueue(library, backgroundScope), removal, settings, voice,
            navigation, FakeAudiobooks, incoming, notices, exports, uncounted, dispatcher, now = { 0L },
        )
        backgroundScope.launch { model.uiState.collect(seen::add) }
        advanceUntilIdle()
        return model
    }

    // ---- The book in the small player ---------------------------------------------------------------------------

    private fun played(id: String, status: PlaybackStatus = PlaybackStatus.Playing, sentenceId: Int = 49) = PlaybackState(documentId = id, currentSentenceId = sentenceId, status = status, wasPlayed = true)

    private fun LibraryViewModel.rows() = uiState.value.recent.map { it.documentId }

    private fun LibraryViewModel.marked() = uiState.value.recent.filter { it.inPlayer != null }.map { it.documentId to it.inPlayer }

    /** What the screen could have drawn from now on. */
    private fun TestScope.seen(model: LibraryViewModel) = mutableListOf<LibraryUiState>().also { seen -> backgroundScope.launch { model.uiState.collect(seen::add) } }

    @Test
    fun `the book in the small player is the first row, and there is no card`() = runTest(dispatcher) {
        library.lastSentenceId = 3
        library.others = listOf("b", "c", "d").map(::invented)
        val model = viewModel()
        assertEquals(BOOK to listOf("b", "c", "d"), model.uiState.value.continueCard?.documentId to model.rows())

        player.value = played("c")
        advanceUntilIdle()
        assertNull(model.uiState.value.continueCard)
        assertEquals(listOf("c", BOOK, "b", "d"), model.rows())
        assertEquals(listOf("c" to InPlayer.Sounds), model.marked())
        assertEquals("where the reading is now", BookProgress.Started(50), model.uiState.value.recent.first().progress)

        player.value = played("b")
        advanceUntilIdle()
        assertEquals("another one took over", listOf("b", BOOK, "c", "d"), model.rows())

        player.value = PlaybackState()
        advanceUntilIdle()
        assertEquals("the small player is gone", BOOK to listOf("b", "c", "d"), model.uiState.value.continueCard?.documentId to model.rows())
        assertEquals(emptyList<Any>(), model.marked())
    }

    @Test
    fun `its bars move only while the voice is heard`() = runTest(dispatcher) {
        val model = viewModel()
        val silent = listOf(PlaybackStatus.Paused, PlaybackStatus.Preparing, PlaybackStatus.CatchingUp, PlaybackStatus.Finished, PlaybackStatus.VoiceMissing, PlaybackStatus.VoiceFailed).map { played(BOOK, it) } +
            listOf(played(BOOK).copy(isInterrupted = true), played(BOOK, PlaybackStatus.Paused).copy(isWaiting = true), played(BOOK).copy(audiobookMissing = true))
        for (state in silent) {
            player.value = state
            advanceUntilIdle()
            assertEquals("$state", listOf(BOOK to InPlayer.Silent), model.marked())
        }
        player.value = played(BOOK)
        advanceUntilIdle()
        assertEquals(listOf(BOOK to InPlayer.Sounds), model.marked())
    }

    @Test
    fun `a book that was only opened changes nothing`() = runTest(dispatcher) {
        library.lastSentenceId = 3
        library.others = listOf("b", "c").map(::invented)
        val model = viewModel()
        val before = model.uiState.value
        player.value = played("c", PlaybackStatus.Paused).copy(wasPlayed = false)
        advanceUntilIdle()
        assertEquals(before, model.uiState.value)
    }

    @Test
    fun `it is the first row also when it isn't among the loaded ones, and no book is there twice`() = runTest(dispatcher) {
        library.others = List(44) { invented("book-${it + 2}") }
        val model = viewModel()
        assertEquals(20, model.rows().size)
        player.value = played("book-30")
        advanceUntilIdle()
        assertEquals("book-30", model.rows().first())
        assertEquals(21, model.rows().size)

        model.loadMore()
        advanceUntilIdle()
        model.loadMore()
        advanceUntilIdle()
        assertEquals(listOf("book-30") + library.all().map { it.id }.filter { it != "book-30" }, model.rows())

        val seen = seen(model)
        library.others = library.others.map { it.copy(title = "Anew ${it.id}") }
        model.reload()
        advanceUntilIdle()
        assertEquals("book-30", model.rows().first())
        assertEquals("Anew book-30", model.uiState.value.recent.first().title)
        assertTrue("never without it meanwhile", seen.all { it.recent.firstOrNull()?.documentId == "book-30" && it.continueCard == null })
    }

    @Test
    fun `the reading goes on while the list is read - what is seen stays until it is there`() = runTest(dispatcher) {
        library.others = listOf(invented("b"))
        library.listing = CompletableDeferred()
        val model = viewModel()
        player.value = played("b")
        advanceUntilIdle()
        assertEquals(true to emptyList<String>(), model.uiState.value.loading to model.rows())
        library.listing!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("b", BOOK), model.rows())

        library.listing = CompletableDeferred()
        model.reload()
        player.value = played("b", sentenceId = 50)
        advanceUntilIdle()
        assertEquals(listOf("b", BOOK), model.rows())
        library.listing!!.completeExceptionally(LectriceError(ErrorName.StorageFailed))
        player.value = played("b", sentenceId = 51)
        advanceUntilIdle()
        assertEquals("the list couldn't be read, and that stays said", true to listOf("b", BOOK), model.uiState.value.listFailed to model.rows())
    }

    /** The restart of the app brings it back while the list is loaded. */
    @Test
    fun `it is there from the first list on`() = runTest(dispatcher) {
        library.lastSentenceId = 3
        library.others = List(30) { invented("book-${it + 2}") }
        player.value = played("book-30", PlaybackStatus.Paused)
        val seen = mutableListOf<LibraryUiState>()
        viewModel(seen)
        assertTrue(seen.all { it.continueCard == null })
        assertEquals(listOf("book-30"), seen.filter { !it.loading }.map { it.recent.firstOrNull()?.documentId }.distinct())
    }

    @Test
    fun `there is no card for a moment while the restart still brings it back, and one if it doesn't come`() = runTest(dispatcher) {
        library.lastSentenceId = 3
        library.others = listOf(invented("b"))
        for (comes in listOf(true, false)) {
            player.value = PlaybackState(onItsWay = OnItsWay("b", plays = false, isBroughtBack = true))
            val model = viewModel()
            assertEquals(null to listOf(BOOK, "b"), model.uiState.value.continueCard to model.rows())
            player.value = if (comes) played("b", PlaybackStatus.Paused) else PlaybackState()
            advanceUntilIdle()
            assertEquals(if (comes) null to listOf("b", BOOK) else BOOK to listOf("b"), model.uiState.value.continueCard?.documentId to model.rows())
        }
    }

    @Test
    fun `it can be renamed and removed from there, too`() = runTest(dispatcher) {
        library.others = List(30) { invented("book-${it + 2}") }
        player.value = played("book-30", PlaybackStatus.Paused)
        val model = viewModel()
        model.openBookSheet("book-30")
        assertEquals("Invented book-30", model.uiState.value.bookSheet?.title)
        model.askRename("book-30")
        model.rename("Paper Boats")
        advanceUntilIdle()
        assertEquals("Paper Boats", model.uiState.value.recent.first().title)

        model.askRemove("book-30")
        advanceUntilIdle()
        assertEquals("Paper Boats", model.uiState.value.removeConfirm?.title)
    }

    @Test
    fun `its export page is opened from there, too, and the sheet doesn't wait for whoever comes back`() = runTest(dispatcher) {
        library.others = List(30) { invented("book-${it + 2}") }
        player.value = played("book-30", PlaybackStatus.Paused)
        val model = viewModel()
        model.openBookSheet("book-30")
        model.exportBook("book-30")
        assertEquals(listOf("book-30") to null, navigation.exported to model.uiState.value.bookSheet)
    }

    @Test
    fun `it is removed - it goes at once and for good, and Undo brings the book without its voice`() = runTest(dispatcher) {
        library.lastSentenceId = 3
        library.others = listOf(invented("b").copy(lastSentenceId = 5))
        player.value = played(BOOK)
        val model = viewModel()
        val seen = seen(model)
        library.removal = CompletableDeferred()
        model.askRemove(BOOK)
        advanceUntilIdle()
        model.confirmRemove(deleteExports = false)
        advanceUntilIdle()
        assertEquals("b" to emptyList<String>(), model.uiState.value.continueCard?.documentId to model.rows())
        library.removal!!.complete(Unit)
        advanceUntilIdle()
        assertEquals("b" to emptyList<String>(), model.uiState.value.continueCard?.documentId to model.rows())
        val gone = seen.dropWhile { it.recent.any { row -> row.documentId == BOOK } }
        assertTrue(gone.isNotEmpty() && gone.none { it.continueCard?.documentId == BOOK || it.recent.any { row -> row.documentId == BOOK } })

        model.undoRemove()
        advanceUntilIdle()
        assertEquals(BOOK to listOf("b"), model.uiState.value.continueCard?.documentId to model.rows())
        assertEquals(PlaybackState(), player.value)
    }

    @Test
    fun `a book that is removed on another page isn't in the list, also when that was read before`() = runTest(dispatcher) {
        library.others = listOf(invented("b"), invented("c"))
        val model = viewModel()
        assertEquals(listOf(BOOK, "b", "c"), model.rows())
        removal.remove("b", "B", deleteExports = false)
        advanceUntilIdle()
        assertEquals(listOf(BOOK, "c"), model.rows())

        library.listing = CompletableDeferred()
        model.reload()
        advanceUntilIdle()
        removal.remove("c", "C", deleteExports = false)
        library.listing!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(BOOK), model.rows())
    }

    @Test
    fun `a removal that fails leaves the book in the list`() = runTest(dispatcher) {
        library.lastSentenceId = 3
        val model = viewModel()
        library.removal = CompletableDeferred<Unit>().apply { completeExceptionally(LectriceError(ErrorName.StorageFailed)) }
        model.askRemove(BOOK)
        advanceUntilIdle()
        model.confirmRemove(deleteExports = false)
        advanceUntilIdle()
        assertEquals(LibrarySnackbar.Error(ErrorName.StorageFailed) to BOOK, model.uiState.value.snackbar to model.uiState.value.continueCard?.documentId)
    }

    @Test
    fun `the question knows whose voice a removal stops, also when that changes while it is open`() = runTest(dispatcher) {
        library.others = listOf(invented("b"))
        val model = viewModel()
        model.askRemove(BOOK)
        advanceUntilIdle()
        val cases = listOf(
            played(BOOK) to BOOK,
            played(BOOK, PlaybackStatus.Preparing) to BOOK,
            played(BOOK).copy(isInterrupted = true) to BOOK,
            played(BOOK, PlaybackStatus.Paused) to null,
            played(BOOK, PlaybackStatus.Paused).copy(isWaiting = true) to BOOK,
            played(BOOK, PlaybackStatus.Finished) to null,
            played(BOOK, PlaybackStatus.VoiceFailed) to null,
            // What waits for "Go back" is silent, and the voice is the other book's.
            played("b") to "b",
            PlaybackState() to null,
        )
        for ((state, listenedTo) in cases) {
            player.value = state
            advanceUntilIdle()
            assertEquals("$state", listenedTo, model.uiState.value.listenedToId)
        }
        assertEquals(BOOK, model.uiState.value.removeConfirm?.documentId)
    }

    @Test
    fun `what is pressed here is only told, whatever is heard`() = runTest(dispatcher) {
        val model = viewModel()
        for (state in listOf(PlaybackState(), played(BOOK), played(BOOK, PlaybackStatus.Paused).copy(wasPlayed = false), played("b"))) {
            player.value = state
            navigation.opened.clear()
            navigation.listenedTo.clear()
            sources.clear()
            model.openBook(BOOK)
            assertEquals("$state", listOf(BOOK) to emptyList<String>(), navigation.opened to navigation.listenedTo)
            model.listenTo(BOOK)
            assertEquals("$state", listOf(BOOK), navigation.listenedTo)
            assertEquals(emptyList<Any>(), sources)
            model.listenToLinked(BOOK)
            assertEquals("$state: from its audiobook", listOf(BOOK to AudioSource.Audiobook), sources)
            assertEquals("$state", listOf(BOOK, BOOK), navigation.listenedTo)
        }
    }

    // ---- Where the books stand, and how long is left -----------------------------------------------------------

    private fun LibraryViewModel.row(id: String) = uiState.value.recent.first { it.documentId == id }

    /** What a row says of its book: where it stands, and how long is left. */
    private fun LibraryViewModel.said(id: String) = row(id).let { it.progress to it.time?.shown }

    private fun started(percent: Int) = BookProgress.Started(percent)

    @Test
    fun `a row says where its book stands and how long is left`() = runTest(dispatcher) {
        library.lastSentenceId = 3
        library.others = listOf(
            invented("new").copy(reading = reading(6 * HOUR)),
            invented("begun").copy(lastSentenceId = 33, reading = reading(3 * HOUR + 53 * MINUTE)),
            invented("nearly").copy(lastSentenceId = 98, reading = reading(20)),
            invented("read").copy(lastSentenceId = 97, reading = reading(9, isFinished = true)),
            invented("older").copy(lastSentenceId = 33),
            invented("older-read").copy(lastSentenceId = 99),
        )
        val model = viewModel()
        assertEquals(BookProgress.New to "about 6 h", model.said("new"))
        assertEquals(started(34) to "3 h 55 min left", model.said("begun"))
        assertEquals(started(99) to "under a minute left", model.said("nearly"))
        assertEquals("only what isn't read comes after it", BookProgress.Finished to null, model.said("read"))
        assertEquals("nobody has counted it", started(34) to null, model.said("older"))
        assertEquals(BookProgress.Finished to null, model.said("older-read"))
        assertEquals("1 page" to "opened just now", model.row("begun").run { pages to opened })
    }

    @Test
    fun `the times go by the speed, the pauses and what is read aloud, at once`() = runTest(dispatcher) {
        library.lastSentenceId = 3
        library.others = listOf(invented("b").copy(lastSentenceId = 33, reading = reading(4 * HOUR, skipped = 2 * HOUR, footnotes = HOUR, paragraphBreaks = 3_600)))
        val model = viewModel()
        val changes = listOf<Pair<(AppSettings) -> AppSettings, String>>(
            { it: AppSettings -> it } to "4 h 35 min left",
            { it: AppSettings -> it.copy(speed = PlaybackSpeed.fromPercent(200)) } to "2 h 15 min left",
            { it: AppSettings -> it.copy(speed = PlaybackSpeed.X1, pauses = PauseStyle.Short) } to "3 h 55 min left",
            { it: AppSettings -> it.copy(readAloud = ReadAloud(footnotes = true)) } to "4 h 50 min left",
            { it: AppSettings -> it.copy(readAloud = ReadAloud(skippedBlocks = true)) } to "5 h 50 min left",
        )
        for ((change, time) in changes) {
            settings.update(change)
            runCurrent()
            assertEquals(started(34) to time, model.said("b"))
        }
    }

    @Test
    fun `books that nobody has counted are asked for while their rows are seen, one after the other`() = runTest(dispatcher) {
        library.others = listOf("b", "c", "d", "e").map(::invented)
        library.counted = listOf("b", "c", "d", "e").associateWith { reading(2 * HOUR) }
        val model = viewModel()
        assertEquals("nothing is seen yet", emptyList<String>(), library.overviews)

        library.counting = CompletableDeferred()
        model.rowsSeen(setOf("header", "b", "c"))
        advanceUntilIdle()
        assertEquals(listOf("b"), library.overviews)
        assertEquals("the list doesn't wait for it", listOf(BOOK, "b", "c", "d", "e"), model.rows())
        model.rowsSeen(setOf("d", "e"))
        library.counting!!.complete(Unit)
        advanceUntilIdle()
        assertEquals("what has left the screen meanwhile isn't asked for", listOf("b", "d", "e"), library.overviews)
        assertEquals(listOf("about 2 h", null, "about 2 h", "about 2 h"), listOf("b", "c", "d", "e").map { model.said(it).second })

        model.rowsSeen(emptySet())
        advanceUntilIdle()
        model.rowsSeen(setOf("b", "c"))
        advanceUntilIdle()
        assertEquals("back again", listOf("b", "d", "e", "c"), library.overviews)
    }

    @Test
    fun `a book that can't be counted has no time, and is asked for once as long as the app runs`() = runTest(dispatcher) {
        library.others = listOf("b", "gone").map(::invented)
        library.overviewFails = setOf("gone")
        repeat(2) {
            val model = viewModel()
            model.rowsSeen(setOf("b", "gone"))
            advanceUntilIdle()
            model.reload()
            advanceUntilIdle()
            assertEquals(BookProgress.New to null, model.said("b"))
            assertEquals(BookProgress.New to null, model.said("gone"))
        }
        assertEquals(listOf("b", "gone"), library.overviews)
    }

    @Test
    fun `no other book is read while the voice needs the phone`() = runTest(dispatcher) {
        library.others = listOf(invented("b"))
        library.document = tenSentences()
        player.value = played(BOOK).copy(readyAheadMs = 5_000)
        val model = viewModel()
        model.rowsSeen(setOf(BOOK, "b"))
        advanceUntilIdle()
        assertFalse("b" in library.overviews)
        player.value = played(BOOK).copy(readyAheadMs = 90_000)
        advanceUntilIdle()
        assertTrue("b" in library.overviews)
    }

    /** Each of its ten sentences takes a minute. */
    @Test
    fun `the heard book's row goes with the voice, up to the end and from the start again`() = runTest(dispatcher) {
        library.sentenceCount = 10
        library.lastSentenceId = 1
        library.reading = reading(9 * MINUTE)
        library.document = tenSentences()
        player.value = played(BOOK, sentenceId = 1)
        val model = viewModel()
        model.rowsSeen(setOf(BOOK))
        advanceUntilIdle()
        assertEquals(started(20) to "9 min left", model.said(BOOK))

        player.value = played(BOOK, sentenceId = 5)
        advanceUntilIdle()
        assertEquals(started(60) to "5 min left", model.said(BOOK))
        settings.update { it.copy(speed = PlaybackSpeed.fromPercent(200)) }
        advanceUntilIdle()
        assertEquals("3 min left", model.said(BOOK).second)
        settings.update { it.copy(speed = PlaybackSpeed.X1) }

        player.value = played(BOOK, sentenceId = 9)
        advanceUntilIdle()
        assertEquals("its last sentence is still heard", started(100) to "under a minute left", model.said(BOOK))
        player.value = played(BOOK, PlaybackStatus.Finished, sentenceId = 9)
        advanceUntilIdle()
        assertEquals(BookProgress.Finished to null, model.said(BOOK))
        player.value = played(BOOK, PlaybackStatus.CatchingUp, sentenceId = 9)
        advanceUntilIdle()
        assertEquals("its bars stand still, and it goes on by itself", started(100) to InPlayer.Silent, model.row(BOOK).run { progress to inPlayer })
        player.value = played(BOOK, PlaybackStatus.Finished, sentenceId = 9)
        advanceUntilIdle()
        assertEquals("the last sentence couldn't be read", BookProgress.Finished to InPlayer.Silent, model.row(BOOK).run { progress to inPlayer })
        player.value = played(BOOK, sentenceId = 0)
        advanceUntilIdle()
        assertEquals("begun again", started(10) to "10 min left", model.said(BOOK))
        player.value = played(BOOK, PlaybackStatus.Paused, sentenceId = 9)
        advanceUntilIdle()
        assertEquals("paused there it is finished, as the core says", BookProgress.Finished to null, model.said(BOOK))
        assertEquals("its text was read once", 1, library.opened)

        library.lastSentenceId = 9
        library.reading = reading(MINUTE, isFinished = true)
        model.reload()
        player.value = PlaybackState()
        advanceUntilIdle()
        assertEquals("the card says the same", BookProgress.Finished to null, model.uiState.value.continueCard!!.let { it.progress to it.timeLeft })
        assertEquals(1, library.opened)
    }

    /** Made with other pauses, or by another voice: each sentence takes a minute and a half in it. */
    @Test
    fun `the row of a book that is heard from its audiobook goes by the file, with its text or without`() = runTest(dispatcher) {
        library.sentenceCount = 10
        library.document = tenSentences()
        val file = FileTimes(AudiobookTimeline(AudiobookMode.Sentences, 100, 900_000, List(10) { TimedSentence(it, it * 90_000L, (it + 1) * 90_000L) }))
        player.value = played(BOOK, PlaybackStatus.Preparing, sentenceId = 5).copy(source = AudioSource.Audiobook, fileTimes = file)
        val model = viewModel()
        model.rowsSeen(setOf(BOOK))
        advanceUntilIdle()
        assertEquals("without its text", "8 min left" to 0, model.said(BOOK).second to library.opened)

        player.value = player.value.copy(status = PlaybackStatus.Playing)
        advanceUntilIdle()
        assertEquals("8 min left" to 1, model.said(BOOK).second to library.opened)
        settings.update { it.copy(speed = PlaybackSpeed.fromPercent(200)) }
        advanceUntilIdle()
        assertEquals("4 min left", model.said(BOOK).second)
    }

    @Test
    fun `until the heard book's text is there, a time is only said of the place that was counted`() = runTest(dispatcher) {
        library.sentenceCount = 10
        library.lastSentenceId = 4
        library.reading = reading(6 * MINUTE)
        library.document = tenSentences()
        player.value = played(BOOK, PlaybackStatus.Preparing, sentenceId = 4)
        val model = viewModel()
        model.rowsSeen(setOf(BOOK))
        advanceUntilIdle()
        assertEquals("the voice comes first", started(50) to "6 min left", model.said(BOOK))
        assertEquals(0, library.opened)
        player.value = played(BOOK, PlaybackStatus.CatchingUp, sentenceId = 6)
        advanceUntilIdle()
        assertEquals(started(70) to null, model.said(BOOK))

        model.rowsSeen(emptySet())
        player.value = played(BOOK, sentenceId = 6)
        advanceUntilIdle()
        assertEquals("nobody sees it", 0, library.opened)
        model.rowsSeen(setOf(BOOK))
        advanceUntilIdle()
        assertEquals(started(70) to "4 min left", model.said(BOOK))
    }

    @Test
    fun `a book that is brought back at its end is finished, also without its text`() = runTest(dispatcher) {
        library.sentenceCount = 12
        library.lastSentenceId = 9
        library.reading = reading(MINUTE, isFinished = true)
        player.value = played(BOOK, PlaybackStatus.Paused, sentenceId = 9)
        val model = viewModel()
        assertEquals(BookProgress.Finished to null, model.said(BOOK))
        player.value = played(BOOK, sentenceId = 9)
        advanceUntilIdle()
        assertEquals("Play was pressed", started(83) to "under a minute left", model.said(BOOK))
    }

    @Test
    fun `a heard book whose text can't be read isn't asked for again and again while it goes on`() = runTest(dispatcher) {
        library.others = List(30) { invented("book-${it + 2}") }
        library.movesOn = true
        player.value = played("book-30")
        val model = viewModel()
        model.rowsSeen(setOf("book-30"))
        advanceUntilIdle()
        assertEquals("book-30", model.rows().first())
        assertEquals("for the row, and for the text", listOf("book-30", "book-30") to 1, library.overviews to library.opened)
    }

    /** The core only knows which settings lead to a place, not those of now. */
    @Test
    fun `a row near the end of its book goes by the last sentence that is read now`() = runTest(dispatcher) {
        library.lastSentenceId = 3
        library.others = listOf(
            invented("notes-to-come").copy(lastSentenceId = 89, reading = reading(9, isFinished = true, footnotes = 60)),
            invented("in-old-notes").copy(lastSentenceId = 95, reading = reading(0, footnotes = 20)),
            invented("begun").copy(lastSentenceId = 33, reading = reading(HOUR, paragraphBreaks = 60)),
            invented("unknown").copy(lastSentenceId = 89, reading = reading(9, isFinished = true)),
        )
        library.lastRead = mapOf("notes-to-come" to { if (it.footnotes) 99 else 89 }, "in-old-notes" to { if (it.footnotes) 99 else 89 })
        val model = viewModel()
        model.rowsSeen(library.others.map { it.id }.toSet())
        advanceUntilIdle()
        assertEquals("without footnotes", listOf(BookProgress.Finished, BookProgress.Finished), listOf("notes-to-come", "in-old-notes").map { model.said(it).first })
        assertEquals("the core's word stays", BookProgress.Finished, model.said("unknown").first)

        settings.update { it.copy(readAloud = ReadAloud(footnotes = true)) }
        advanceUntilIdle()
        assertEquals(started(90) to "2 min left", model.said("notes-to-come"))
        assertEquals(started(96), model.said("in-old-notes").first)
        model.reload()
        advanceUntilIdle()
        assertEquals("each once for a setting, and none in the middle of its book", listOf("notes-to-come", "in-old-notes", "unknown").let { it + it }, library.ordersRead)
    }

    @Test
    fun `the card's book isn't finished while notes are still to come, and Play goes on there`() = runTest(dispatcher) {
        library.sentenceCount = 10
        library.lastSentenceId = 7
        library.reading = reading(MINUTE, isFinished = true)
        library.document = tenSentences()
        val card = viewModel().uiState.value.continueCard!!
        assertEquals(started(80) to "3 min left", card.progress to card.timeLeft)
        assertTrue(card.playLabel is CardPlayLabel.FromPage)
    }

    /** As with code read aloud, and a listing at the end of the book. */
    @Test
    fun `the card's book is finished when nothing that is read comes after its place`() = runTest(dispatcher) {
        library.sentenceCount = 20
        library.lastSentenceId = 9
        library.reading = reading(MINUTE)
        library.document = tenSentences()
        val card = viewModel().uiState.value.continueCard!!
        assertEquals(BookProgress.Finished to null, card.progress to card.timeLeft)
        assertEquals(CardPlayLabel.Again("Copper Lamps"), card.playLabel)
    }

    @Test
    fun `the card's place and time come from its text, which is read once, and again when it is another one`() = runTest(dispatcher) {
        library.sentenceCount = 10
        library.lastSentenceId = 4
        library.reading = reading(6 * MINUTE + 50)
        library.document = tenSentences()
        val seen = mutableListOf<LibraryUiState>()
        val model = viewModel(seen)
        fun said() = model.uiState.value.continueCard!!.let { it.progress to it.timeLeft }
        assertEquals(started(50) to "6 min left", said())
        assertEquals("not another time first", listOf(null, "6 min left"), seen.mapNotNull { it.continueCard }.map { it.timeLeft }.distinct())
        assertEquals("p. 1", model.uiState.value.continueCard!!.location?.single()?.text)

        library.lastSentenceId = 7
        model.reload()
        advanceUntilIdle()
        assertEquals(started(80) to "3 min left", said())
        assertEquals(1, library.opened)

        settings.update { it.copy(readAloud = ReadAloud(footnotes = true)) }
        advanceUntilIdle()
        assertEquals("with the footnote at the end", started(80) to "4 min left", said())
        assertEquals("only the order was asked for", 1, library.opened)

        library.sentenceCount = 11
        model.reload()
        advanceUntilIdle()
        assertEquals("cleaned anew", 2, library.opened)
    }

    @Test
    fun `a card whose text doesn't come says what the core has counted`() = runTest(dispatcher) {
        library.lastSentenceId = 33
        library.isOutdated = true
        library.counted = mapOf(BOOK to reading(3 * HOUR + 53 * MINUTE))
        val model = viewModel()
        assertEquals(started(34) to "3 h 53 min left", model.uiState.value.continueCard!!.let { it.progress to it.timeLeft })
        assertEquals("once", listOf(BOOK), library.overviews)
        assertEquals(0, library.opened)
    }

    // ---- Removing -----------------------------------------------------------------------------------------------

    @Test
    fun `the question before a removal names the finished exports still in Lectrice`() = runTest(dispatcher) {
        exports.exports.value = listOf(
            export("in-lectrice", BOOK, ExportStatus.Done),
            export("in-audiobooks", BOOK, ExportStatus.Done, sharedUri = "content://media/1"),
            export("running", BOOK, ExportStatus.Paused),
            export("other", "other-book", ExportStatus.Done),
        )
        val model = viewModel()

        model.askRemove(BOOK)
        advanceUntilIdle()

        val confirm = model.uiState.value.removeConfirm!!
        assertEquals(1 to EXPORT_BYTES, confirm.exportCount to confirm.exportBytes)
        assertTrue(confirm.hasRunningExport)
        assertEquals(30L, confirm.freesBytes)
    }

    @Test
    fun `a new name reaches the list, the player and the exports`() = runTest(dispatcher) {
        val model = viewModel()
        model.openBookSheet(BOOK)
        model.askRename(BOOK)
        assertEquals(null to RenameBook(BOOK, "Copper Lamps", pdfName = null), model.uiState.value.bookSheet to model.uiState.value.rename)

        val refreshed = exports.refreshed
        model.rename("  Lamps of   Copper ")
        advanceUntilIdle()
        assertNull(model.uiState.value.rename)
        assertEquals("Lamps of Copper", model.uiState.value.recent.single().title)
        assertEquals("LO", model.uiState.value.recent.single().initials)
        assertEquals(listOf(BOOK to "Lamps of Copper"), retitled)
        assertEquals(refreshed + 1, exports.refreshed)

        model.askRename(BOOK)
        assertEquals("the PDF's name is offered now", "Copper Lamps", model.uiState.value.rename?.pdfName)
        model.usePdfName()
        advanceUntilIdle()
        assertEquals("Copper Lamps", model.uiState.value.recent.single().title)
        assertEquals(listOf("Lamps of Copper", null), library.names)
    }

    @Test
    fun `the same name asks for nothing, and a refused one keeps the question open`() = runTest(dispatcher) {
        val model = viewModel()
        model.askRename(BOOK)
        model.rename("Copper Lamps")
        assertNull(model.uiState.value.rename)

        library.renameFails = ErrorName.RequestInvalid
        model.askRename(BOOK)
        model.rename("\u200B")
        advanceUntilIdle()
        assertEquals(ErrorName.RequestInvalid to false, model.uiState.value.rename?.let { it.problem to it.isSaving })
        assertEquals(emptyList<Any>(), retitled)
    }

    @Test
    fun `a book without exports gets no checkbox`() = runTest(dispatcher) {
        val model = viewModel()

        model.askRemove(BOOK)
        advanceUntilIdle()

        assertEquals(0, model.uiState.value.removeConfirm!!.exportCount)
    }

    @Test
    fun `an outdated book is not cleaned again just to fill its card`() = runTest(dispatcher) {
        library.lastSentenceId = 3
        library.isOutdated = true

        val model = viewModel()

        assertEquals(BOOK, model.uiState.value.continueCard!!.documentId)
        assertEquals(0, library.opened)
    }

    @Test
    fun `books that can't be listed are named with the PDF to add, until they are repaired`() = runTest(dispatcher) {
        library.damaged = listOf(DamagedBook("d1", "The Ferry", "ferry.pdf"))
        val model = viewModel()
        assertEquals(DamagedLine(1, "The Ferry", listOf("ferry.pdf")), model.uiState.value.damaged)

        library.damaged = List(5) { DamagedBook("d$it", "Book $it", "$it.pdf".takeIf { _ -> it > 0 }) }
        model.reload()
        advanceUntilIdle()
        assertEquals(DamagedLine(5, null, listOf("1.pdf", "2.pdf", "3.pdf")), model.uiState.value.damaged)

        library.damaged = emptyList()
        model.reload()
        advanceUntilIdle()
        assertNull(model.uiState.value.damaged)
    }

    @Test
    fun `a book with damaged data that couldn't be opened says how to repair it`() = runTest(dispatcher) {
        val model = viewModel()
        notices.post(LibraryNotice.BookDamaged)
        advanceUntilIdle()
        assertEquals(LibrarySnackbar.BookDamaged to null, model.uiState.value.snackbar to notices.notice.value)
    }

    @Test
    fun `the card reads the book's place again once it moved on, not on every reload`() = runTest(dispatcher) {
        library.lastSentenceId = 3
        val model = viewModel()
        model.reload()
        advanceUntilIdle()
        assertEquals(1, library.opened)

        library.lastSentenceId = 90
        model.reload()
        advanceUntilIdle()

        assertEquals(2, library.opened)
    }

    @Test
    fun `a new speed and other pauses change the time left on the card`() = runTest(dispatcher) {
        library.lastSentenceId = 0
        library.document = longDocument()
        val model = viewModel()
        assertEquals("10 min left", model.uiState.value.continueCard!!.timeLeft)

        settings.update { it.copy(speed = PlaybackSpeed.fromPercent(125)) }
        advanceUntilIdle()

        assertEquals("8 min left", model.uiState.value.continueCard!!.timeLeft)

        settings.update { it.copy(pauses = PauseStyle.Long) }
        advanceUntilIdle()

        assertEquals("the commas are longer, too", "9 min left", model.uiState.value.continueCard!!.timeLeft)
    }

    @Test
    fun `a shared file is imported under the name its question showed`() = runTest(dispatcher) {
        val model = viewModel()
        incoming.offer("content://sender/7", IncomingKind.Pdf, "Copper lamps.pdf")
        advanceUntilIdle()

        model.acceptIncoming(model.uiState.value.incomingConfirm!!.key)
        runCurrent()

        assertEquals(PdfSource("content://sender/7", "Copper lamps.pdf", fromAnotherApp = true), library.described.first())
    }

    @Test
    fun `an added book is in the list at once, and the library opens nothing by itself`() = runTest(dispatcher) {
        library.importEnds = CompletableDeferred()
        val model = viewModel()
        model.pickedPdf("content://files/1")
        runCurrent()
        val lists = library.listed

        library.importEnds!!.complete(ImportResult(DocumentSummary(BOOK, "Paper boats", "boats.pdf", 1, 1, 0, 0, null), alreadyInLibrary = false))
        runCurrent()
        assertEquals(lists + 1, library.listed)
        assertEquals(emptyList<String>() to null, navigation.opened to model.uiState.value.snackbar)
    }

    @Test
    fun `why a file couldn't be added while the library wasn't there is said when it is`() = runTest(dispatcher) {
        val older = ImportQueue(library, backgroundScope).also { imports = it }
        older.enqueue(PdfSource("content://files/1"))
        runCurrent()

        assertEquals(listOf(ErrorName.FileUnreadable), viewModel().uiState.value.importErrors.map { it.name })
        val later = viewModel()
        later.dismissImportErrors()
        runCurrent()
        assertTrue(later.uiState.value.importErrors.isEmpty())
        assertTrue("said once", viewModel().uiState.value.importErrors.isEmpty())
    }

    @Test
    fun `a cancelled import takes its row away, shows no error and reads the list again`() = runTest(dispatcher) {
        library.importEnds = CompletableDeferred()
        val model = viewModel()
        model.pickedPdf("content://files/1")
        runCurrent()
        val lists = library.listed

        model.cancelImport(model.uiState.value.imports.single().key)
        runCurrent()

        val state = model.uiState.value
        assertTrue(state.imports.isEmpty() && state.importErrors.isEmpty() && state.snackbar == null)
        assertEquals(lists + 1, library.listed)
    }

    @Test
    fun `an import error that was seen goes when another file is handed over`() = runTest(dispatcher) {
        val nextStep = mapOf<String, (LibraryViewModel) -> Unit>(
            "another app sends a file" to { incoming.offer("content://sender/8", IncomingKind.Pdf, "Paper boats.pdf") },
            "another file is picked" to { it.pickedPdf("content://files/2") },
            "an audiobook is picked" to { it.pickedAudiobook("content://files/3") },
        )
        for ((name, step) in nextStep) {
            library.importEnds = null
            val model = viewModel()
            model.pickedPdf("content://files/1")
            runCurrent()
            assertEquals(ErrorName.FileUnreadable, model.uiState.value.importErrors.lastOrNull()?.name)
            model.messageSeen()

            library.importEnds = CompletableDeferred()
            step(model)
            runCurrent()

            assertEquals(name, emptyList<ImportError>(), model.uiState.value.importErrors)
        }
    }

    @Test
    fun `files opened one after the other each keep their error, also when a good one is added`() = runTest(dispatcher) {
        library.importEnds = CompletableDeferred()
        val model = viewModel()
        (1..3).forEach { model.pickedPdf("content://files/$it") }
        runCurrent()
        for (name in listOf(ErrorName.PdfTooComplex, ErrorName.PdfEncrypted)) {
            val ends = library.importEnds!!
            library.importEnds = CompletableDeferred()
            ends.completeExceptionally(LectriceError(name))
            runCurrent()
        }
        assertEquals(listOf(ErrorName.PdfTooComplex, ErrorName.PdfEncrypted), model.uiState.value.importErrors.map { it.name })
        model.messageSeen()

        library.importEnds!!.complete(ImportResult(DocumentSummary(BOOK, "Paper boats", "boats.pdf", 1, 1, 0, 0, null), alreadyInLibrary = false))
        runCurrent()

        assertEquals("they wait in the library for an OK", 2, model.uiState.value.importErrors.size)
        model.dismissImportErrors()
        runCurrent()
        assertTrue(model.uiState.value.importErrors.isEmpty())
    }

    @Test
    fun `an import error nobody has seen yet stays when the next file arrives`() = runTest(dispatcher) {
        val model = viewModel()
        model.pickedPdf("content://files/1")
        runCurrent()

        library.importEnds = CompletableDeferred()
        incoming.offer("content://sender/8", IncomingKind.Pdf, "Paper boats.pdf")
        runCurrent()
        model.acceptIncoming(model.uiState.value.incomingConfirm!!.key)
        runCurrent()

        assertEquals(ErrorName.FileUnreadable, model.uiState.value.importErrors.lastOrNull()?.name)
    }

    @Test
    fun `a new import error is unseen again, also when an older one was seen`() = runTest(dispatcher) {
        val model = viewModel()
        model.pickedPdf("content://files/1")
        runCurrent()
        model.messageSeen()
        model.pickedPdf("content://files/2")
        runCurrent()

        incoming.offer("content://sender/8", IncomingKind.Pdf, "Paper boats.pdf")
        runCurrent()

        assertEquals(ErrorName.FileUnreadable, model.uiState.value.importErrors.lastOrNull()?.name)
    }

    @Test
    fun `the note about a missing book goes the same way once its PDF is sent from another app`() = runTest(dispatcher) {
        val model = viewModel()
        model.pickedAudiobook("content://files/3")
        runCurrent()
        assertEquals(AudiobookBookMissing, model.uiState.value.audiobookBookMissing)
        model.messageSeen()

        incoming.offer("content://sender/8", IncomingKind.Pdf, "Paper boats.pdf")
        runCurrent()

        assertNull(model.uiState.value.audiobookBookMissing)
    }

    @Test
    fun `a removal offers Undo only as long as the book can come back`() = runTest(dispatcher) {
        val model = viewModel()
        fun remove() {
            model.askRemove(BOOK)
            advanceUntilIdle()
            model.confirmRemove(deleteExports = false)
            runCurrent()
        }
        remove()
        assertEquals(LibrarySnackbar.Removed(listOf("Copper Lamps")), model.uiState.value.snackbar)
        model.undoRemove()
        advanceUntilIdle()
        assertEquals(listOf(BOOK) to null, library.restored to model.uiState.value.snackbar)
        assertEquals(0, library.purges)

        remove()
        // As when the app goes to the background: the snackbar's own time has not run out.
        removal.purgeNow()
        runCurrent()
        assertEquals(1 to null, library.purges to model.uiState.value.snackbar)
    }

    @Test
    fun `Undo names only the books that can come back, not one that was removed in Storage`() = runTest(dispatcher) {
        val model = viewModel()
        model.askRemove(BOOK)
        advanceUntilIdle()
        model.confirmRemove(deleteExports = false)
        runCurrent()
        removal.removeForGood("lamp", "The Lamp")
        runCurrent()
        assertEquals(LibrarySnackbar.Removed(listOf("Copper Lamps")), model.uiState.value.snackbar)
    }

    @Test
    fun `the library knows how many books of a backup wait for their PDF`() = runTest(dispatcher) {
        library.waiting = 3
        assertEquals(3, viewModel().uiState.value.waitingBooks)
    }

    @Test
    fun `one page is counted in the singular`() = runTest(dispatcher) {
        assertTrue(viewModel().uiState.value.recent.single().pages == "1 page")
    }
}

private const val BOOK = "book"
private const val EXPORT_BYTES = 8_000_000L

/** Every call fails: the fakes override only what the tests use. */
private inline fun <reified T : Any> unused(): T =
    T::class.java.cast(Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> error("not used: ${method.name}") })!!

private class FakeLibrary : LibraryRepository by unused() {
    var lastSentenceId: Int? = null
    var isOutdated = false
    var damaged = emptyList<DamagedBook>()
    var waiting = 0
    val restored = mutableListOf<String>()
    var purges = 0
    var opened = 0
    /** Without it, no book can be opened. */
    var document: Document? = null
    var listed = 0
    val names = mutableListOf<String?>()
    var renameFails: ErrorName? = null

    var sentenceCount = 100
    var reading: ReadingProgress? = null

    private fun book() = DocumentSummary(BOOK, "Copper Lamps", "lamps.pdf", 1, sentenceCount, 0, 0, lastSentenceId, pdfTitle = "Copper Lamps", reading = reading)
    override suspend fun rename(documentId: String, title: String?): DocumentSummary {
        renameFails?.let { throw LectriceError(it) }
        names += title
        if (title == null) newNames -= documentId else newNames[documentId] = title
        return all().first { it.id == documentId }
    }
    /** An import runs until it completes; without it, no picked file can be read. */
    var importEnds: CompletableDeferred<ImportResult>? = null
    val described = mutableListOf<PdfSource>()

    override suspend fun importPdf(source: PdfSource, info: PdfInfo): ImportResult = importEnds!!.await()

    /** After the first book. */
    var others = emptyList<DocumentSummary>()
    private val newNames = mutableMapOf<String, String>()
    private val removed = mutableSetOf<String>()

    /** A removal lasts until it completes. */
    var removal: CompletableDeferred<Unit>? = null

    /** Reading the list lasts until it completes. */
    var listing: CompletableDeferred<Unit>? = null

    /** What comes out when a book is counted that nobody has counted yet; it is kept. The others can't be counted. */
    var counted = emptyMap<String, ReadingProgress>()

    /** Counting a book lasts until it completes. */
    var counting: CompletableDeferred<Unit>? = null
    var overviewFails = emptySet<String>()

    /** Each time that somebody asks for a book its reading has gone on by a sentence. */
    var movesOn = false

    /** The books that were asked for. */
    val overviews = mutableListOf<String>()
    private val kept = mutableSetOf<String>()

    fun all() = (listOf(book()) + others).filter { it.id !in removed }.map { it.copy(title = newNames[it.id] ?: it.title, reading = it.reading ?: counted[it.id].takeIf { _ -> it.id in kept }) }

    override suspend fun listRecent(limit: Int, offset: Int): SummaryPage {
        listed++
        val page = SummaryPage(all().drop(offset).take(limit), all().size, limit, offset)
        listing?.await()
        return page
    }
    override suspend fun overview(documentId: String): DocumentOverview {
        overviews += documentId
        // Whoever asks without an end would never let a test end.
        if (overviews.size > 50) awaitCancellation()
        counting?.await()
        if (documentId in overviewFails) throw LectriceError(ErrorName.DocumentNotFound)
        kept += documentId
        val book = all().first { it.id == documentId }
        return DocumentOverview(if (movesOn) book.copy(lastSentenceId = overviews.size) else book, isOutdated)
    }
    override suspend fun listDamaged() = damaged
    override suspend fun countWaiting() = waiting
    override suspend fun removeDocument(documentId: String) {
        removal?.await()
        removed += documentId
    }
    override suspend fun restoreDocument(documentId: String): DocumentSummary {
        removed -= documentId
        return book().also { restored += documentId }
    }
    override suspend fun purgeRemoved(deleteExportsFor: List<String>) {
        purges++
    }
    override suspend fun getDocument(documentId: String, markOpened: Boolean): Document {
        opened++
        return document ?: throw LectriceError(ErrorName.DocumentNotFound)
    }
    /** The last sentence that is read of a book, by what is read aloud. */
    var lastRead = emptyMap<String, (ReadAloud) -> Int>()

    /** The books whose order was asked for without their text. */
    val ordersRead = mutableListOf<String>()

    override suspend fun playbackOrder(documentId: String, readAloud: ReadAloud): List<Int> {
        if (documentId != BOOK) {
            ordersRead += documentId
            return listOf(0, (lastRead[documentId] ?: throw LectriceError(ErrorName.StorageFailed))(readAloud))
        }
        return document!!.blocks.filter { it.kind != BlockKind.Footnote || readAloud.footnotes }.flatMap { block -> block.sentences.map { it.id } }
    }
    override suspend fun storageUsage() = StorageUsage(1, 20, 10, 0, 0, 0, 0, listOf(DocumentUsage(BOOK, 20, 10)))
    override suspend fun describe(source: PdfSource): PdfInfo {
        described += source
        if (importEnds != null) return PdfInfo("boats.pdf", 1)
        throw LectriceError(ErrorName.FileUnreadable)
    }
}

/** Every audiobook belongs to a book that isn't in the library. */
private object FakeAudiobooks : AudiobookRepository by unused() {
    override suspend fun import(uri: String, fromAnotherApp: Boolean): AudiobookImport = AudiobookImport.BookMissing
}

private fun invented(id: String) = DocumentSummary(id, "Invented $id", "$id.pdf", 1, 100, 0, 0, null)

private class FakeNavigation : LibraryNavigation by unused() {
    val opened = mutableListOf<String>()
    val listenedTo = mutableListOf<String>()
    val exported = mutableListOf<String>()

    override fun exportBook(documentId: String) {
        exported += documentId
    }

    override fun openBook(documentId: String) {
        opened += documentId
    }

    override fun listenTo(documentId: String) {
        listenedTo += documentId
    }
}

private class FakeSettings : SettingsStore by unused() {
    override val settings = MutableStateFlow(AppSettings())

    override fun update(change: (AppSettings) -> AppSettings) {
        settings.value = change(settings.value)
    }

    override fun forgetBook(documentId: String) = Unit
}

/** Ten minutes at 1×, or a moment less. */
private fun longDocument(): Document {
    val sentences = listOf(Sentence(0, "Lamps.", 1), Sentence(1, "x".repeat((598 * PauseStyle.DEFAULT.charsPerSecond).toInt()), 1))
    return Document(BOOK, "Copper Lamps", 1, 1, emptyList(), emptyList(), listOf(Block(0, BlockKind.Paragraph, null, 1, true, null, sentences, null)), 0)
}

private const val MINUTE = 60
private const val HOUR = 3_600

/** So many seconds at 1× with Natural pauses, but for the breaks. */
private fun reading(seconds: Int, isFinished: Boolean = false, skipped: Int = 0, footnotes: Int = 0, paragraphBreaks: Long = 0): ReadingProgress {
    fun length(seconds: Int) = ReadingLength((seconds * PauseStyle.DEFAULT.charsPerSecond).toLong())
    return ReadingProgress(isFinished, ReadingParts(length(seconds).copy(paragraphBreaks = paragraphBreaks), skipped = length(skipped), footnotes = length(footnotes)))
}

/** A minute each with Natural pauses, in one paragraph. The footnote under it is number 10. */
private fun tenSentences(): Document {
    val text = "x".repeat(((MINUTE - 0.25) * PauseStyle.DEFAULT.charsPerSecond).toInt())
    val blocks = listOf(BlockKind.Paragraph to List(10) { Sentence(it, text, 1) }, BlockKind.Footnote to listOf(Sentence(10, text, 1)))
    return Document(BOOK, "Copper Lamps", 1, 1, emptyList(), emptyList(), blocks.mapIndexed { id, (kind, sentences) -> Block(id, kind, null, 1, true, null, sentences, null) }, null)
}

private class FakeExports : ExportRepository by unused() {
    override val exports = MutableStateFlow<List<AudioExport>>(emptyList())
    var refreshed = 0
    override suspend fun refresh() {
        refreshed++
    }
}

private fun export(id: String, documentId: String, status: ExportStatus, sharedUri: String? = null) = AudioExport(
    id = id, documentId = documentId, voiceId = "af_heart", speed = PlaybackSpeed.X1, engineId = "engine", range = null, rangeLabel = null, title = "Copper Lamps",
    status = status, pausedBy = null, assembling = false, error = null, sentencesDone = 0, sentencesTotal = 1, partsDone = 0, partsTotal = 1, secondsLeft = null,
    fileBytes = EXPORT_BYTES, filePath = null, sharedUri = sharedUri, waitingForEngine = false, waitingForOtherSpeech = false,
)
