package app.lectrice.core.work

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat

/** Says that a PDF couldn't be added while the app was off the screen. Without the file's name: a notification can be read by others. */
internal class ImportFailureNotice(private val context: Context) {
    private val manager: NotificationManager get() = context.getSystemService(NotificationManager::class.java)

    /** One notification for all of them; it counts those that it already stands for. */
    fun show() {
        BackgroundWorkService.createChannels(context)
        val shown = manager.activeNotifications.firstOrNull { it.id == NOTIFICATION_ID }?.notification?.number ?: 0
        val count = shown + 1
        val launch = (context.applicationContext as WorkHost).launchIntent()
        val notification = NotificationCompat.Builder(context, BackgroundWorkService.CHANNEL_RESULTS)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(context.resources.getQuantityString(R.plurals.work_import_failed, count, count))
            .setContentText(context.getString(R.string.work_import_failed_hint))
            .setNumber(count)
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(context, 0, launch, PendingIntent.FLAG_IMMUTABLE))
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    fun withdraw() = manager.cancel(NOTIFICATION_ID)

    internal companion object {
        /** Beside 41 and 42 of [BackgroundWorkService]. */
        const val NOTIFICATION_ID = 43
    }
}
