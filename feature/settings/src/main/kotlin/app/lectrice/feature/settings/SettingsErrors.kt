package app.lectrice.feature.settings

import androidx.annotation.StringRes
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.UnsavedFile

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

/** Why, and what became of the file. */
internal fun BackupStep.NotSaved.messages(): List<Int> = listOfNotNull(
    when {
        !isMade -> R.string.backup_error_make
        name == ErrorName.RequestCancelled -> R.string.backup_error_cancelled
        else -> name.backupMessage(BackupTask.Save)
    },
    when (file) {
        UnsavedFile.Gone -> null
        UnsavedFile.Unchanged -> R.string.backup_file_unchanged
        UnsavedFile.Kept -> R.string.backup_file_kept
    },
)

@StringRes
internal fun ErrorName.wordsMessage(): Int = if (this == ErrorName.StorageFull) R.string.words_refused_full else R.string.words_refused

@StringRes
internal fun BackupTask.failedTitle(): Int = when (this) {
    BackupTask.Open -> R.string.backup_not_opened_title
    BackupTask.ForgetWaiting -> R.string.backup_not_forgotten_title
    BackupTask.Save, BackupTask.SaveOlder, BackupTask.Restore -> R.string.backup_not_saved_title
}

@StringRes
internal fun ErrorName.backupMessage(task: BackupTask): Int = when (task) {
    BackupTask.Save, BackupTask.SaveOlder -> if (this == ErrorName.StorageFull) R.string.backup_error_storage_full else R.string.backup_error_storage
    BackupTask.Open -> when (this) {
        ErrorName.BackupInvalid -> R.string.backup_error_invalid
        ErrorName.BackupTooNew -> R.string.backup_error_too_new
        ErrorName.FileUnreadable -> R.string.backup_error_unreadable
        else -> R.string.backup_error_open
    }
    BackupTask.Restore -> if (this == ErrorName.StorageFull) R.string.backup_error_restore_full else R.string.backup_error_restore
    BackupTask.ForgetWaiting -> R.string.backup_error_forget
}
