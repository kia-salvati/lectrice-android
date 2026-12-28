package app.lectrice.core.work

import android.content.res.Resources
import androidx.annotation.StringRes
import app.lectrice.core.model.AudioExport
import app.lectrice.core.model.ExportStatus
import app.lectrice.core.model.SystemPauseCause
import app.lectrice.core.model.WhyPaused
import app.lectrice.core.model.whyPaused

/** The title and the text of the notification about an export that ended or stands still; null while it is being made, and after a cancel. */
internal fun exportResult(resources: Resources, export: AudioExport, cause: SystemPauseCause?): Pair<String, String?>? {
    val title = when (export.status) {
        ExportStatus.Done -> R.string.work_export_ready
        ExportStatus.Failed -> R.string.work_export_failed
        ExportStatus.Paused -> R.string.work_export_paused
        ExportStatus.Queued, ExportStatus.Running, ExportStatus.Cancelled -> return null
    }
    val text = when {
        export.status == ExportStatus.Done && export.sentencesLeftOut > 0 -> resources.getQuantityString(R.plurals.work_export_left_out, export.sentencesLeftOut, export.sentencesLeftOut)
        else -> export.whyPaused(cause)?.words?.let(resources::getString)
    }
    return resources.getString(title, export.title) to text
}

/** Null where nothing needs to be said: who pressed Pause knows it. */
private val WhyPaused.words: Int?
    @StringRes get() = when (this) {
        WhyPaused.ByHand -> null
        WhyPaused.Unreadable -> R.string.work_export_unreadable
        WhyPaused.StorageFull -> R.string.work_export_storage_full
        WhyPaused.NoVoice, WhyPaused.OtherModel -> R.string.work_export_no_voice
        WhyPaused.Heat -> R.string.work_export_heat
        WhyPaused.Battery -> R.string.work_export_battery
        WhyPaused.System -> R.string.work_export_system
    }
