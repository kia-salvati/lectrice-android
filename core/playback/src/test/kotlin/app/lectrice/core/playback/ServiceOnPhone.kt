package app.lectrice.core.playback

import android.app.Application
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.os.Binder
import android.service.notification.StatusBarNotification
import android.view.KeyEvent
import androidx.media3.session.MediaSessionService
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController

internal class HostApplication : Application(), PlaybackHost {
    override lateinit var playbackController: Media3PlaybackController
}

/** What Android does around the service and its card: it hands over what is pressed, and ends the service once nobody has started it or holds on to it. */
internal class ServiceOnPhone(private val app: HostApplication, controller: Media3PlaybackController) {
    private val name = ComponentName(app, PlaybackService::class.java)
    private val android = shadowOf(app)
    private var service: ServiceController<PlaybackService>? = null
    private var starts = 0
    private var isStarted = false

    /** What the service has answered to its last start: whether Android brings it back after the process was ended. */
    var startMode: Int? = null
        private set

    val isThere: Boolean get() = service != null

    val isInForeground: Boolean get() = service?.get()?.let(::shadowOf)?.run { lastForegroundNotification != null && !isForegroundStopped } == true

    /** The media card, unless it is gone. */
    val card: StatusBarNotification? get() = app.getSystemService(NotificationManager::class.java).activeNotifications.singleOrNull()

    init {
        app.playbackController = controller
        android.setComponentNameAndServiceForBindService(name, object : Binder() {
            override fun queryLocalInterface(descriptor: String) = running().get().onBind(Intent(MediaSessionService.SERVICE_INTERFACE))?.queryLocalInterface(descriptor)
        })
    }

    /** It begins with the first one who starts it or holds on to it. */
    private fun running(): ServiceController<PlaybackService> = service ?: Robolectric.buildService(PlaybackService::class.java).create().also { service = it }

    /** Whatever was asked of Android since. */
    fun catchUp() {
        generateSequence(android::getNextStartedService).filter { it.component == name }.forEach(::start)
        val running = service ?: return
        if (shadowOf(running.get()).isStoppedBySelf) isStarted = false
        if (!isStarted && android.boundServiceConnections.isEmpty()) end()
    }

    private fun start(intent: Intent) {
        isStarted = true
        startMode = running().get().onStartCommand(intent, 0, ++starts)
    }

    fun end() {
        service?.destroy()
        service = null
    }

    private fun press(pending: PendingIntent) = start(shadowOf(pending).savedIntent)

    fun pressInCard(button: String) = press(checkNotNull(card).notification.actions.single { it.title == button }.actionIntent)

    /** Where Android tells the app of it: not on every phone. */
    fun swipeCard() = press(checkNotNull(card).notification.deleteIntent)

    /** Of a headset, a car or a watch. */
    fun pressKey(code: Int) = start(Intent(Intent.ACTION_MEDIA_BUTTON).setComponent(name).putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, code)))

    /** Out of the list of open apps. */
    fun swipeApp() = checkNotNull(service).get().onTaskRemoved(Intent())
}
