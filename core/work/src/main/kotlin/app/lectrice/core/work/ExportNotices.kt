package app.lectrice.core.work

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import app.lectrice.core.model.AudioExport
import app.lectrice.core.model.SystemPauseCause

/** What became of the work in the background, on the results channel. Each export has a notification of its own. */
internal class ExportNotices(private val context: Context) {
    private val manager: NotificationManager get() = context.getSystemService(NotificationManager::class.java)

    /** False: there is nothing to tell of it. */
    fun tell(export: AudioExport, cause: SystemPauseCause?, isSilent: Boolean): Boolean {
        val (title, text) = exportResult(context.resources, export, cause) ?: return false
        show(export.id, title, text, isSilent)
        return true
    }

    /** Those that are still shown say what holds the exports up now. Without a sound, as it is no news that they are paused. */
    fun renew(exports: List<AudioExport>, causes: Map<String, SystemPauseCause>) {
        val shown = manager.activeNotifications.filter { it.id == NOTIFICATION_ID }.mapTo(mutableSetOf()) { it.tag }
        for (export in exports) if (export.id in shown) causes[export.id]?.let { tell(export, it, isSilent = true) }
    }

    /** [exportId] null: about a voice. */
    fun show(exportId: String?, title: String, text: String?, isSilent: Boolean) {
        val launch = (context.applicationContext as WorkHost).launchIntent()
        val notification = NotificationCompat.Builder(context, BackgroundWorkService.CHANNEL_RESULTS)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setSilent(isSilent)
            .setContentIntent(PendingIntent.getActivity(context, 0, launch, PendingIntent.FLAG_IMMUTABLE))
            .build()
        manager.notify(exportId, NOTIFICATION_ID, notification)
    }

    fun withdraw(exportId: String) = manager.cancel(exportId, NOTIFICATION_ID)

    private companion object {
        /** Beside 41 of [BackgroundWorkService]. */
        const val NOTIFICATION_ID = 42
    }
}
