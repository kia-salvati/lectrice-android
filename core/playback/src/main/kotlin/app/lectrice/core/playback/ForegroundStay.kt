package app.lectrice.core.playback

import android.os.Build
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSessionService
import app.lectrice.core.model.ShortPause

/** How long the service stays in the foreground after a pause: its card can't be swiped away meanwhile, and Android keeps the app in memory. */
@UnstableApi
internal object ForegroundStay {
    /**
     * As long as a pause counts as short, if every Play may bring it back. On Android 12 only the card's own button and a media key may: a lock
     * screen that asks the session itself would start the reading, but not the foreground, and Android could end it in the middle of the book.
     */
    fun afterPauseMs(sdk: Int): Long =
        if (sdk in Build.VERSION_CODES.S..Build.VERSION_CODES.S_V2) MediaSessionService.DEFAULT_FOREGROUND_SERVICE_TIMEOUT_MS else ShortPause.MS
}
