package app.lectrice.core.designsystem

import androidx.annotation.StringRes
import app.lectrice.core.model.PauseStyle

/** Its name, wherever it is chosen or told. */
val PauseStyle.label: Int
    @StringRes get() = when (this) {
        PauseStyle.Short -> R.string.pauses_short
        PauseStyle.Natural -> R.string.pauses_natural
        PauseStyle.Long -> R.string.pauses_long
    }
