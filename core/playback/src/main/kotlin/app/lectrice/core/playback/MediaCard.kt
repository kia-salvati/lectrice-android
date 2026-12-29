package app.lectrice.core.playback

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList

/**
 * The media card, tied to its service for as long as it is shown. Media3 leaves the foreground with STOP_FOREGROUND_DETACH, and the card is an ordinary
 * notification then. A minute later Android doesn't count the service as started any more: when the app is swiped away it tells nobody and ends the
 * process, and the card would stay behind. Left with STOP_FOREGROUND_LEGACY, the foreground leaves the card to the service, and Android itself takes
 * it away with it, however that ends.
 */
@UnstableApi
internal class MediaCard(private val service: Service) : MediaNotification.Provider {
    private val drawing = DefaultMediaNotificationProvider(service)

    /** Null: none is shown. */
    private var shown: MediaNotification? = null

    /** The service is there with the card. Android itself can't be asked: up to 13 its answer stays yes after the service has left the foreground. */
    var isInForeground = false
        private set

    override fun createNotification(
        mediaSession: MediaSession,
        mediaButtonPreferences: ImmutableList<CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        onNotificationChangedCallback: MediaNotification.Provider.Callback,
    ): MediaNotification = drawing.createNotification(mediaSession, mediaButtonPreferences, actionFactory, onNotificationChangedCallback).also { shown = it }

    override fun handleCustomCommand(session: MediaSession, action: String, extras: Bundle): Boolean = drawing.handleCustomCommand(session, action, extras)

    override fun getNotificationChannelInfo(): MediaNotification.Provider.NotificationChannelInfo = drawing.notificationChannelInfo

    /** Around each [update] of Media3, which draws the card anew or takes it away, all of it before it returns. */
    fun <T> keepWithService(isForeground: Boolean, update: () -> T): T {
        shown = null
        isInForeground = isForeground
        if (isForeground) return update()
        // Android 12 and later detach the card only while the service is in the foreground, so what Media3 asks for after this changes nothing.
        service.stopForeground(Service.STOP_FOREGROUND_LEGACY)
        // Android 10 and 11 detach it at any time, and let a service come to the foreground at any time.
        return update().also { if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) shown?.let(::tie) }
    }

    fun onForegroundRefused() {
        isInForeground = false
    }

    /** Into the foreground and out again. False: no card is shown. Throws [IllegalStateException] where Android refuses it. */
    fun tieAgain(): Boolean = shown?.let(::tie) != null

    private fun tie(card: MediaNotification) {
        service.startForeground(card.notificationId, card.notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        service.stopForeground(Service.STOP_FOREGROUND_LEGACY)
    }

    companion object {
        /** One of an earlier run of the app, whose service is gone. */
        fun clearOld(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID)
    }
}
