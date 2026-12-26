package app.lectrice.core.playback

import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.VoiceStop

/** Why a sentence can't be heard. */
internal sealed interface SentenceFailure {
    /** Its sound wasn't made, or not found in the audiobook's file. */
    data class OfCore(val name: ErrorName) : SentenceFailure

    /** Its sound is there, and the player can't open it. */
    data object AudioPlaybackFailed : SentenceFailure

    /** The phone's sound output doesn't work. */
    data object SoundOutputFailed : SentenceFailure
}

/** What the player does about a failed sentence. The web page has the same rule; the core's `shared-cases/audio-errors.json` holds both to it. */
internal object PlaybackErrorPolicy {
    /** What can still be done for the same sentence, each once. */
    enum class Cure {
        TryAgain,

        /** Its text or its order may be another one by now. */
        ReadBookAgain,

        DefaultVoice,
    }

    sealed interface Answer {
        data class Try(val cure: Cure) : Answer

        /** Go on with the next sentence, as if this one had been heard to its end. */
        data object LeaveOut : Answer

        data class Stop(val why: VoiceStop) : Answer

        /** No voice model is installed: stop and offer the download. */
        data object VoiceMissing : Answer

        /** Only on the phone: the book's audiobook file can't be read. Stop and say so. */
        data object AudiobookMissing : Answer
    }

    /** [tried]: for this sentence. [leftOut]: how many were left out in a row before it. */
    fun answer(failure: SentenceFailure, fromFile: Boolean, tried: Set<Cure>, leftOut: Int): Answer {
        val name = (failure as? SentenceFailure.OfCore)?.name
        val cure = when (name) {
            ErrorName.SentenceNotFound -> Cure.ReadBookAgain
            ErrorName.VoiceUnknown -> Cure.DefaultVoice
            else -> Cure.TryAgain
        }
        return when {
            // The next sentence would fail, too.
            failure == SentenceFailure.SoundOutputFailed -> Answer.Stop(VoiceStop.NoSound)
            fromFile && (name == ErrorName.FileUnreadable || name == ErrorName.AudiobookUnreadable) -> Answer.AudiobookMissing
            name == ErrorName.ModelMissing -> Answer.VoiceMissing
            name == ErrorName.SpeechEngineUnavailable -> Answer.Stop(VoiceStop.NoVoice)
            cure !in tried -> Answer.Try(cure)
            cure == Cure.DefaultVoice -> Answer.Stop(VoiceStop.NoVoice)
            leftOut + 1 >= MAX_FAILURES_IN_A_ROW -> Answer.Stop(VoiceStop.SentencesFailed)
            else -> Answer.LeaveOut
        }
    }

    private const val MAX_FAILURES_IN_A_ROW = 3
}

/** What was done already about sentences that can't be heard. */
internal class FailuresSoFar {
    private var sentenceId: Int? = null
    private val tried = mutableSetOf<PlaybackErrorPolicy.Cure>()
    private var leftOut = 0

    /** What to do now about [sentenceId]; it counts as done. */
    fun answer(sentenceId: Int?, failure: SentenceFailure, fromFile: Boolean): PlaybackErrorPolicy.Answer {
        if (sentenceId != this.sentenceId) tried.clear()
        this.sentenceId = sentenceId
        val answer = PlaybackErrorPolicy.answer(failure, fromFile, tried, leftOut)
        when (answer) {
            is PlaybackErrorPolicy.Answer.Try -> tried += answer.cure
            PlaybackErrorPolicy.Answer.LeaveOut -> leftOut++
            else -> Unit
        }
        return answer
    }

    /** A sentence was heard to its end. */
    fun endRow() {
        leftOut = 0
    }

    /** The listener asked for something: what failed before is over. */
    fun forget() {
        tried.clear()
        leftOut = 0
    }
}
