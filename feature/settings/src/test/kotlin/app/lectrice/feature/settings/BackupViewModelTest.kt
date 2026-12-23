package app.lectrice.feature.settings

import app.lectrice.core.model.AppSettings
import app.lectrice.core.model.BackupDevice
import app.lectrice.core.model.BackupRepository
import app.lectrice.core.model.BackupSettings
import app.lectrice.core.model.BackupSummary
import app.lectrice.core.model.DocumentSummary
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.OpenedBackup
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.RestoreReport
import app.lectrice.core.model.SavedBackup
import app.lectrice.core.model.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.lang.reflect.Proxy

@OptIn(ExperimentalCoroutinesApi::class)
class BackupViewModelTest {
    private val settings = FakeSettings()
    private val backups = FakeBackups()
    private val player = FakePlayer()
    private val library = object : LibraryRepository by unused() {
        override suspend fun summary(documentId: String) = DocumentSummary(documentId, "Lamps", "lamps.pdf", 1, 1, 1, 0, 0, null)
    }

    private fun TestScope.viewModel(work: CoroutineScope = backgroundScope) = BackupViewModel(backups, settings, library, player, work)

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
        assertEquals(listOf(true to "open"), backups.restored)
        assertEquals(REPORT.copy(settings = RESTORED), (model.step.value as BackupStep.Restored).report)
        assertEquals(ReadAloud(footnotes = true), settings.settings.value.readAloud)
        assertEquals("the open book follows", ReadAloud(footnotes = true) to ("open" to "Lamps"), player.reads to player.retitled)
    }

    @Test
    fun `without the settings they stay`() = runTest {
        val before = settings.settings.value
        val model = viewModel()
        model.open("content://drive/1")
        advanceTimeBy(1_000)
        model.restore(withSettings = false)
        advanceTimeBy(1_000)
        assertEquals(listOf(false to null), backups.restored)
        assertEquals(before, settings.settings.value)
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
}

private val SUMMARY = BackupSummary(1_700_000_000, BackupDevice.Computer, 5, 7, 0, hasSettings = true)
private val RESTORED = BackupSettings(readFootnotes = true)
private val REPORT = RestoreReport(5, 0, 7, 0, 0, 0, 0, openBookKeptPlace = true, settings = null)

private class FakeBackups : BackupRepository {
    var failure: ErrorName? = null
    var saved: BackupSettings? = null
    val restored = mutableListOf<Pair<Boolean, String?>>()

    override suspend fun save(uri: String, settings: BackupSettings): SavedBackup {
        work()
        saved = settings
        return SavedBackup(5, 1, 0)
    }

    override suspend fun open(uri: String): OpenedBackup {
        work()
        return OpenedBackup(SUMMARY, ByteArray(1))
    }

    override suspend fun restore(backup: OpenedBackup, withSettings: Boolean, openBookId: String?): RestoreReport {
        work()
        restored += withSettings to openBookId
        return REPORT.copy(settings = RESTORED.takeIf { withSettings })
    }

    private suspend fun work() {
        delay(100)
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
    var retitled: Pair<String, String>? = null
    override fun setReadAloud(readAloud: ReadAloud) {
        reads = readAloud
    }
    override fun retitle(documentId: String, title: String) {
        retitled = documentId to title
    }
}

/** Every call fails: the fakes override only what the tests use. */
private inline fun <reified T : Any> unused(): T =
    T::class.java.cast(Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> error("not used: ${method.name}") })!!
