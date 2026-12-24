package app.lectrice.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import app.lectrice.core.designsystem.CheckboxRow
import app.lectrice.core.designsystem.ChevronRight
import app.lectrice.core.designsystem.Divider
import app.lectrice.core.designsystem.LectriceDialog
import app.lectrice.core.designsystem.LectriceTextButton
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.designsystem.ListRow
import app.lectrice.core.designsystem.SectionHeader
import app.lectrice.core.designsystem.Spinner
import app.lectrice.core.designsystem.Text
import app.lectrice.core.model.BackupDevice
import app.lectrice.core.model.BackupSummary
import app.lectrice.core.model.RestoreReport
import app.lectrice.core.model.SavedBackup
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The system's dialogs that Backup starts with. */
class BackupPickers(val onSave: () -> Unit, val onRestore: () -> Unit, val onSaveOlder: () -> Unit)

/** "F11 A": the two lines in Settings, one more while a failed save's older backup is kept in the app, and one while books wait for their PDF. */
@Composable
internal fun BackupSection(step: BackupStep, hasOlder: Boolean, waitingBooks: Int, pickers: BackupPickers, actions: BackupActions) {
    val busy = step as? BackupStep.Busy
    val onCancel = actions::cancel
    SectionHeader(stringResource(R.string.backup_title))
    BackupLine(R.string.backup_save, R.string.backup_save_sub, busy, BackupTask.Save, onCancel, pickers.onSave)
    Divider(inset = LectriceTheme.space.l)
    if (hasOlder) {
        BackupLine(R.string.backup_save_older, R.string.backup_save_older_sub, busy, BackupTask.SaveOlder, onCancel, pickers.onSaveOlder)
        Divider(inset = LectriceTheme.space.l)
    }
    BackupLine(R.string.backup_restore, R.string.backup_restore_sub, busy, BackupTask.Open, onCancel, pickers.onRestore)
    if (waitingBooks > 0) {
        Divider(inset = LectriceTheme.space.l)
        ListRow(
            pluralStringResource(R.plurals.backup_waiting, waitingBooks, waitingBooks),
            trailing = { LectriceTextButton(stringResource(R.string.backup_forget), actions::askToForget, enabled = busy == null) },
        )
    }
}

/** [task]: the one this line shows while it runs. */
@Composable
private fun BackupLine(title: Int, subtitle: Int, busy: BackupStep.Busy?, task: BackupTask, onCancel: () -> Unit, onClick: () -> Unit) {
    val isBusy = busy != null && busy.task == task
    ListRow(
        stringResource(title),
        subtitle = stringResource(subtitle),
        onClick = if (busy == null) onClick else null,
        extra = if (isBusy) ({ CancelLine(busy.isCancelling, onCancel) }) else null,
        trailing = { if (isBusy) Spinner(size = LectriceTheme.size.icon) else ChevronRight() },
    )
}

@Composable
private fun CancelLine(isCancelling: Boolean, onCancel: () -> Unit) {
    LectriceTextButton(stringResource(if (isCancelling) R.string.backup_cancelling else R.string.common_cancel), onCancel, enabled = !isCancelling)
}

/** What a backup led to, over the whole page. */
@Composable
internal fun BackupDialogs(step: BackupStep, actions: BackupActions) {
    if (step == BackupStep.Idle || step is BackupStep.Busy) return
    BackHandler(onBack = actions::dismiss)
    when (step) {
        BackupStep.Idle, is BackupStep.Busy -> Unit
        is BackupStep.Saved -> Result(stringResource(R.string.backup_saved_title), savedLines(step.backup), actions::dismiss)
        BackupStep.OlderSaved -> Result(stringResource(R.string.backup_older_saved_title), listOf(stringResource(R.string.backup_older_saved)), actions::dismiss)
        is BackupStep.Failed -> Result(
            stringResource(step.task.failedTitle()),
            listOf(stringResource(step.name.backupMessage(step.task))),
            actions::dismiss,
        )
        is BackupStep.NotSaved -> Result(stringResource(R.string.backup_not_saved_title), step.messages().map { stringResource(it) }, actions::dismiss)
        is BackupStep.Asking -> RestoreQuestion(step, actions)
        is BackupStep.AskingToForget -> ForgetQuestion(step.books, actions)
        is BackupStep.Restored -> Result(
            stringResource(if (step.report.booksFailed > 0) R.string.backup_restored_partly_title else R.string.backup_restored_title),
            reportLines(step.report).ifEmpty { listOf(stringResource(R.string.backup_restored_nothing)) },
            actions::dismiss,
        )
    }
}

@Composable
private fun Result(title: String, lines: List<String>, onDone: () -> Unit) {
    LectriceDialog(title, body = null, onDismiss = onDone, extra = { Lines(lines) }) { LectriceTextButton(stringResource(R.string.common_ok), onDone) }
}

@Composable
private fun RestoreQuestion(asked: BackupStep.Asking, actions: BackupActions) {
    val summary = asked.summary
    var withSettings by rememberSaveable { mutableStateOf(true) }
    LectriceDialog(
        stringResource(R.string.backup_ask_title),
        body = madeText(summary),
        onDismiss = actions::dismiss,
        extra = {
            Lines(summaryLines(summary), Modifier.padding(top = LectriceTheme.space.m))
            Text(stringResource(R.string.backup_ask_rules), Modifier.padding(top = LectriceTheme.space.m), style = LectriceTheme.type.bodyS, color = LectriceTheme.colors.fg2)
            if (summary.hasSettings) {
                CheckboxRow(withSettings, stringResource(R.string.backup_ask_settings), { if (!asked.isRestoring) withSettings = it }, Modifier.padding(top = LectriceTheme.space.s))
            }
            asked.problem?.let { name ->
                Text(stringResource(name.backupMessage(BackupTask.Restore)), Modifier.padding(top = LectriceTheme.space.m).semantics { liveRegion = LiveRegionMode.Assertive }, style = LectriceTheme.type.bodyS, color = LectriceTheme.colors.errFg)
            }
        },
    ) {
        LectriceTextButton(stringResource(R.string.common_cancel), actions::dismiss, enabled = !asked.isRestoring)
        LectriceTextButton(stringResource(if (asked.isRestoring) R.string.backup_restoring else R.string.backup_ask_restore), { actions.restore(withSettings) }, enabled = !asked.isRestoring)
    }
}

@Composable
private fun ForgetQuestion(books: Int, actions: BackupActions) {
    LectriceDialog(
        pluralStringResource(R.plurals.backup_forget_title, books, books),
        body = pluralStringResource(R.plurals.backup_forget_body, books, books),
        onDismiss = actions::dismiss,
    ) {
        LectriceTextButton(stringResource(R.string.common_cancel), actions::dismiss)
        LectriceTextButton(stringResource(R.string.backup_forget), actions::forgetWaiting, color = LectriceTheme.colors.errFg)
    }
}

/** One thing a line. The dots are for the eye only. */
@Composable
private fun Lines(lines: List<String>, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(LectriceTheme.space.s)) {
        lines.forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(LectriceTheme.space.s)) {
                if (lines.size > 1) Text("•", Modifier.clearAndSetSemantics { })
                Text(line)
            }
        }
    }
}

@Composable
private fun savedLines(backup: SavedBackup): List<String> = listOfNotNull(
    if (backup.books == 0 && backup.booksLeftOut == 0) stringResource(R.string.backup_saved_empty) else count(R.plurals.backup_saved_books, backup.books),
    count(R.plurals.backup_saved_books_left_out, backup.booksLeftOut),
    count(R.plurals.backup_saved_waiting_left_out, backup.waitingLeftOut),
)

/** "Made on 23 December 2026 on a phone." */
@Composable
private fun madeText(summary: BackupSummary): String {
    val day = DAY.format(Instant.ofEpochSecond(summary.createdAtEpochS).atZone(ZoneId.systemDefault()))
    return stringResource(
        when (summary.device) {
            BackupDevice.Computer -> R.string.backup_made_computer
            BackupDevice.Phone -> R.string.backup_made_phone
            BackupDevice.Other -> R.string.backup_made
        },
        day,
    )
}

/** What a restore would do, before it is done. */
@Composable
private fun summaryLines(summary: BackupSummary): List<String> = listOfNotNull(
    count(R.plurals.backup_books_here, summary.booksHere),
    count(R.plurals.backup_books_missing, summary.booksMissing),
    count(R.plurals.backup_books_with_nothing, summary.booksWithNothing),
    if (summary.booksHere + summary.booksMissing + summary.booksWithNothing == 0) stringResource(R.string.backup_books_none) else null,
    count(R.plurals.backup_books_damaged, summary.booksSkipped),
)

/** What it came to. A line only where it says something. */
@Composable
private fun reportLines(report: RestoreReport): List<String> = listOfNotNull(
    count(R.plurals.backup_report_failed, report.booksFailed),
    count(R.plurals.backup_report_updated, report.booksUpdated),
    count(R.plurals.backup_report_unchanged, report.booksUnchanged),
    count(R.plurals.backup_report_waiting, report.booksWaiting),
    count(R.plurals.backup_report_nothing, report.booksWithNothing),
    if (report.openBookKeptPlace) stringResource(R.string.backup_report_open_book) else null,
    if (report.settings != null) stringResource(R.string.backup_report_settings) else null,
    count(R.plurals.backup_report_bookmarks_left_out, report.bookmarksLeftOut),
    count(R.plurals.backup_report_notes_left_out, report.notesLeftOut),
    count(R.plurals.backup_report_notes_replaced, report.notesReplaced),
    count(R.plurals.backup_report_notes_not_used, report.notesNotUsed),
    count(R.plurals.backup_report_left_out, report.booksLeftOut),
    count(R.plurals.backup_books_damaged, report.booksSkipped),
)

/** Null for none. */
@Composable
private fun count(text: Int, number: Int): String? = if (number > 0) pluralStringResource(text, number, number) else null

private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.UK)
