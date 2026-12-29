package app.lectrice.core.work

import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.Looper
import app.lectrice.core.data.ModelSpec.Fast
import app.lectrice.core.model.ExportStatus
import app.lectrice.core.model.WhyPaused
import app.lectrice.core.model.whyPaused
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import java.time.Duration

/** "Continue now" at an export that is paused to save battery: the battery saver, or a low battery without the charger. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TwoExportsTest.App::class)
class ContinueNowTest {
    private val app = RuntimeEnvironment.getApplication() as TwoExportsTest.App
    private val core get() = app.core

    @After
    fun end() = app.scope.cancel()

    private fun until(what: String, isDone: () -> Boolean) {
        val deadline = System.nanoTime() + WAIT_NS
        while (!isDone()) {
            check(System.nanoTime() < deadline) { "no $what: ${core.exports.value.map { "${it.id} ${it.status} ${it.pausedBy} ${it.sentencesDone}" }}, ${core.systemPauseCause.value}" }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            Thread.sleep(5)
        }
    }

    /** Some looks of the service. */
    private fun letTimePass() = repeat(60) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        Thread.sleep(3)
    }

    private fun service(): ServiceController<BackgroundWorkService> = Robolectric.buildService(BackgroundWorkService::class.java, Intent()).create().startCommand(0, 1)

    private fun ServiceController<BackgroundWorkService>.untilItEnds() = until("end") { shadowOf(get()).isStoppedBySelf }

    private fun export(id: String) = core.exports.value.single { it.id == id }

    private fun why(id: String): WhyPaused? = export(id).whyPaused(core.systemPauseCause.value[id])

    private fun phoneIs(hot: Boolean = false, savingBattery: Boolean = false) {
        app.isHot = hot
        app.savesBattery = savingBattery
        app.workCenter.onPhoneChanged()
    }

    private fun continueNow(id: String) = runBlocking { core.resume(id) }

    private fun assertRunsOn(id: String) {
        val before = export(id).sentencesDone
        until("progress of $id") { export(id).sentencesDone > before + 2 }
        assertEquals(ExportStatus.Running, export(id).status)
    }

    /** What the notification about [id] says, if it is there. */
    private fun told(id: String): String? =
        app.getSystemService(NotificationManager::class.java).activeNotifications.singleOrNull { it.tag == id }?.notification?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()

    /** The phone saves battery, "1" was paused for that, and its user has continued it. */
    private fun continuedOnLowBattery(): ServiceController<BackgroundWorkService> {
        core.isSlow = true
        phoneIs(savingBattery = true)
        core.start("1", Fast)
        service().untilItEnds()
        assertEquals(WhyPaused.Battery, why("1"))
        continueNow("1")
        return service().also { assertRunsOn("1") }
    }

    @Test
    fun `it is made to its end while the phone saves battery`() {
        val service = continuedOnLowBattery()
        core.isSlow = false
        service.untilItEnds()
        assertEquals(listOf("1"), core.finished)
        assertEquals("not paused once more", listOf("1", "1"), core.begun)
    }

    @Test
    fun `the battery saver that comes on again doesn't pause it`() {
        continuedOnLowBattery()
        phoneIs()
        letTimePass()
        phoneIs(savingBattery = true)
        assertRunsOn("1")
        assertEquals(2, core.begun.size)
    }

    @Test
    fun `nor after the app was ended and started again`() {
        continuedOnLowBattery().destroy()
        core.startAgain()
        assertEquals(WhyPaused.System, why("1"))
        app.workCenter.onAppForeground()
        until("the export") { export("1").status == ExportStatus.Running }
        val service = service()
        assertRunsOn("1")
        core.isSlow = false
        service.untilItEnds()
        assertEquals(listOf("1"), core.finished)
        assertEquals("once after the start", 3, core.begun.size)
    }

    /** The page says "Paused by Android" then, and nobody has looked at the battery yet. */
    @Test
    fun `one press is enough right after a new start, too`() {
        core.isSlow = true
        core.start("1", Fast)
        core.startAgain()
        phoneIs(savingBattery = true)
        assertEquals(WhyPaused.System, why("1"))
        continueNow("1")
        service()
        assertRunsOn("1")
        assertEquals(2, core.begun.size)
    }

    @Test
    fun `one press is enough after his own pause, too`() {
        core.isSlow = true
        core.start("1", Fast)
        runBlocking { core.pause("1") }
        phoneIs(savingBattery = true)
        continueNow("1")
        service()
        assertRunsOn("1")
        assertEquals(2, core.begun.size)
    }

    /** It is paused for the heat at once, but he has said it about the battery. */
    @Test
    fun `it counts for the battery also when it is pressed on a hot phone`() {
        core.isSlow = true
        core.start("1", Fast)
        runBlocking { core.pause("1") }
        phoneIs(hot = true, savingBattery = true)
        continueNow("1")
        service().untilItEnds()
        assertEquals(WhyPaused.Heat, why("1"))
        phoneIs(savingBattery = true)
        app.workCenter.onPhoneCalm()
        until("the export") { export("1").status == ExportStatus.Running }
        service()
        assertRunsOn("1")
    }

    @Test
    fun `another export that comes later is paused as always, and this one runs on`() {
        continuedOnLowBattery()
        core.start("2", Fast)
        until("the pause") { why("2") == WhyPaused.Battery }
        assertRunsOn("1")
        assertEquals(listOf("1", "1"), core.begun)
    }

    @Test
    fun `its user's own pause ends the choice`() {
        val service = continuedOnLowBattery()
        runBlocking { core.pause("1") }
        service.untilItEnds()
        assertEquals(WhyPaused.ByHand, why("1"))
        phoneIs()
        continueNow("1")
        phoneIs(savingBattery = true)
        service().untilItEnds()
        assertEquals("he hasn't said it about the battery since", WhyPaused.Battery, why("1"))
    }

    @Test
    fun `heat pauses it all the same, and when that is over it goes on by itself though the phone still saves battery`() {
        val service = continuedOnLowBattery()
        core.start("2", Fast)
        until("the pause") { why("2") == WhyPaused.Battery }
        phoneIs(hot = true, savingBattery = true)
        service.untilItEnds()
        assertEquals(listOf(WhyPaused.Heat, WhyPaused.Heat), listOf("1", "2").map(::why))
        app.workCenter.onAppForeground()
        letTimePass()
        assertEquals("opening the app cools no phone", WhyPaused.Heat, why("1"))

        phoneIs(savingBattery = true)
        app.workCenter.onPhoneCalm()
        until("the export") { export("1").status == ExportStatus.Running }
        service()
        assertRunsOn("1")
        assertEquals(WhyPaused.Battery, why("2"))
    }

    @Test
    fun `the reason is always the one that holds it up now, and the notification that is still there says it, too`() {
        core.start("1", Fast)
        phoneIs(savingBattery = true)
        service().untilItEnds()
        assertEquals(WhyPaused.Battery to "Saving battery. It continues while charging.", why("1") to told("1"))
        phoneIs(hot = true, savingBattery = true)
        assertEquals("hot wins", WhyPaused.Heat to "The phone is hot. It continues when it cools down.", why("1") to told("1"))
        phoneIs(savingBattery = true)
        assertEquals("he can continue it again", WhyPaused.Battery to "Saving battery. It continues while charging.", why("1") to told("1"))
        phoneIs()
        assertEquals("until it goes on in a moment", WhyPaused.Battery, why("1"))

        app.getSystemService(NotificationManager::class.java).cancelAll()
        phoneIs(hot = true)
        assertEquals("one that was swiped away doesn't come back", null, told("1"))
    }

    @Test
    fun `pressed while the phone saves no battery it says nothing about that`() {
        core.isSlow = true
        core.start("1", Fast)
        runBlocking { core.pause("1") }
        continueNow("1")
        phoneIs(savingBattery = true)
        service().untilItEnds()
        assertEquals(WhyPaused.Battery, why("1"))
        assertTrue(!core.mayUseBattery("1"))
    }

    @Test
    fun `a finished export leaves nothing behind`() {
        val service = continuedOnLowBattery()
        assertTrue(core.mayUseBattery("1"))
        core.isSlow = false
        service.untilItEnds()
        runBlocking { core.refresh() }
        assertTrue(!core.mayUseBattery("1"))
    }

    private companion object {
        const val WAIT_NS = 10_000_000_000L
    }
}
