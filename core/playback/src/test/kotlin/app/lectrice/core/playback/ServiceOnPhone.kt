package app.lectrice.core.playback

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.service.notification.StatusBarNotification
import android.view.KeyEvent
import androidx.media3.session.MediaSessionService
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowService

internal class HostApplication : Application(), PlaybackHost {
    override lateinit var playbackController: Media3PlaybackController
}

/**
 * What becomes of the notification of a service in the foreground, as `ActiveServices` of Android 12 and later has it: only leaving the foreground can
 * detach it, and one with another number takes its place. Robolectric detaches it at any time, as Android 10 and 11 do.
 */
@Implements(Service::class)
internal class ServiceOfAndroid : ShadowService() {
    private var isInForeground = false

    /** How often it has kept the promise of a foreground start. */
    var foregroundStarts = 0
        private set

    @Implementation
    override fun startForeground(id: Int, notification: Notification, foregroundServiceType: Int) {
        if (isLastForegroundNotificationAttached && lastForegroundNotificationId != id) cancel(lastForegroundNotificationId)
        super.startForeground(id, notification, foregroundServiceType)
        isInForeground = true
        foregroundStarts++
    }

    /** Up to Android 13 it stays what it was when the service leaves the foreground. */
    @Implementation
    override fun getForegroundServiceType(): Int =
        if (isInForeground || Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) super.getForegroundServiceType() else ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE

    @Implementation
    override fun stopForeground(notificationBehavior: Int) {
        if (isInForeground || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) super.stopForeground(notificationBehavior)
        isInForeground = false
    }

    /** The process is gone, and the service with it. */
    fun bringDown() {
        if (isLastForegroundNotificationAttached) cancel(lastForegroundNotificationId)
    }

    private fun cancel(id: Int) = RuntimeEnvironment.getApplication().getSystemService(NotificationManager::class.java).cancel(id)
}

/** What Android does around the service and its card: it hands over what is pressed, and ends the service once nobody has started it or holds on to it. */
internal class ServiceOnPhone(private val app: HostApplication, controller: Media3PlaybackController) {
    private val name = ComponentName(app, PlaybackService::class.java)
    private val android = shadowOf(app)
    private var service: ServiceController<PlaybackService>? = null

    /** Its process is gone. Here it would still be in the way of the next test's session. */
    private var ended: ServiceController<PlaybackService>? = null
    private var starts = 0
    private var isStarted = false

    /** What the service has answered to its last start: whether Android brings it back after the process was ended. */
    var startMode: Int? = null
        private set

    val isThere: Boolean get() = service != null

    val isInForeground: Boolean get() = service?.get()?.let(::shadowOf)?.run { lastForegroundNotification != null && !isForegroundStopped } == true

    val foregroundStarts: Int get() = (shadowOf(checkNotNull(service).get()) as ServiceOfAndroid).foregroundStarts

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
        listOfNotNull(service, ended).forEach { it.destroy() }
        service = null
        ended = null
    }

    private fun press(pending: PendingIntent) = start(shadowOf(pending).savedIntent)

    fun pressInCard(button: String) = press(checkNotNull(card).notification.actions.single { it.title == button }.actionIntent)

    /** Where Android tells the app of it: not on every phone. */
    fun swipeCard() = press(checkNotNull(card).notification.deleteIntent)

    /** Of a headset, a car or a watch. */
    fun pressKey(code: Int) = start(Intent(Intent.ACTION_MEDIA_BUTTON).setComponent(name).putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, code)))

    /** The app has been in the background for a minute, and nothing of it is in the foreground: what was started counts as started no more. */
    fun becomeIdle() {
        if (!isInForeground) isStarted = false
        catchUp()
    }

    /** Out of the list of open apps: only a service that somebody has started hears of it. Without a foreground service the process is ended then. */
    fun swipeApp(hasOtherWork: Boolean = false) {
        if (isStarted) checkNotNull(service).get().onTaskRemoved(Intent()) else if (!hasOtherWork) endProcess()
    }

    /** Without a word to anybody in it. */
    fun endProcess() {
        service?.get()?.let { (shadowOf(it) as ServiceOfAndroid).bringDown() }
        ended = service
        service = null
    }
}
