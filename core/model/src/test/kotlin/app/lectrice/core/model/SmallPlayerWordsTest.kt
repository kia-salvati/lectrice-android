package app.lectrice.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class SmallPlayerWordsTest {
    @Test
    fun `every state has its words`() {
        val expected = mapOf(
            PlaybackStatus.Idle to null,
            PlaybackStatus.VoiceMissing to SmallPlayerWords.Stopped,
            PlaybackStatus.VoiceFailed to SmallPlayerWords.Stopped,
            PlaybackStatus.Paused to SmallPlayerWords.Paused,
            PlaybackStatus.Preparing to SmallPlayerWords.Preparing,
            PlaybackStatus.CatchingUp to SmallPlayerWords.Preparing,
            PlaybackStatus.Playing to SmallPlayerWords.Plays,
            PlaybackStatus.Finished to SmallPlayerWords.Finished,
        )
        assertEquals(expected, PlaybackStatus.entries.associateWith { SmallPlayerWords.of(PlaybackState(status = it)) })
    }

    @Test
    fun `a call only stills the bars, and a file that is gone stops everything`() {
        assertEquals(SmallPlayerWords.InCall, SmallPlayerWords.of(PlaybackState(status = PlaybackStatus.Playing, isInterrupted = true)))
        assertEquals(SmallPlayerWords.Preparing, SmallPlayerWords.of(PlaybackState(status = PlaybackStatus.Preparing, isInterrupted = true)))
        assertEquals(SmallPlayerWords.Stopped, SmallPlayerWords.of(PlaybackState(status = PlaybackStatus.Paused, audiobookMissing = true)))
    }
}
