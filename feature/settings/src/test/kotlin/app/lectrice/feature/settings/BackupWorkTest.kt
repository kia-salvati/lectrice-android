package app.lectrice.feature.settings

import app.lectrice.core.model.AppSettings
import app.lectrice.core.model.BackupDevice
import app.lectrice.core.model.BackupNotSaved
import app.lectrice.core.model.BackupRepository
import app.lectrice.core.model.BackupSettings
import app.lectrice.core.model.BackupSummary
import app.lectrice.core.model.BookThatWaits
import app.lectrice.core.model.DocumentOverview
import app.lectrice.core.model.DocumentSummary
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.FakeCorrections
import app.lectrice.core.model.ImportOutcome
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.OnItsWay
import app.lectrice.core.model.OpenedBackup
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.RestoreReport
import app.lectrice.core.model.SavedBackup
import app.lectrice.core.model.SettingsStore
import app.lectrice.core.model.UnsavedFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.lang.reflect.Proxy

@OptIn(ExperimentalCoroutinesApi::class)
class BackupWorkTest {
    private val settings = FakeSettings()
    private val backups = FakeBackups()
    private val player = FakePlayer()
    private val library = object : LibraryRepository by unused() {
        override suspend fun overview(documentId: String) = DocumentOverview(DocumentSummary(documentId, "Lamps", "lamps.pdf", 1, 1, 0, 0, null), isOutdated = false)
        override suspend fun countWaiting() = waiting
        override suspend fun forgetWaiting() {
            backups.failure?.let { throw LectriceError(it) }
            waiting = 0
        }
    }
    private val corrections = FakeCorrections()
    private var waiting = 0
    private var shown = emptySet<String>()

    /** How often the screens were told. */
    private var renames = 0
    private val imports = MutableSharedFlow<ImportOutcome>()

    private fun TestScope.viewModel(work: CoroutineScope = backgroundScope) = BackupWork(backups, settings, library, corrections, player, { shown }, { renames++ }, imports, work)

    @Test
    fun `saving takes the settings along and tells what is in it`() = runTest {
        settings.settings.value = AppSettings(stepBack = false)
        val model = viewModel()
        model.save("content://drive/1")
        assertEquals(BackupStep.Busy(BackupTask.Save), model.step.value)
        advanceTimeBy(1_000)
        assertEquals(BackupStep.Saved(SavedBackup(5, 1, 0)), model.step.value)
        assertEquals(false, backups.saved?.stepBack)
        model.dismiss()
        assertEquals(BackupStep.Idle, model.step.value)
    }

    @Test
    fun `nothing is changed before the answer, then the open book keeps its place and shows its name`() = runTest {
        player.state.value = PlaybackState(documentId = "open")
        val model = viewModel()
        model.open("content://drive/1")
        advanceTimeBy(1_000)
        assertEquals(BackupStep.Asking(SUMMARY), model.step.value)
        assertEquals(emptyList<Any>(), backups.restored)

        model.restore(withSettings = true)
        model.restore(withSettings = true)
        model.dismiss()
        assertEquals("it can't be closed while it restores", BackupStep.Asking(SUMMARY, isRestoring = true), model.step.value)
        advanceTimeBy(1_000)
        assertEquals(listOf(true to setOf("open")), backups.restored)
        assertEquals(REPORT.copy(settings = RESTORED), (model.step.value as BackupStep.Restored).report)
        assertEquals(ReadAloud(footnotes = true), settings.settings.value.readAloud)
        assertEquals("the open book follows", ReadAloud(footnotes = true) to listOf("open" to "Lamps"), player.reads to player.retitled)
        assertEquals("and so do the screens", 1, renames)
    }

    @Test
    fun `the heard book and the shown one keep their places, and the player gets the names of its own books`() = runTest {
        player.state.value = PlaybackState(documentId = "heard", onItsWay = OnItsWay("comes", plays = true))
        player.waiting.value = BookThatWaits("waits", "Before", "7")
        val model = viewModel()
        for (open in listOf(setOf("shown", "heard"), setOf("heard"))) {
            shown = open - "heard"
            model.open("content://drive/1")
            advanceTimeBy(1_000)
            model.restore(withSettings = false)
            advanceTimeBy(1_000)
            assertEquals(open, backups.restored.last().second)
            assertEquals(listOf("heard" to "Lamps", "comes" to "Lamps", "waits" to "Lamps"), player.retitled)
            player.retitled.clear()
            model.dismiss()
        }
    }

    @Test
    fun `without the settings they stay`() = runTest {
        val before = settings.settings.value
        val model = viewModel()
        model.open("content://drive/1")
        advanceTimeBy(1_000)
        model.restore(withSettings = false)
        advanceTimeBy(1_000)
        assertEquals(listOf(false to emptySet<String>()), backups.restored)
        assertEquals(before, settings.settings.value)
        assertEquals("nor are words read differently", 0L, corrections.changes.value)
    }

    /** The core has switched them by itself, also if the rest of the restore failed. */
    @Test
    fun `whoever reads the corrections hears of the ones that came with the settings`() = runTest {
        val model = viewModel()
        model.open("content://drive/1")
        advanceTimeBy(1_000)
        backups.failure = ErrorName.StorageFull
        model.restore(withSettings = true)
        advanceTimeBy(1_000)
        assertEquals(1L, corrections.changes.value)
        assertEquals("nor does anybody know which names it has changed", 1, renames)
        backups.failure = null
        model.restore(withSettings = true)
        advanceTimeBy(1_000)
        assertEquals(2L, corrections.changes.value)
    }

    @Test
    fun `a file that is no backup says so, and a failed restore can be tried again`() = runTest {
        val model = viewModel()
        backups.failure = ErrorName.BackupInvalid
        model.open("content://drive/1")
        advanceTimeBy(1_000)
        assertEquals(BackupStep.Failed(BackupTask.Open, ErrorName.BackupInvalid), model.step.value)

        backups.failure = null
        model.open("content://drive/2")
        advanceTimeBy(1_000)
        backups.failure = ErrorName.StorageFull
        model.restore(withSettings = true)
        advanceTimeBy(1_000)
        assertEquals(BackupStep.Asking(SUMMARY, problem = ErrorName.StorageFull), model.step.value)
        backups.failure = null
        model.restore(withSettings = true)
        advanceTimeBy(1_000)
        assertEquals(true, model.step.value is BackupStep.Restored)
    }

    @Test
    fun `cancel ends what another app doesn't answer, and Backup can be used again`() = runTest {
        val model = viewModel()
        backups.answers = CompletableDeferred()
        for (start in listOf<() -> Unit>({ model.save("content://cloud/1") }, { model.open("content://cloud/1") }, { model.saveOlder("content://cloud/1") })) {
            start()
            advanceTimeBy(1_000)
            model.dismiss()
            assertEquals("closing isn't cancelling", true, model.step.value is BackupStep.Busy)
            model.cancel()
            assertEquals(true, (model.step.value as BackupStep.Busy).isCancelling)
            advanceTimeBy(1_000)
            assertEquals(BackupStep.Idle, model.step.value)
        }
        backups.answers = null
        model.save("content://drive/1")
        advanceTimeBy(1_000)
        assertEquals(true, model.step.value is BackupStep.Saved)
    }

    @Test
    fun `what fails after it was cancelled isn't told as a failure`() = runTest {
        val model = viewModel()
        backups.answers = CompletableDeferred()
        backups.failsWhenCancelled = true
        model.open("content://cloud/1")
        advanceTimeBy(1_000)
        model.cancel()
        advanceTimeBy(1_000)
        assertEquals(BackupStep.Idle, model.step.value)
    }

    @Test
    fun `a cancel before anything ran ends it too, and one after the end changes nothing`() = runTest {
        val model = viewModel()
        model.save("content://drive/1")
        model.cancel()
        advanceTimeBy(1_000)
        assertEquals(BackupStep.Idle, model.step.value)
        model.save("content://drive/1")
        advanceTimeBy(1_000)
        model.cancel()
        assertEquals(true, model.step.value is BackupStep.Saved)
    }

    @Test
    fun `a result waits, however long nobody looks, until it is closed`() = runTest {
        val model = viewModel()
        backups.failure = ErrorName.StorageFull
        model.save("content://drive/1")
        advanceTimeBy(3_600_000)
        assertEquals(BackupStep.Failed(BackupTask.Save, ErrorName.StorageFull), model.step.value)
        model.dismiss()
        assertEquals(BackupStep.Idle, model.step.value)
    }

    @Test
    fun `an older backup that had to be kept is offered until it is saved, also after a cancelled save`() = runTest {
        val model = viewModel()
        backups.answers = CompletableDeferred()
        backups.keepsOlderWhenCancelled = true
        model.save("content://cloud/1")
        advanceTimeBy(1_000)
        model.cancel()
        advanceTimeBy(1_000)
        assertEquals(BackupStep.NotSaved(ErrorName.RequestCancelled, UnsavedFile.Kept, isMade = true), model.step.value)
        assertEquals(true, model.hasOlder.value)

        model.dismiss()
        backups.answers = null
        model.saveOlder("content://drive/2")
        advanceTimeBy(1_000)
        assertEquals(BackupStep.OlderSaved to false, model.step.value to model.hasOlder.value)
    }

    @Test
    fun `one kept before the app was closed is offered at the next start`() = runTest {
        backups.older = true
        val model = viewModel()
        advanceTimeBy(1_000)
        assertEquals(true, model.hasOlder.value)
    }

    @Test
    fun `the waiting books are counted at the start, after a restore and after an import`() = runTest {
        waiting = 1
        val model = viewModel()
        advanceTimeBy(1_000)
        assertEquals(1, model.waitingBooks.value)

        model.open("content://drive/1")
        advanceTimeBy(1_000)
        waiting = 7
        model.restore(withSettings = true)
        advanceTimeBy(1_000)
        assertEquals(7, model.waitingBooks.value)

        waiting = 6
        imports.emit(ImportOutcome.Cancelled)
        advanceTimeBy(1_000)
        assertEquals(6, model.waitingBooks.value)
    }

    @Test
    fun `waiting books are forgotten only after a yes, and the line goes`() = runTest {
        waiting = 3
        val model = viewModel()
        advanceTimeBy(1_000)
        model.forgetWaiting()
        advanceTimeBy(1_000)
        assertEquals("nobody asked", 3, waiting)

        model.askToForget()
        assertEquals(BackupStep.AskingToForget(3), model.step.value)
        model.dismiss()
        assertEquals(BackupStep.Idle to 3, model.step.value to waiting)

        model.askToForget()
        model.forgetWaiting()
        advanceTimeBy(1_000)
        assertEquals(BackupStep.Idle to 0, model.step.value to model.waitingBooks.value)
        model.askToForget()
        assertEquals("nothing to ask about", BackupStep.Idle, model.step.value)
    }

    @Test
    fun `books that couldn't be forgotten say so and stay in the line`() = runTest {
        waiting = 3
        val model = viewModel()
        advanceTimeBy(1_000)
        backups.failure = ErrorName.StorageFailed
        model.askToForget()
        model.forgetWaiting()
        advanceTimeBy(1_000)
        assertEquals(BackupStep.Failed(BackupTask.ForgetWaiting, ErrorName.StorageFailed) to 3, model.step.value to model.waitingBooks.value)
    }
}

private val SUMMARY = BackupSummary(1_700_000_000, BackupDevice.Computer, 5, 7, 0, 0, hasSettings = true)
private val RESTORED = BackupSettings(readFootnotes = true)
private val REPORT = RestoreReport(5, 0, 7, 0, 0, 0, 0, 0, 0, 0, 0, openBookKeptPlace = true, settings = null)

private class FakeBackups : BackupRepository {
    var failure: ErrorName? = null
    var saved: BackupSettings? = null
    val restored = mutableListOf<Pair<Boolean, Set<String>>>()
    /** Set: the other app doesn't answer. */
    var answers: CompletableDeferred<Unit>? = null
    var keepsOlderWhenCancelled = false

    /** The other app's answer to it is an error. */
    var failsWhenCancelled = false
    var older = false

    override suspend fun save(uri: String, settings: BackupSettings): SavedBackup {
        work()
        saved = settings
        return SavedBackup(5, 1, 0)
    }

    override suspend fun hasOlder(): Boolean {
        delay(1)
        return older
    }

    override suspend fun saveOlder(uri: String) {
        work()
        older = false
    }

    override suspend fun open(uri: String): OpenedBackup {
        work()
        return OpenedBackup(SUMMARY, ByteArray(1))
    }

    override suspend fun restore(backup: OpenedBackup, withSettings: Boolean, openBookIds: Set<String>): RestoreReport {
        work()
        restored += withSettings to openBookIds
        return REPORT.copy(settings = RESTORED.takeIf { withSettings })
    }

    private suspend fun work() {
        delay(100)
        try {
            answers?.await()
        } catch (cancelled: CancellationException) {
            if (failsWhenCancelled) throw LectriceError(ErrorName.FileUnreadable)
            if (!keepsOlderWhenCancelled) throw cancelled
            older = true
            throw BackupNotSaved(ErrorName.RequestCancelled, UnsavedFile.Kept)
        }
        failure?.let { throw LectriceError(it) }
    }
}

private class FakeSettings : SettingsStore by unused() {
    override val settings = MutableStateFlow(AppSettings())
    override fun update(change: (AppSettings) -> AppSettings) {
        settings.value = change(settings.value)
    }
}

private class FakePlayer : PlaybackController by unused() {
    override val state = MutableStateFlow(PlaybackState())
    var reads: ReadAloud? = null
    override val waiting = MutableStateFlow<BookThatWaits?>(null)
    val retitled = mutableListOf<Pair<String, String>>()
    override fun setReadAloud(readAloud: ReadAloud) {
        reads = readAloud
    }
    override fun retitle(documentId: String, title: String) {
        retitled += documentId to title
    }
}

/** Every call fails: the fakes override only what the tests use. */
private inline fun <reified T : Any> unused(): T =
    T::class.java.cast(Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> error("not used: ${method.name}") })!!
