package app.lectrice.feature.settings

import androidx.annotation.StringRes
import app.lectrice.core.model.ErrorName

// `StorageFull` is not mapped here: its message carries the missing bytes, so the screens build it themselves.

/** The title of the failed-import sheet, when the error has one. */
@StringRes
internal fun ErrorName.importFailedTitle(): Int? = when (this) {
    ErrorName.ModelChecksumMismatch -> R.string.import_failed_title
    else -> null
}

@StringRes
internal fun ErrorName.importFailedBody(): Int = when (this) {
    ErrorName.FileUnreadable -> R.string.import_unreadable
    ErrorName.ModelChecksumMismatch -> R.string.import_failed_body
    else -> R.string.import_install_failed
}

@StringRes
internal fun ErrorName.downloadFailedMessage(): Int = when (this) {
    ErrorName.ModelChecksumMismatch -> R.string.download_damaged
    ErrorName.ModelDownloadFailed -> R.string.download_failed
    // Everything else happens after the last byte (ModelInstaller.install).
    else -> R.string.download_install_failed
}

@StringRes
internal fun ErrorName.backupMessage(task: BackupTask): Int = when (task) {
    BackupTask.Save -> if (this == ErrorName.StorageFull) R.string.backup_error_storage_full else R.string.backup_error_storage
    BackupTask.Open -> when (this) {
        ErrorName.BackupInvalid -> R.string.backup_error_invalid
        ErrorName.BackupTooNew -> R.string.backup_error_too_new
        ErrorName.FileUnreadable -> R.string.backup_error_unreadable
        else -> R.string.backup_error_open
    }
    BackupTask.Restore -> if (this == ErrorName.StorageFull) R.string.backup_error_restore_full else R.string.backup_error_restore
}
