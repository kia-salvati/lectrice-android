package app.lectrice.core.playback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import app.lectrice.core.data.Log
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** The application gives the service its process-wide controller. */
interface PlaybackHost {
    @get:UnstableApi
    val playbackController: Media3PlaybackController
}

/**
 * The media session around the controller's player (file 09 §3.1): lock screen, notification, Now Bar, Bluetooth and
 * headset buttons. Media3's default notification; next/previous = one sentence; no seeking inside a sentence.
 */
@UnstableApi
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val card by lazy { MediaCard(this) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val handler = Handler(Looper.getMainLooper())
    private var promisePending = false

    private val controller: Media3PlaybackController get() = (application as PlaybackHost).playbackController

    override fun onCreate() {
        super.onCreate()
        controller.isServiceThere = true
        setMediaNotificationProvider(card)
        val launch = packageManager.getLaunchIntentForPackage(packageName)?.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val builder = MediaSession.Builder(this, SentencePlayer(controller.player, controller::prepareToPlay, controller::onPausePressed, controller::previous, ::endListening)).setCallback(callback)
        if (launch != null) builder.setSessionActivity(PendingIntent.getActivity(this, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        session = builder.build()
        setForegroundServiceTimeoutMs(ForegroundStay.afterPauseMs(Build.VERSION.SDK_INT))
        setListener(object : Listener {
            override fun onForegroundServiceStartNotAllowedException() = Log.w(SCOPE, "foreground refused, it reads without")
        })
    }

    private val callback = object : MediaSession.Callback {
        /** Media3's default accepts every app; see [ControllerPolicy]. */
        override fun onConnect(mediaSession: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val caller = ControllerPolicy.Caller(
                sameApp = controller.uid == Process.myUid(),
                trusted = controller.isTrusted,
                car = mediaSession.isAutomotiveController(controller) || mediaSession.isAutoCompanionController(controller),
                packageVerified = controller.isPackageNameVerified,
            )
            return when (ControllerPolicy.access(caller)) {
                ControllerPolicy.Access.Full -> super.onConnect(mediaSession, controller)
                ControllerPolicy.Access.Limited -> MediaSession.ConnectionResult.AcceptedResultBuilder(mediaSession, controller)
                    .setAvailablePlayerCommands(
                        MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                            .removeAll(Player.COMMAND_GET_TIMELINE, Player.COMMAND_CHANGE_MEDIA_ITEMS, Player.COMMAND_SET_MEDIA_ITEM)
                            .build(),
                    )
                    .build()
                ControllerPolicy.Access.Refused -> {
                    Log.w(SCOPE, "media controller refused uid=${controller.uid} version=${controller.controllerVersion}")
                    MediaSession.ConnectionResult.reject()
                }
            }
        }

        override fun onPlaybackResumption(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val result = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            scope.launch {
                val resumed = runCatching { this@PlaybackService.controller.bringBack() }.getOrDefault(false)
                val player = this@PlaybackService.controller.player
                if (!resumed || player.mediaItemCount == 0) {
                    Log.i(SCOPE, "playback resumption: nothing to resume")
                    result.setException(UnsupportedOperationException("no last book"))
                    return@launch
                }
                Log.i(SCOPE, "playback resumption items=${player.mediaItemCount} index=${player.currentMediaItemIndex} forPlayback=$isForPlayback")
                result.set(MediaSession.MediaItemsWithStartPosition((0 until player.mediaItemCount).map(player::getMediaItemAt), player.currentMediaItemIndex, 0))
            }
            return result
        }
    }

    override fun onUpdateNotificationAsync(session: MediaSession, startInForegroundRequired: Boolean): ListenableFuture<Void?> =
        card.keepWithService(startInForegroundRequired) { super.onUpdateNotificationAsync(session, startInForegroundRequired) }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /**
     * Media3 handles the intent; what it leaves unanswered is settled by [ForegroundPromise]. Not sticky, as Media3 has it: after the end of the
     * process Android would bring the service back, and nothing would be read in it.
     */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent == null) return START_NOT_STICKY
        when (ForegroundPromise.answer(inForeground(), mediaKey = intent.action == Intent.ACTION_MEDIA_BUTTON)) {
            ForegroundPromise.Answer.Nothing -> Unit
            ForegroundPromise.Answer.KeepIfStillIdle -> {
                promisePending = true
                handler.postDelayed(::keepPendingPromise, ForegroundPromise.MEDIA_KEY_GRACE_MS)
            }
            ForegroundPromise.Answer.KeepAndStop -> {
                Log.w(SCOPE, "start with nothing to play: ended startId=$startId")
                keepForegroundPromise()
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    private fun inForeground(): Boolean = foregroundServiceType != ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE

    private fun keepPendingPromise() {
        if (!promisePending) return
        promisePending = false
        if (!inForeground()) keepForegroundPromise()
    }

    /**
     * Enters the foreground and leaves it at once, with the card if there is one: another notification would take its place. Else with one that is
     * gone before Android would show it.
     */
    private fun keepForegroundPromise() {
        try {
            if (!card.tieAgain()) showForAMoment()
        } catch (error: IllegalStateException) {
            // Android 12+ refuses a foreground start from the background; asking still counts as the answer.
            Log.w(SCOPE, "foreground start refused: ${error.javaClass.simpleName}")
        }
    }

    private fun showForAMoment() {
        val channel = NotificationChannel(
            DefaultMediaNotificationProvider.DEFAULT_CHANNEL_ID,
            getString(DefaultMediaNotificationProvider.DEFAULT_CHANNEL_NAME_RESOURCE_ID),
            NotificationManager.IMPORTANCE_LOW,
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val notification = Notification.Builder(this, channel.id).setSmallIcon(androidx.media3.session.R.drawable.media3_notification_small_icon).build()
        startForeground(PROMISE_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    /** While a book is read (also during a call) it goes on without the app's window. Otherwise everything ends, not only after Media3's 10 minutes. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (controller.isGoingOn()) return
        pauseAllPlayersAndStopSelf()
        controller.onSwipedAway()
    }

    /** The card was swiped away, or a stop key was pressed. Media3 alone would stop the player and keep the service and what is connected to it. */
    private fun endListening() {
        pauseAllPlayersAndStopSelf()
        controller.endSession()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        keepPendingPromise()
        session?.release()
        session = null
        controller.isServiceThere = false
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val SCOPE = "PlaybackService"

        /** Not Media3's own notification id (1001), so its notification is never replaced. */
        const val PROMISE_NOTIFICATION_ID = 1002
    }
}
