package app.lectrice.core.work

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import app.lectrice.core.data.BackgroundExports
import app.lectrice.core.data.BatteryChoices
import app.lectrice.core.data.CoreEngine
import app.lectrice.core.data.EngineFactory
import app.lectrice.core.data.EngineHost
import app.lectrice.core.data.InstallerDevice
import app.lectrice.core.data.ModelInstaller
import app.lectrice.core.data.ModelSpec
import app.lectrice.core.data.ModelSpec.Fast
import app.lectrice.core.data.ModelSpec.Full
import app.lectrice.core.data.ModelSpec.Small
import app.lectrice.core.data.ModelStore
import app.lectrice.core.data.followPhone
import app.lectrice.core.model.AppSettings
import app.lectrice.core.model.AudioExport
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.ExportRepository
import app.lectrice.core.model.ExportStatus
import app.lectrice.core.model.ImportQueue
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.PauseReason
import app.lectrice.core.model.PlaybackController
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.PrepareRequest
import app.lectrice.core.model.PrepareState
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.SettingsStore
import app.lectrice.core.model.SystemPauseCause
import app.lectrice.core.model.WhyPaused
import app.lectrice.core.model.whyPaused
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import uniffi.lectrice_ffi.CoreErrorInfo
import uniffi.lectrice_ffi.EngineConfig
import uniffi.lectrice_ffi.EngineStatus
import java.io.File
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/** Several exports in one run of the work service, made with two models of which one at a time is loaded. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TwoExportsTest.App::class)
class TwoExportsTest {
    private val app = RuntimeEnvironment.getApplication() as App
    private val core get() = app.core

    @After
    fun end() = app.scope.cancel()

    private fun until(what: String, isDone: () -> Boolean) {
        val deadline = System.nanoTime() + WAIT_NS
        while (!isDone()) {
            check(System.nanoTime() < deadline) { "no $what: ${core.exports.value.map { "${it.id} ${it.status} ${it.pausedBy} ${it.sentencesDone}" }}, loads ${core.loads}" }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            Thread.sleep(5)
        }
    }

    private fun service(): ServiceController<BackgroundWorkService> = Robolectric.buildService(BackgroundWorkService::class.java, Intent()).create().startCommand(0, 1)

    private fun ServiceController<BackgroundWorkService>.untilItEnds() = until("end") { shadowOf(get()).isStoppedBySelf }

    private fun export(id: String) = core.exports.value.single { it.id == id }

    private fun why(id: String): WhyPaused? = export(id).whyPaused(core.systemPauseCause.value[id])

    private fun notifications(channel: String): List<Notification> =
        app.getSystemService(NotificationManager::class.java).activeNotifications.map { it.notification }.filter { it.channelId == channel }

    private fun titles(channel: String): Set<String> = notifications(channel).mapTo(mutableSetOf()) { it.extras.getCharSequence(Notification.EXTRA_TITLE).toString() }

    @Test
    fun `an export that is being made keeps its model, and the next one gets its own after it`() {
        app.settings.choose(Full)
        core.start("1", Full)
        val service = service()
        until("progress") { export("1").sentencesDone > 0 }
        core.start("2", Fast)
        service.untilItEnds()

        assertEquals(listOf("1", "2"), core.finished)
        assertEquals("never pushed aside", listOf("1", "2"), core.begun)
        assertEquals(listOf(Full, Fast), core.loads)
    }

    @Test
    fun `those of the loaded model come first, then the oldest, and no model is loaded twice`() {
        for ((id, model) in listOf("1" to Full, "2" to Fast, "3" to Small, "4" to Full, "5" to Fast)) core.start(id, model)
        service().untilItEnds()
        assertEquals(listOf("2", "5", "1", "4", "3"), core.finished)
        assertEquals(listOf(Fast, Full, Small), core.loads)
    }

    @Test
    fun `one whose model was deleted holds up no other, and goes on when the model is back`() {
        app.models.delete(Full)
        core.start("1", Full)
        core.start("2", Fast)
        service().untilItEnds()
        assertEquals(listOf("2"), core.finished)
        assertEquals(WhyPaused.NoVoice, why("1"))

        // Any voice that comes and goes meanwhile is none for it.
        repeat(5) { app.engineHost.retry(); letTimePass() }
        assertEquals(WhyPaused.NoVoice, why("1"))

        app.install(Full)
        runBlocking { app.engineHost.modelInstalled(Full) }
        until("the export") { export("1").status != ExportStatus.Paused }
        service().untilItEnds()
        assertEquals(listOf("2", "1"), core.finished)
    }

    @Test
    fun `one whose model can't be loaded holds up no other, and is tried a few times at most`() {
        core.broken = setOf(Full)
        core.start("1", Full)
        core.start("2", Fast)
        service().untilItEnds()
        letTimePass()
        service().untilItEnds()

        assertEquals(listOf("2"), core.finished)
        assertEquals("made once", listOf("2"), core.begun)
        assertEquals(WhyPaused.NoVoice, why("1"))
        assertTrue("${core.loads}", core.loads.count { it == Full } <= PausedExports.VOICE_TRIES + 1)
    }

    /** The model that the listener has chosen is the one that doesn't work. */
    @Test
    fun `an export is made with its own model when the one in use can't be loaded`() {
        core.start("1", Full)
        core.start("2", Fast)
        core.isSlow = true
        app.settings.choose(Full)
        core.broken = setOf(Full)
        runBlocking { app.engineHost.modelChosen() }
        core.isSlow = false
        service().untilItEnds()
        assertEquals(listOf("2"), core.finished)
        assertEquals(WhyPaused.NoVoice, why("1"))
    }

    @Test
    fun `an export alone whose model can't be loaded ends in a few tries, and no other model is loaded for it`() {
        core.broken = setOf(Full)
        core.start("1", Full)
        service().untilItEnds()
        letTimePass()
        assertEquals(WhyPaused.NoVoice, why("1"))
        assertTrue("${core.loads}", core.loads.size <= PausedExports.VOICE_TRIES + 1)
        assertEquals(setOf("Export paused · Book 1"), titles(BackgroundWorkService.CHANNEL_RESULTS))
    }

    @Test
    fun `memory that is short for a moment isn't a model that doesn't work`() {
        core.start("1", Full)
        app.freeMemory = 380_000_000
        val service = service()
        letTimePass()
        assertEquals(ExportStatus.Queued, export("1").status)
        app.freeMemory = null
        service.untilItEnds()
        assertEquals(listOf("1"), core.finished)
    }

    @Test
    fun `memory that stays short for one is no reason to keep the other waiting for ever`() {
        core.start("1", Full)
        core.start("2", Small)
        app.freeMemory = 380_000_000
        service().untilItEnds()
        assertEquals(listOf("2"), core.finished)
        assertEquals(WhyPaused.NoVoice, why("1"))
    }

    @Test
    fun `one that its user paused lets the other go first, and doesn't push it aside when he continues it`() {
        app.settings.choose(Full)
        core.start("1", Full)
        core.start("2", Fast)
        val service = service()
        until("progress") { export("1").sentencesDone > 0 }
        runBlocking { core.pause("1") }
        until("the other") { export("2").sentencesDone > 0 }
        runBlocking { core.resume("1") }
        service.untilItEnds()
        assertEquals(listOf("2", "1"), core.finished)
        assertEquals(listOf("1", "2", "1"), core.begun)
        assertEquals(listOf(Full, Fast, Full), core.loads)
    }

    @Test
    fun `a listener comes first, and afterwards the one that was being made goes on`() {
        core.isSlow = true
        core.start("1", Fast)
        runBlocking { core.pause("1") }
        core.start("2", Fast)
        runBlocking { core.resume("1") }
        val service = service()
        until("progress") { export("2").sentencesDone > 0 }
        // With another number of threads the engine is built anew.
        app.player.value = PlaybackState(status = PlaybackStatus.Playing)
        app.engineHost.retry()
        until("the export") { core.begun.size == 3 }
        app.player.value = PlaybackState()
        core.isSlow = false
        service.untilItEnds()
        assertEquals("not the oldest: the one that was being made", listOf("1", "2", "2", "1"), core.begun)
    }

    @Test
    fun `while somebody listens no model is loaded for an export`() {
        app.player.value = PlaybackState(status = PlaybackStatus.Playing)
        core.start("1", Full)
        val service = service()
        letTimePass()
        assertEquals(listOf(Fast), core.loads)
        assertEquals(setOf("Export waiting · Book 1"), titles(BackgroundWorkService.CHANNEL_WORK))
        assertFalse(shadowOf(service.get()).isStoppedBySelf)
    }

    @Test
    fun `the notification is about the one that is being made`() {
        app.settings.choose(Full)
        core.isSlow = true
        core.start("1", Full)
        core.start("2", Full)
        core.start("3", Fast)
        service()
        until("progress") { export("1").sentencesDone > 0 }
        letTimePass()
        assertTrue("${titles(BackgroundWorkService.CHANNEL_WORK)}", titles(BackgroundWorkService.CHANNEL_WORK).single().startsWith("Exporting Book 1"))
    }

    @Test
    fun `each one that ends in the same run is told, with one sound`() {
        core.start("1", Fast)
        core.start("2", Full)
        core.start("3", Fast)
        val service = service()
        until("the second") { export("2").sentencesDone > 0 }
        assertEquals("not only when the last one ends", setOf("Audiobook ready · Book 1", "Audiobook ready · Book 3"), titles(BackgroundWorkService.CHANNEL_RESULTS))
        app.getSystemService(NotificationManager::class.java).cancelAll()
        app.isHot = true
        service.untilItEnds()
        assertEquals("what was told isn't told again", setOf("Export paused · Book 2"), titles(BackgroundWorkService.CHANNEL_RESULTS))
    }

    @Test
    fun `no model is loaded for an export that a hot phone pauses`() {
        core.start("1", Full)
        app.isHot = true
        service().untilItEnds()
        assertEquals(WhyPaused.Heat, why("1"))
        assertEquals(listOf(Fast), core.loads)
    }

    @Test
    fun `several that stop together make one sound`() {
        for (id in listOf("1", "2", "3")) core.start(id, Fast)
        app.isHot = true
        service().untilItEnds()
        val told = notifications(BackgroundWorkService.CHANNEL_RESULTS)
        assertEquals(3, told.size)
        assertEquals("only one of them is heard", 1, told.count { it.groupAlertBehavior == Notification.GROUP_ALERT_ALL })
    }

    // ---- A chapter that is prepared beside them ------------------------------------------------------------------

    private fun prepare(book: String = "book") = app.workCenter.prepare.prepare(PrepareRequest(book, "af_heart", ReadAloud(), 0, LikeTheCore.CHAPTER - 1, "Ch. 1", System.currentTimeMillis()))

    private fun prepared(book: String = "book") = app.workCenter.prepare.states.value[book]

    @Test
    fun `a chapter is prepared with the listener's own model, after an export with another one`() {
        core.isSlow = true
        core.start("1", Full)
        val service = service()
        until("progress") { export("1").sentencesDone > 0 }
        prepare()
        letTimePass()
        assertEquals(PrepareState.WaitingForExport, prepared())
        assertEquals(ExportStatus.Running, export("1").status)
        core.isSlow = false
        service.untilItEnds()

        assertEquals(PrepareState.Ready("Ch. 1"), prepared())
        assertEquals("with no other voice", setOf(Fast.info.engineId), core.preparedWith.toSet())
        assertEquals("the export isn't pushed aside", listOf("1"), core.begun)
        assertEquals("each model once, after the one for the start", listOf(Fast, Full, Fast), core.loads)
    }

    /** What is made of the chapter stays made. */
    @Test
    fun `an export that is started meanwhile goes first, and the chapter is finished after it`() {
        prepare()
        val service = service()
        until("a part of the chapter") { core.preparedWith.size > 2 }
        core.start("1", Full)
        core.start("2", Small)
        service.untilItEnds()
        assertEquals(PrepareState.Ready("Ch. 1") to listOf("1", "2"), prepared() to core.finished)
        assertEquals(List(LikeTheCore.CHAPTER) { Fast.info.engineId }, core.preparedWith.toList())
        assertEquals(listOf(Fast, Full, Small, Fast), core.loads)
    }

    @Test
    fun `beside an export with the same model a chapter is prepared at once`() {
        core.isSlow = true
        core.start("1", Fast)
        prepare()
        val service = service()
        until("the chapter") { prepared() is PrepareState.Ready }
        assertEquals(ExportStatus.Running, export("1").status)
        core.isSlow = false
        service.untilItEnds()
        assertEquals(listOf(Fast), core.loads)
    }

    /** He hears an audiobook file, for instance: nobody else asks for the model that he has just chosen. */
    @Test
    fun `while somebody listens a chapter is prepared, and the export with another model waits`() {
        app.player.value = PlaybackState(status = PlaybackStatus.Playing)
        core.start("1", Small)
        app.settings.choose(Full)
        runBlocking { app.engineHost.modelChosen() }
        prepare()
        service()
        until("the chapter") { prepared() is PrepareState.Ready }
        assertEquals(setOf(Full.info.engineId), core.preparedWith.toSet())
        assertEquals(ExportStatus.Queued to listOf(Fast, Full), export("1").status to core.loads)
    }

    @Test
    fun `an export that is being made isn't pushed aside for a chapter, also when somebody begins to listen to a file`() {
        core.isSlow = true
        core.start("1", Full)
        val service = service()
        until("progress") { export("1").sentencesDone > 0 }
        app.player.value = PlaybackState(status = PlaybackStatus.Playing)
        prepare()
        letTimePass()
        assertEquals(PrepareState.WaitingForExport to listOf(Fast, Full), prepared() to core.loads)
        core.isSlow = false
        service.untilItEnds()
        assertEquals(listOf("1") to PrepareState.Ready("Ch. 1"), core.begun to prepared())
    }

    @Test
    fun `waiting for an export costs a chapter none of its tries, and its own model that can't be loaded all of them`() {
        core.isSlow = true
        core.start("1", Full)
        val service = service()
        prepare()
        until("many looks") { export("1").sentencesDone > 2 * Tries.MAX }
        assertEquals(PrepareState.WaitingForExport, prepared())
        app.freeMemory = 1
        core.isSlow = false
        service.untilItEnds()
        assertEquals(listOf("1"), core.finished)
        assertEquals("not with the model that is still loaded", emptyList<String>(), core.preparedWith.toList())
        assertEquals(PrepareState.Stopped, prepared())
    }

    /** Some looks of the service. */
    private fun letTimePass() = repeat(60) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        Thread.sleep(3)
    }

    class App : Application(), WorkHost {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val settings = Settings()
        val player = MutableStateFlow(PlaybackState())
        val models by lazy { ModelStore(File(filesDir, "models")) }
        val core by lazy { LikeTheCore(this, { savesBattery }) { engineHost } }
        @Volatile var freeMemory: Long? = null
        @Volatile var isHot = false
        @Volatile var savesBattery = false
        override lateinit var engineHost: EngineHost
        override lateinit var workCenter: WorkCenter

        fun install(spec: ModelSpec) {
            models.dir(spec).mkdirs()
            models.markInstalled(spec)
        }

        override fun onCreate() {
            super.onCreate()
            ModelSpec.entries.forEach(::install)
            settings.choose(Fast)
            engineHost = EngineHost(core, models, EngineFactory(models), settings, scope) { freeMemory }
            val prepare = PrepareCenter(NoRequests, core.prepares, { true }, engineHost::canLoad, scope)
            val playback = object : PlaybackController by notUsed() {
                override val state = player
            }
            workCenter = WorkCenter(
                this, ModelInstaller(models, notUsed<InstallerDevice>()), core, prepare, ImportQueue(notUsed<LibraryRepository>(), scope), engineHost, playback, settings,
                { if (isHot) SystemPauseCause.Heat else if (savesBattery) SystemPauseCause.Battery else null }, scope,
            )
        }

        override fun launchIntent() = Intent(this as Context, App::class.java)
    }

    /**
     * The export jobs of the core (`lectrice-app`, `exports/jobs.rs`) as the phone uses them. One runner makes one export at a time: the first in the
     * queue that fits the loaded engine (`claim_next`). A new engine comes with new jobs: what was active is paused by the system, the queue is empty,
     * and what was made of the open part is gone. Without an engine nothing can be made.
     */
    class LikeTheCore(private val context: Context, private val savesBattery: () -> Boolean, private val host: () -> EngineHost) : CoreEngine, BackgroundExports, ExportRepository by notUsed() {
        override val exports = MutableStateFlow<List<AudioExport>>(emptyList())
        override val systemPauseCause = MutableStateFlow<Map<String, SystemPauseCause>>(emptyMap())
        val loads = CopyOnWriteArrayList<ModelSpec>()
        /** Each time that the runner takes one. */
        val begun = CopyOnWriteArrayList<String>()
        val finished = CopyOnWriteArrayList<String>()
        @Volatile var broken: Set<ModelSpec> = emptySet()
        @Volatile var isSlow = false

        private val jobs = sortedMapOf<String, AudioExport>()
        private val queue = ArrayDeque<String>()
        private var loaded: String? = null

        private fun set(id: String, by: (AudioExport) -> AudioExport) {
            jobs[id] = by(jobs.getValue(id))
        }

        private fun runner() {
            if (jobs.values.any { it.status == ExportStatus.Running }) return
            val next = queue.firstOrNull { jobs.getValue(it).engineId == loaded } ?: return
            queue.remove(next)
            begun += next
            set(next) { it.copy(status = ExportStatus.Running) }
        }

        private fun works() {
            val running = jobs.values.firstOrNull { it.status == ExportStatus.Running } ?: return
            val done = running.sentencesDone + if (isSlow) 1 else SENTENCES / 5
            set(running.id) { it.copy(sentencesDone = done, partsDone = done / PART) }
            if (done < SENTENCES) return
            set(running.id) { it.copy(status = ExportStatus.Done) }
            finished += running.id
            runner()
        }

        private fun publish() {
            exports.value = jobs.values.reversed().map { it.copy(waitingForEngine = it.status == ExportStatus.Queued && it.engineId != loaded) }
        }

        private fun pauseLocked(id: String, by: PauseReason) {
            queue.remove(id)
            set(id) { it.copy(status = ExportStatus.Paused, pausedBy = by, sentencesDone = it.partsDone * PART) }
        }

        private fun active() = jobs.values.filter { it.status == ExportStatus.Queued || it.status == ExportStatus.Running }.map { it.id }

        fun start(id: String, model: ModelSpec) {
            runBlocking { host().ensureAnyForExport(null) }
            queue(id, model)
        }

        @Synchronized private fun queue(id: String, model: ModelSpec) {
            jobs[id] = pausedExport(id, PauseReason.System).copy(
                title = "Book $id", engineId = model.info.engineId, status = ExportStatus.Queued, pausedBy = null, sentencesDone = 0, sentencesTotal = SENTENCES, partsTotal = SENTENCES / PART,
            )
            queue += id
            runner()
            publish()
        }

        @Synchronized override fun reload(config: EngineConfig): EngineStatus {
            val spec = checkNotNull(ModelSpec.byId(File((config as EngineConfig.Kokoro).modelDir).name))
            loads += spec
            unload()
            if (spec in broken) return EngineStatus.Failed(CoreErrorInfo("SpeechEngineUnavailable", code = 2002u, operational = true, message = ""))
            loaded = spec.info.engineId
            return EngineStatus.Ready(spec.info.engineId, loadMs = 1uL)
        }

        /** `prepare.rs`: the job is made with the engine that is loaded, and goes with it. What it has made stays, for that engine alone. */
        val prepares = object : PrepareJobs {
            override suspend fun status(documentId: String): PrepareProgress? = lookAt(documentId)
            override suspend fun isOnHelper(documentId: String) = false
            override suspend fun start(request: PrepareRequest, onHelper: Boolean): PrepareProgress? = startChapter(request.documentId)
            override suspend fun stop(documentId: String) = cancel(documentId)
            override suspend fun cancel(documentId: String) = synchronized(this@LikeTheCore) { chapters -= documentId }
        }

        /** The engine of each sentence that was made for a chapter. */
        val preparedWith = CopyOnWriteArrayList<String>()
        private val chapters = mutableSetOf<String>()

        private fun ready() = preparedWith.count { it == loaded }

        @Synchronized private fun lookAt(documentId: String): PrepareProgress? {
            val engine = loaded ?: return null
            if (documentId !in chapters) return PrepareProgress(0, 0, running = false)
            if (ready() < CHAPTER) preparedWith += engine
            return PrepareProgress(ready(), CHAPTER, running = ready() < CHAPTER)
        }

        @Synchronized private fun startChapter(documentId: String): PrepareProgress? {
            if (loaded == null) return null
            chapters += documentId
            return PrepareProgress(ready(), CHAPTER, running = ready() < CHAPTER)
        }

        @Synchronized override fun unload() {
            chapters.clear()
            active().forEach { pauseLocked(it, PauseReason.System) }
            loaded = null
        }

        /** The process is gone without a word, and the app is started again: the jobs are what was saved of them, and nobody knows why they stopped. */
        @Synchronized fun startAgain() {
            active().forEach { pauseLocked(it, PauseReason.System) }
            systemPauseCause.value = emptyMap()
            batteryChoices = BatteryChoices(context, savesBattery)
            publish()
        }

        @Synchronized private fun <T> withJobs(change: () -> T): T {
            if (loaded == null) throw LectriceError(ErrorName.SpeechEngineUnavailable)
            return change().also { runner() }
        }

        @Synchronized private fun look() {
            works()
            publish()
        }

        // As CoreExportRepository.

        private suspend fun withEngine(exportId: String) {
            if (!host().ensureAnyForExport(exports.value.first { it.id == exportId }.engineId)) throw LectriceError(ErrorName.SpeechEngineUnavailable)
        }

        private var batteryChoices = BatteryChoices(context, savesBattery)

        override fun mayUseBattery(exportId: String) = exportId in batteryChoices

        override fun onPhoneChanged(causeOf: (exportId: String) -> SystemPauseCause?) = systemPauseCause.update { it.followPhone(causeOf) }

        override suspend fun refresh() {
            look()
            batteryChoices.keepOnly(exports.value.filter { it.isUnfinished }.mapTo(mutableSetOf()) { it.id })
        }

        override suspend fun pause(exportId: String) {
            synchronized(this) { pauseLocked(exportId, PauseReason.User) }
            batteryChoices.onPausedByUser(exportId)
            refresh()
        }

        override suspend fun resume(exportId: String) {
            batteryChoices.onContinued(exportId)
            queueAgain(exportId)
        }

        private suspend fun queueAgain(exportId: String) {
            withEngine(exportId)
            withJobs {
                if (jobs.getValue(exportId).status == ExportStatus.Paused) {
                    set(exportId) { it.copy(status = ExportStatus.Queued, pausedBy = null, error = null) }
                    queue += exportId
                }
            }
            systemPauseCause.update { it - exportId }
            refresh()
        }

        override suspend fun goOn(exportId: String) {
            runCatching { withEngine(exportId) }.onFailure { systemPauseCause.update { it + (exportId to SystemPauseCause.NoVoice) } }.getOrThrow()
            refresh()
            val export = exports.value.first { it.id == exportId }
            if (export.status == ExportStatus.Paused && export.pausedBy != PauseReason.User) queueAgain(exportId)
        }

        override suspend fun pauseAllForSystem(cause: SystemPauseCause) {
            val paused = runCatching { withJobs { active().onEach { pauseLocked(it, PauseReason.System) } } }.getOrDefault(emptyList())
            systemPauseCause.update { all -> all + paused.associateWith { cause } }
            refresh()
        }

        override suspend fun pauseForSystem(exportId: String, cause: SystemPauseCause) {
            runCatching { withJobs { if (exportId in active()) pauseLocked(exportId, PauseReason.System) } }
            systemPauseCause.update { it + (exportId to cause) }
            refresh()
        }

        companion object {
            const val CHAPTER = 12
            private const val SENTENCES = 100
            private const val PART = 40
        }
    }

    class Settings : SettingsStore by notUsed() {
        override val settings = MutableStateFlow(AppSettings())
        override fun update(change: (AppSettings) -> AppSettings) = settings.update(change)
        fun choose(spec: ModelSpec) = update { it.copy(activeModelId = spec.info.id) }
    }

    private object NoRequests : PrepareStore {
        override fun load() = emptyMap<String, PrepareRequest>()
        override fun save(requests: Map<String, PrepareRequest>) = Unit
    }

    private companion object {
        const val WAIT_NS = 10_000_000_000L
    }
}
