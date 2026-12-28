package app.lectrice.core.model

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PhoneTransferTest {
    private val files = FakeFiles()
    private val library = FakeLibrary()
    private val settings = FakeSettings()
    private val playback = MutableStateFlow(PlaybackStatus.Idle)

    /** The app is started, with its screen. */
    private fun TestScope.started(): PhoneTransfer = PhoneTransfer(files, library, settings, playback, backgroundScope).also {
        it.start()
        it.onForeground()
        advanceTimeBy(5_000)
    }

    @Test
    fun `the old phone's file is restored at the first start only, with its settings`() = runTest {
        files.arrived = true
        val transfer = PhoneTransfer(files, library, settings, playback, backgroundScope)
        assertEquals(false, transfer.isReady.value)
        transfer.start()
        transfer.onForeground()
        advanceTimeBy(5_000)
        assertEquals(listOf("restore", "settle"), files.calls)
        assertEquals(true to 150, transfer.isReady.value to settings.settings.value.speed.percent)

        files.calls.clear()
        assertEquals(true, started().isReady.value)
        assertEquals("the next start", listOf("settle"), files.calls)
    }

    @Test
    fun `what is of no use on another phone stays as it is here`() = runTest {
        val here = AppSettings(activeModelId = "fast", threadsOverride = 6, firstRunDone = true, lastPlayedDocumentId = "book")
        settings.settings.value = here
        files.arrived = true
        started()
        assertEquals(here.copy(speed = PlaybackSpeed.fromPercent(150), voiceId = "of a model that isn't here"), settings.settings.value)
        assertEquals("a voice the model lacks falls back", Voices.DEFAULT_VOICE_ID, Voices.usable(settings.settings.value.voiceId, listOf(Voice(Voices.DEFAULT_VOICE_ID, "Heart", VoiceLanguage.EnUs, VoiceGender.Female))))
    }

    @Test
    fun `the look of the page and the pauses go to the new phone`() = runTest {
        val old = AppSettings(look = PageLook(Paper.Strong, Letters.Clear, Lines.Wider, Spacing.Wider, ColumnWidth.Wide, quietOthers = true), keepScreenOn = true, pauses = PauseStyle.Long)
        settings.settings.value = old
        val transfer = started()
        transfer.onBackground()
        advanceTimeBy(5_000)

        files.arrives = checkNotNull(files.written)
        files.arrived = true
        settings.settings.value = AppSettings()
        started()
        assertEquals(old, settings.settings.value)
    }

    @Test
    fun `a phone in use keeps everything, whatever arrives`() = runTest {
        for (use in listOf<(FakeLibrary) -> Unit>({ it.books = 1 }, { it.waiting = 1 }, { it.damaged = 1 })) {
            files.arrived = true
            files.calls.clear()
            library.clear()
            use(library)
            started()
            assertEquals(listOf("settle"), files.calls)
            assertEquals(AppSettings(), settings.settings.value)
        }
    }

    @Test
    fun `a damaged file is given up without a word`() = runTest {
        files.arrived = true
        files.failure = ErrorName.BackupInvalid
        assertEquals(true, started().isReady.value)
        assertEquals(listOf("restore", "settle"), files.calls)
    }

    @Test
    fun `a file that can't be restored now is kept for the next start, until this phone is in use`() = runTest {
        files.arrived = true
        files.failure = ErrorName.StorageFull
        val transfer = started()
        transfer.onBackground()
        advanceTimeBy(5_000)
        assertEquals("the app opens, and nothing is written over the file", listOf("restore"), files.calls)
        assertEquals(true, transfer.isReady.value)

        library.books = 1
        files.changes.update { it + 1 }
        advanceTimeBy(5_000)
        assertEquals(listOf("restore", "write"), files.calls)
    }

    @Test
    fun `the file is written when the app is left, and only after a change`() = runTest {
        val transfer = started()
        files.calls.clear()
        repeat(3) { files.changes.update { it + 1 } }
        advanceTimeBy(60_000)
        assertEquals("not while someone reads", emptyList<String>(), files.calls)

        transfer.onBackground()
        // The place is saved a moment later.
        files.changes.update { it + 1 }
        advanceTimeBy(60_000)
        assertEquals(listOf("write"), files.calls)

        transfer.onForeground()
        advanceTimeBy(5_000)
        transfer.onBackground()
        advanceTimeBy(60_000)
        assertEquals("nothing is new", listOf("write"), files.calls)

        transfer.onForeground()
        settings.update { it.copy(stepBack = false) }
        transfer.onBackground()
        advanceTimeBy(60_000)
        assertEquals(listOf("write", "write"), files.calls)
        assertEquals(BackupSettings.of(settings.settings.value), files.written)
    }

    @Test
    fun `listening with the app in the background writes nothing until it pauses`() = runTest {
        val transfer = started()
        files.calls.clear()
        playback.value = PlaybackStatus.Playing
        transfer.onBackground()
        repeat(600) {
            files.changes.update { it + 1 }
            playback.value = if (it % 50 == 0) PlaybackStatus.CatchingUp else PlaybackStatus.Playing
            advanceTimeBy(2_000)
        }
        assertEquals(emptyList<String>(), files.calls)

        playback.value = PlaybackStatus.Paused
        advanceTimeBy(5_000)
        assertEquals(listOf("write"), files.calls)
    }

    @Test
    fun `a failed write is tried again with the next change, and coming back doesn't end one`() = runTest {
        val transfer = started()
        files.calls.clear()
        files.failure = ErrorName.StorageFull
        transfer.onBackground()
        advanceTimeBy(5_000)
        assertEquals(null, files.written)

        files.failure = null
        files.changes.update { it + 1 }
        advanceTimeBy(1_050)
        transfer.onForeground()
        advanceTimeBy(5_000)
        assertEquals(BackupSettings.of(AppSettings()), files.written)
    }
}

private class FakeFiles : TransferRepository {
    var arrived = false
    var failure: ErrorName? = null
    var written: BackupSettings? = null
    var arrives = BackupSettings(voiceId = "of a model that isn't here", speedPercent = 150)
    val calls = mutableListOf<String>()

    override val hasArrived get() = arrived
    override val changes = MutableStateFlow(0L)

    override suspend fun restore(): BackupSettings {
        work("restore")
        return arrives
    }

    override suspend fun settle() {
        calls += "settle"
        arrived = false
    }

    override suspend fun write(settings: BackupSettings) {
        work("write")
        arrived = false
        written = settings
    }

    private suspend fun work(name: String) {
        calls += name
        delay(100)
        failure?.let { throw LectriceError(it) }
    }
}

private class FakeLibrary : LibraryRepository by NotUsed {
    var books = 0
    var waiting = 0
    var damaged = 0

    fun clear() {
        books = 0
        waiting = 0
        damaged = 0
    }

    override suspend fun listRecent(limit: Int, offset: Int) = SummaryPage(emptyList(), books, limit, offset)
    override suspend fun countWaiting() = waiting
    override suspend fun listDamaged() = List(damaged) { DamagedBook("d$it", null, null) }
}

private class FakeSettings : SettingsStore {
    override val settings = MutableStateFlow(AppSettings())
    override fun update(change: (AppSettings) -> AppSettings) = settings.update(change)
    override fun audioSource(documentId: String) = error("unused")
    override fun setAudioSource(documentId: String, source: AudioSource) = error("unused")
    override fun isSlowTipShown(documentId: String) = error("unused")
    override fun setSlowTipShown(documentId: String) = error("unused")
    override fun forgetBook(documentId: String) = error("unused")
}
