package app.lectrice.core.playback

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Test
import java.lang.reflect.Proxy

/** Tells its listener what ExoPlayer tells: each value on its own, and only when it changed. */
private class FakePlayer {
    private var state = Player.STATE_IDLE
    private var playWhenReady = false
    private var suppression = Player.PLAYBACK_SUPPRESSION_REASON_NONE
    lateinit var listener: Player.Listener

    val player: Player = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Player::class.java)) { _, method, _ ->
        when (method.name) {
            "getPlayWhenReady" -> playWhenReady
            "getPlaybackState" -> state
            "getPlaybackSuppressionReason" -> suppression
            "isPlaying" -> isPlaying
            else -> error("not asked for: ${method.name}")
        }
    } as Player

    private val isPlaying get() = playWhenReady && state == Player.STATE_READY && suppression == Player.PLAYBACK_SUPPRESSION_REASON_NONE

    fun becomes(state: Int = this.state, playWhenReady: Boolean = this.playWhenReady, suppression: Int = this.suppression) {
        val wasPlaying = isPlaying
        val isStateNew = state != this.state
        val isWishNew = playWhenReady != this.playWhenReady
        val isSuppressionNew = suppression != this.suppression
        this.state = state
        this.playWhenReady = playWhenReady
        this.suppression = suppression
        if (isStateNew) listener.onPlaybackStateChanged(state)
        if (isWishNew) listener.onPlayWhenReadyChanged(playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        if (isSuppressionNew) listener.onPlaybackSuppressionReasonChanged(suppression)
        if (isPlaying != wasPlaying) listener.onIsPlayingChanged(isPlaying)
    }
}

class ReadingWatchTest {
    private val fake = FakePlayer()
    private val told = mutableListOf<Reading>()

    init {
        fake.listener = ReadingWatch(fake.player) { told += it }
    }

    private fun plays() {
        fake.becomes(state = Player.STATE_BUFFERING)
        fake.becomes(playWhenReady = true)
        fake.becomes(state = Player.STATE_READY)
    }

    @Test
    fun `it is under way from the press on, also while the first sentence is made and when the speech falls behind`() {
        fake.becomes(state = Player.STATE_BUFFERING)
        fake.becomes(playWhenReady = true)
        assertEquals(listOf(Reading.UnderWay), told)
        fake.becomes(state = Player.STATE_READY)
        fake.becomes(state = Player.STATE_BUFFERING)
        fake.becomes(state = Player.STATE_READY)
        assertEquals(listOf(Reading.UnderWay), told)
    }

    @Test
    fun `a pause ends it`() {
        plays()
        fake.becomes(playWhenReady = false)
        assertEquals(Reading.Stopped, told.last())
    }

    @Test
    fun `a pause while the first sentence is made ends it`() {
        fake.becomes(state = Player.STATE_BUFFERING)
        fake.becomes(playWhenReady = true)
        fake.becomes(playWhenReady = false)
        assertEquals(listOf(Reading.UnderWay, Reading.Stopped), told)
    }

    @Test
    fun `a pause while the speech has fallen behind ends it`() {
        plays()
        fake.becomes(state = Player.STATE_BUFFERING)
        fake.becomes(playWhenReady = false)
        assertEquals(Reading.Stopped, told.last())
    }

    @Test
    fun `a voice that fails while the player waits for it ends it`() {
        plays()
        fake.becomes(state = Player.STATE_BUFFERING)
        fake.becomes(state = Player.STATE_IDLE)
        fake.becomes(playWhenReady = false)
        assertEquals(Reading.Stopped, told.last())
    }

    @Test
    fun `a call interrupts it, and it goes on after the call`() {
        plays()
        fake.becomes(suppression = Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS)
        fake.becomes(suppression = Player.PLAYBACK_SUPPRESSION_REASON_NONE)
        assertEquals(listOf(Reading.UnderWay, Reading.Interrupted, Reading.UnderWay), told)
    }

    @Test
    fun `a pause during a call ends it, and the end of the call changes nothing`() {
        plays()
        fake.becomes(suppression = Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS)
        fake.becomes(playWhenReady = false)
        fake.becomes(suppression = Player.PLAYBACK_SUPPRESSION_REASON_NONE)
        assertEquals(Reading.Stopped, told.last())
    }

    @Test
    fun `the end of the book ends it`() {
        plays()
        fake.becomes(state = Player.STATE_ENDED)
        fake.becomes(playWhenReady = false)
        assertEquals(Reading.Stopped, told.last())
    }

    @Test
    fun `it is told once`() {
        plays()
        fake.becomes(state = Player.STATE_BUFFERING)
        fake.becomes(state = Player.STATE_READY)
        fake.becomes(playWhenReady = false)
        assertEquals(listOf(Reading.UnderWay, Reading.Stopped), told)
    }
}
