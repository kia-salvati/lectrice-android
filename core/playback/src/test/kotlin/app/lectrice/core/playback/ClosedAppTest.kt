package app.lectrice.core.playback

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.os.Build
import android.view.KeyEvent
import androidx.media3.common.Player
import androidx.media3.session.DefaultMediaNotificationProvider
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.ShortPause
import app.lectrice.core.model.SleepTimer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The reading is stopped and the app closed: nobody waits for speech any more. With the session's real service and its card, and a voice that takes its
 * time.
 */
@Config(application = HostApplication::class, shadows = [ServiceOfAndroid::class])
internal class ClosedAppTest : PlayerTest(hasService = true) {
    private val phone by lazy { ServiceOnPhone(context as HostApplication, controller) }

    @Before
    fun aVoice() {
        useVoice("a")
        speech.takes = { SLOW_MS }
        phone
    }

    @After
    fun endService() = phone.end()

    private fun pass(ms: Long) = repeat((ms / TURN_MS).toInt()) {
        passTime(TURN_MS)
        phone.catchUp()
    }

    /** A new place in the book, where nothing is made yet: the player has a sentence or two, and the next one is being made. */
    private fun beginToListen() {
        listenTo("a", FIRST)
        until("the voice") {
            pass(TURN_MS)
            state.status == PlaybackStatus.Playing
        }
        pass(1_000)
    }

    private fun closeApp() = controller.onAppInFront(false)

    private val made get() = speech.spoken.map { it.sentenceId }

    /** Of the sentences after so many: the place where the player goes on. */
    private fun firstAskedFor(before: Int) = speech.asked[before].sentenceId.toInt()

    /** [stop] ends the reading, and only the sentence that is being made then is still made, however long nobody comes back. */
    private fun assertQuietAfter(stop: () -> Unit) {
        val asked = speech.asked.size
        stop()
        pass(LONG_MS)
        assertEquals("sentences asked for afterwards", 0, speech.asked.size - asked)
        assertFalse(state.isPlaying)
    }

    /** The next Play brings them back. */
    private fun assertServiceEnded() {
        assertFalse("the service", phone.isThere)
        assertNull("the card", phone.card)
        assertEquals("the phone's sound output", Player.STATE_IDLE, player.playbackState)
        assertEquals(PlaybackStatus.Paused, state.status)
    }

    private fun playUntilHeard(play: () -> Unit) {
        play()
        until("the voice and the card") {
            pass(TURN_MS)
            state.status == PlaybackStatus.Playing && phone.isInForeground && phone.card != null
        }
    }

    @Test
    fun `stopped in the card with the app closed, nothing more is asked for`() {
        beginToListen()
        closeApp()
        pass(2_000)
        assertQuietAfter { phone.pressInCard("Pause") }
    }

    @Test
    fun `the same on a fast phone`() {
        speech.takes = { FAST_MS }
        beginToListen()
        closeApp()
        assertQuietAfter { phone.pressInCard("Pause") }
    }

    @Test
    fun `stopped and then closed, nothing more is asked for`() {
        beginToListen()
        controller.pause()
        pass(1_000)
        assertQuietAfter(::closeApp)
    }

    @Test
    fun `whatever stops it, nothing more is asked for`() {
        val ways = mapOf(
            "a headset's button" to { phone.pressKey(KeyEvent.KEYCODE_MEDIA_PAUSE) },
            "another app's sound" to ::loseSound,
            "a headset that is pulled out" to ::pullOutHeadset,
        )
        beginToListen()
        closeApp()
        for ((what, stop) in ways) {
            assertQuietAfter(stop)
            assertEquals(what, PlaybackStatus.Paused, state.status)
            controller.jumpTo(checkNotNull(sentence) + 20)
            controller.play()
            until("the voice after $what") {
                pass(TURN_MS)
                state.status == PlaybackStatus.Playing
            }
        }
    }

    /** The sentence that the player waits for from a computer is asked of the phone's own voice as soon as the computer is let go. */
    @Test
    fun `the computer is let go when nobody wants the phone's own voice any more`() {
        runBlocking { engine.computerChanged(withComputer = true) }
        beginToListen()
        val wanted = CopyOnWriteArrayList<Boolean>()
        scope.launch(Dispatchers.Unconfined) { controller.readAhead.modes.drop(1).collect { if (it == AheadMode.Off) wanted += engine.sparesMemory() } }
        for (stopLast in listOf(true, false)) {
            val steps = listOf(::closeApp, { phone.pressInCard("Pause") })
            for (step in if (stopLast) steps else steps.reversed()) {
                step()
                pass(1_000)
            }
            controller.onAppInFront(true)
            playUntilHeard(controller::play)
        }
        assertEquals(listOf(false, false), wanted)
    }

    @Test
    fun `after the sleep timer nothing more is asked for`() {
        beginToListen()
        closeApp()
        controller.setSleepTimer(SleepTimer.Minutes(1, 1_000))
        until("the end of the timer") {
            pass(TURN_MS)
            !state.isPlaying
        }
        assertQuietAfter {}
    }

    @Test
    fun `after a voice that fails nothing more is asked for`() {
        beginToListen()
        closeApp()
        speech.instead = { throw LectriceError(ErrorName.SpeechEngineUnavailable) }
        until("the voice has stopped") {
            pass(TURN_MS)
            state.status == PlaybackStatus.VoiceFailed
        }
        assertQuietAfter {}
    }

    @Test
    fun `with the app open the player fills up its few sentences in a pause`() {
        beginToListen()
        val asked = speech.asked.size
        controller.pause()
        pass(LONG_MS)
        assertTrue("${speech.asked.size - asked} more", speech.asked.size - asked >= 5)
    }

    /** It goes on by itself after the call. */
    @Test
    fun `during a call the player fills them up, too`() {
        beginToListen()
        closeApp()
        val endCall = beginCall()
        val asked = speech.asked.size
        pass(LONG_MS)
        assertTrue("${speech.asked.size - asked} more", speech.asked.size - asked >= 5)
        endCall()
    }

    @Test
    fun `the sentence that is being made then is kept, and Play makes none twice`() {
        beginToListen()
        closeApp()
        phone.pressInCard("Pause")
        pass(LONG_MS)
        assertEquals("all that was asked for", speech.asked.map { it.sentenceId.toInt() }, made)
        val at = checkNotNull(sentence)
        playUntilHeard { phone.pressInCard("Play") }
        until("the next sentences") {
            pass(TURN_MS)
            checkNotNull(sentence) > at + 2
        }
        // The plan begins again at the sentence that is heard, which the core still has.
        val others = made.filter { it != at }
        assertEquals("made twice", others.distinct(), others)
        assertTrue("again ahead", speech.asked.last().planAhead)
    }

    @Test
    fun `back in the app the player fills up its few sentences, and nothing is made ahead`() {
        beginToListen()
        closeApp()
        phone.pressInCard("Pause")
        pass(ShortPause.MS + 1_000)
        val asked = speech.asked.size
        controller.onAppInFront(true)
        pass(LONG_MS)
        val more = speech.asked.drop(asked)
        assertTrue("${more.size} more", more.size >= 3)
        assertFalse(more.any { it.planAhead })
    }

    @Test
    fun `the card is swiped away, and everything ends`() {
        beginToListen()
        closeApp()
        phone.pressInCard("Pause")
        pass(500)
        val at = sentence
        assertQuietAfter(phone::swipeCard)
        assertServiceEnded()
        assertEquals("the place", at, library.places["a"]?.sentenceId)
    }

    @Test
    fun `out of the open apps first, then stopped and swiped away, everything ends, too`() {
        beginToListen()
        closeApp()
        phone.swipeApp()
        pass(3_000)
        assertTrue("it reads on", state.isPlaying && phone.isInForeground)
        assertQuietAfter {
            phone.pressInCard("Pause")
            phone.swipeCard()
        }
        assertServiceEnded()
    }

    @Test
    fun `stopped, then out of the open apps, everything ends`() {
        beginToListen()
        closeApp()
        phone.pressInCard("Pause")
        pass(TURN_MS)
        assertQuietAfter(phone::swipeApp)
        assertServiceEnded()
        assertFalse("the small player", state.wasPlayed)
    }

    @Test
    fun `stopped while an audiobook is read, its file is closed`() {
        settings.sources["a"] = AudioSource.Audiobook
        beginToListen()
        closeApp()
        phone.pressKey(KeyEvent.KEYCODE_MEDIA_STOP)
        pass(LONG_MS)
        assertServiceEnded()
        assertNull(slicers.single().openUri)
    }

    /** Media3's own way leaves the wish to play: it would be silent, and everybody would believe that it reads. */
    @Test
    fun `a stop key while it reads is a pause for everybody`() {
        beginToListen()
        controller.setSleepTimer(SleepTimer.Minutes(30, 30 * 60_000L))
        pass(TURN_MS)
        closeApp()
        assertQuietAfter { phone.pressKey(KeyEvent.KEYCODE_MEDIA_STOP) }
        assertServiceEnded()
        assertEquals("nothing is made ahead", AheadMode.Off, controller.readAhead.modes.value)
        assertEquals("the place", sentence, library.places["a"]?.sentenceId)
        assertTrue("the small player", state.wasPlayed)
        assertTrue("the timer stands still at ${state.sleep}", (state.sleep as SleepTimer.Minutes).remainingMs > 30 * 60_000L - LONG_MS)
        pass(PAUSE_IS_LONG_MS)
        assertEquals("the voice's memory", 1, speech.unloads.get())
    }

    @Test
    fun `after a stop key with the app open Play brings the service and its card back`() {
        beginToListen()
        phone.pressKey(KeyEvent.KEYCODE_MEDIA_STOP)
        pass(1_000)
        assertServiceEnded()
        val at = sentence
        val asked = speech.asked.size
        playUntilHeard(controller::play)
        assertEquals(at, firstAskedFor(asked))
    }

    @Test
    fun `Play on a headset after the swipe goes on at the same place`() {
        beginToListen()
        closeApp()
        phone.pressInCard("Pause")
        phone.swipeCard()
        pass(5_000)
        val at = sentence
        val asked = speech.asked.size
        playUntilHeard { phone.pressKey(KeyEvent.KEYCODE_MEDIA_PLAY) }
        assertEquals("a" to at, state.documentId to firstAskedFor(asked))
    }

    @Test
    fun `a minute after the pause the voice's memory is free and the card can be swiped away, but it is there`() {
        beginToListen()
        closeApp()
        phone.pressInCard("Pause")
        pass(PAUSE_IS_LONG_MS - 5_000)
        assertEquals(0 to true, speech.unloads.get() to phone.isInForeground)
        pass(10_000)
        assertEquals(1 to false, speech.unloads.get() to phone.isInForeground)
        val at = sentence
        assertTrue(phone.isThere && phone.card != null)
        playUntilHeard { phone.pressInCard("Play") }
        assertTrue("$sentence after $at", checkNotNull(sentence) - checkNotNull(at) in 0..1)
        assertEquals("loaded once more", 2, speech.loads.size)
    }

    /** Paused in the card, and then so long in the background that Android has taken the service's start away. The card stands there for the next Play. */
    private fun pausedForMinutes(begin: () -> Unit = ::beginToListen) {
        begin()
        closeApp()
        phone.pressInCard("Pause")
        pass(PAUSE_IS_LONG_MS + 5_000)
        phone.becomeIdle()
        pass(PAUSE_IS_LONG_MS)
        assertTrue("Play in the card brings the reading back", phone.isThere && phone.card != null && !phone.isInForeground)
    }

    /** The app had been closed: nobody but the headset's Play has asked for the service. */
    @Test
    fun `the card also stays when a headset alone has begun the reading`() = pausedForMinutes {
        beginToListen()
        closeApp()
        phone.pressInCard("Pause")
        phone.swipeCard()
        pass(3_000)
        assertServiceEnded()
        playUntilHeard { phone.pressKey(KeyEvent.KEYCODE_MEDIA_PLAY) }
        pass(1_000)
    }

    /** Android tells nobody of the swipe any more, and ends the process. */
    @Test
    fun `out of the open apps minutes after the pause, no card is left behind`() {
        pausedForMinutes()
        phone.swipeApp()
        assertNull(phone.card)
    }

    /** Media3 takes the card away from the service there even when that isn't in the foreground any more. */
    @Test
    fun `nor on Android 11`() = onAndroid(Build.VERSION_CODES.R) {
        pausedForMinutes()
        controller.jumpTo(FIRST + 20)
        pass(1_000)
        assertTrue("the card says where it stands now", phone.card != null)
        phone.swipeApp()
        assertNull(phone.card)
    }

    private fun onAndroid(sdk: Int, test: () -> Unit) {
        val ours = Build.VERSION.SDK_INT
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", sdk)
        try {
            test()
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", ours)
        }
    }

    /** Android waits some seconds for a service in the foreground after such a Play, and then ends the app. */
    private fun playInCardWithNothingToPlay() {
        pausedForMinutes()
        audiobooks.missing += "a"
        controller.setAudioSource("a", AudioSource.Audiobook)
        until("the missing file") { state.audiobookMissing }
        val before = phone.foregroundStarts
        phone.pressInCard("Play")
        pass(3_000)
        assertFalse(state.isPlaying)
        assertTrue("Android waits for it", phone.foregroundStarts > before)
        assertTrue("the card stays", phone.card != null)
    }

    @Test
    fun `Play in the card with nothing to play is answered minutes after the pause`() = playInCardWithNothingToPlay()

    @Test
    fun `it is so on Android 11, too`() = onAndroid(Build.VERSION_CODES.R, ::playInCardWithNothingToPlay)

    @Test
    fun `nor after Play in the card and another pause`() {
        pausedForMinutes()
        playUntilHeard { phone.pressInCard("Play") }
        phone.pressInCard("Pause")
        pass(PAUSE_IS_LONG_MS + 5_000)
        phone.becomeIdle()
        assertTrue(phone.card != null)
        phone.endProcess()
        assertNull(phone.card)
    }

    /** A key that begins nothing: the app has promised Android a notification for it. */
    @Test
    fun `a headset's key minutes after the pause leaves the card where it is`() {
        pausedForMinutes()
        phone.pressKey(KeyEvent.KEYCODE_MEDIA_NEXT)
        pass(5_000)
        assertTrue("the card", phone.card != null)
        assertFalse(state.isPlaying)
        phone.endProcess()
        assertNull(phone.card)
    }

    /** The process lives on for the export, and its service hears of the swipe. */
    @Test
    fun `out of the open apps minutes after the pause beside an export, the reading ends, too`() {
        pausedForMinutes()
        phone.swipeApp(hasOtherWork = true)
        controller.swipedAway()
        pass(1_000)
        assertServiceEnded()
        assertFalse("the small player", state.wasPlayed)
    }

    @Test
    fun `beside an export a book that is read goes on`() {
        beginToListen()
        closeApp()
        controller.swipedAway()
        pass(3_000)
        assertTrue(state.isPlaying && phone.isInForeground)
    }

    @Test
    fun `a card of an earlier run goes when the app is opened, and one of this run stays`() {
        val cards = context.getSystemService(NotificationManager::class.java)
        cards.notify(DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID, Notification.Builder(context, "any").setSmallIcon(android.R.drawable.ic_media_play).build())
        controller.onAppInFront(false)
        assertTrue("only its Play brings the book back", phone.card != null)
        controller.onAppInFront(true)
        assertNull(phone.card)

        pausedForMinutes()
        controller.onAppInFront(true)
        assertTrue(phone.card != null)
    }

    @Test
    fun `after a short pause nothing has to be loaded`() {
        beginToListen()
        closeApp()
        phone.pressInCard("Pause")
        pass(20_000)
        playUntilHeard { phone.pressInCard("Play") }
        pass(PAUSE_IS_LONG_MS * 2)
        assertEquals(1 to 0, speech.loads.size to speech.unloads.get())
    }

    /** Closed a while after the pause: the minute begins with that. */
    @Test
    fun `with the app open the voice stays, and goes a minute after the app is left`() {
        beginToListen()
        controller.pause()
        pass(PAUSE_IS_LONG_MS * 2)
        closeApp()
        pass(PAUSE_IS_LONG_MS - 5_000)
        assertEquals(0, speech.unloads.get())
        pass(10_000)
        assertEquals(1, speech.unloads.get())
    }

    @Test
    fun `an export keeps the voice`() {
        beginToListen()
        engine.acquire()
        closeApp()
        phone.pressInCard("Pause")
        pass(500)
        phone.swipeCard()
        pass(PAUSE_IS_LONG_MS * 6)
        assertEquals(0, speech.unloads.get())
        engine.release()
        pass(PAUSE_IS_LONG_MS + 5_000)
        assertEquals(1, speech.unloads.get())
    }

    @Test
    fun `under a call nothing is let go for minutes`() {
        beginToListen()
        closeApp()
        val endCall = beginCall()
        pass(PAUSE_IS_LONG_MS * 4)
        assertEquals(0 to true, speech.unloads.get() to phone.isInForeground)
        endCall()
        assertTrue(state.isPlaying)
    }

    /** Brought back it would be there for nothing: the reading never goes on by itself. */
    @Test
    fun `Android doesn't bring the service back`() {
        beginToListen()
        assertEquals(Service.START_NOT_STICKY, phone.startMode)
    }

    private companion object {
        const val FIRST = 40
        const val TURN_MS = 100L
        const val LONG_MS = 30_000L
        const val PAUSE_IS_LONG_MS = ShortPause.MS

        /** A Galaxy S10+ makes speech about as fast as it is heard, a Galaxy S26 in a third of that. */
        const val SLOW_MS = SENTENCE_MS * 11 / 10
        const val FAST_MS = SENTENCE_MS * 2 / 5
    }
}
