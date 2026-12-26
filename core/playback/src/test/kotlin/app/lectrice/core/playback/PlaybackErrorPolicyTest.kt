package app.lectrice.core.playback

import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.VoiceStop
import app.lectrice.core.playback.PlaybackErrorPolicy.Answer
import app.lectrice.core.playback.PlaybackErrorPolicy.Cure
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlaybackErrorPolicyTest {
    private fun cureOf(name: String): Cure = Cure.entries.single { it.name.replaceFirstChar(Char::lowercase) == name }

    @Test
    fun `the rule is the one of the shared cases`() {
        for (case in sharedCases("audio-errors.json").cases()) {
            val name = case.getString("failure")
            val failure = when (name) {
                "AudioPlaybackFailed" -> SentenceFailure.AudioPlaybackFailed
                "SoundOutputFailed" -> SentenceFailure.SoundOutputFailed
                else -> SentenceFailure.OfCore(ErrorName.valueOf(name))
            }
            val expected = when (val does = case.getString("does")) {
                "leaveOut" -> Answer.LeaveOut
                "stop" -> when (case.getString("says")) {
                    "voiceStopped" -> Answer.Stop(VoiceStop.SentencesFailed)
                    "noSound" -> Answer.Stop(VoiceStop.NoSound)
                    // The phone tells a model that isn't there from one that doesn't work.
                    else -> if (name == "ModelMissing") Answer.VoiceMissing else Answer.Stop(VoiceStop.NoVoice)
                }
                else -> Answer.Try(cureOf(does))
            }
            val tried = case.getJSONArray("tried").strings().map(::cureOf).toSet()
            assertEquals(case.getString("name"), expected, PlaybackErrorPolicy.answer(failure, fromFile = false, tried, case.getInt("leftOut")))
        }
    }

    @Test
    fun `only here - an audiobook file that can't be read stops at once`() {
        for (name in listOf(ErrorName.FileUnreadable, ErrorName.AudiobookUnreadable)) {
            val answers = listOf(true, false).map { fromFile -> PlaybackErrorPolicy.answer(SentenceFailure.OfCore(name), fromFile, emptySet(), leftOut = 0) }
            assertEquals(listOf(Answer.AudiobookMissing, Answer.Try(Cure.TryAgain)), answers)
        }
    }
}
