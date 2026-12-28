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
        assertEquals(WhyPaused.OtherModel, paused.copy(pausedBy = PauseReason.EngineSwitch).whyPaused(null))
    }

    @Test
    fun `only a paused export has a reason`() {
        for (status in ExportStatus.entries - ExportStatus.Paused) assertEquals("$status", null, paused.copy(status = status).whyPaused(SystemPauseCause.Heat))
    }
}
