package app.lectrice.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class WhyPausedTest {
    private val paused = AudioExport(
        id = "e", documentId = "d", voiceId = "af_heart", speed = PlaybackSpeed.X1, engineId = "engine", range = null, rangeLabel = null,
        title = "Invented", status = ExportStatus.Paused, pausedBy = PauseReason.User, assembling = false, error = null, sentencesDone = 1,
        sentencesTotal = 2, partsDone = 0, partsTotal = 1, secondsLeft = null, fileBytes = null, filePath = null, sharedUri = null,
        waitingForEngine = false, waitingForOtherSpeech = false,
    )

    @Test
    fun `a pause by hand and one after three unreadable sentences are not the same`() {
        assertEquals(WhyPaused.ByHand, paused.whyPaused(null))
        assertEquals(WhyPaused.Unreadable, paused.copy(error = ErrorName.SpeechSynthesisFailed).whyPaused(null))
        assertEquals("what paused it before counts no more", WhyPaused.ByHand, paused.copy(error = ErrorName.SpeechEngineUnavailable).whyPaused(SystemPauseCause.NoVoice))
    }

    @Test
    fun `a voice that is gone is the same, whoever noticed it`() {
        assertEquals(WhyPaused.NoVoice, paused.copy(pausedBy = PauseReason.EngineSwitch, error = ErrorName.SpeechEngineUnavailable).whyPaused(null))
        assertEquals(WhyPaused.NoVoice, paused.copy(pausedBy = PauseReason.System).whyPaused(SystemPauseCause.NoVoice))
    }

    @Test
    fun `one that isn't paused waits for a listener, or for the one that is being made`() {
        val queued = paused.copy(status = ExportStatus.Queued, pausedBy = null)
        val other = queued.copy(id = "other", status = ExportStatus.Running)
        assertEquals("its turn comes in a moment", null, queued.whyWaiting(listOf(queued)))
        assertEquals(WhyWaiting.Listener, queued.copy(waitingForEngine = true).whyWaiting(listOf(queued)))
        assertEquals(WhyWaiting.OtherExport, queued.whyWaiting(listOf(other, queued)))
        assertEquals("nobody has to listen for that", WhyWaiting.OtherExport, queued.copy(waitingForEngine = true).whyWaiting(listOf(other, queued)))
        assertEquals(null, other.whyWaiting(listOf(other, queued)))
        assertEquals(WhyWaiting.Listener, other.copy(waitingForOtherSpeech = true).whyWaiting(listOf(other, queued)))
        assertEquals(null, paused.copy(waitingForEngine = true).whyWaiting(listOf(paused, other)))
    }

    @Test
    fun `only a paused export has a reason`() {
        for (status in ExportStatus.entries - ExportStatus.Paused) assertEquals("$status", null, paused.copy(status = status).whyPaused(SystemPauseCause.Heat))
    }
}
