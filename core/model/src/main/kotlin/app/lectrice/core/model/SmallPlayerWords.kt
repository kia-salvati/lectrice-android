package app.lectrice.core.model

/** What the small player says of the heard book. */
enum class SmallPlayerWords {
    Plays,

    /** Like [Plays], but a phone call has the sound for now. */
    InCall,
    Paused,
    Preparing,
    Finished,

    /** The voice or the audiobook file is gone. */
    Stopped;

    companion object {
        /** Null: there is no book. */
        fun of(state: PlaybackState): SmallPlayerWords? = when {
            state.audiobookMissing -> Stopped
            else -> when (state.status) {
                PlaybackStatus.Idle -> null
                PlaybackStatus.VoiceMissing, PlaybackStatus.VoiceFailed -> Stopped
                PlaybackStatus.Paused -> Paused
                PlaybackStatus.Preparing, PlaybackStatus.CatchingUp -> Preparing
                PlaybackStatus.Playing -> if (state.isInterrupted) InCall else Plays
                PlaybackStatus.Finished -> Finished
            }
        }
    }
}
