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

/** "F11 A": the two lines in Settings. [onSave] and [onRestore] open the system's dialogs. */
@Composable
internal fun BackupSection(step: BackupStep, onSave: () -> Unit, onRestore: () -> Unit) {
    val busy = (step as? BackupStep.Busy)?.task
    SectionHeader(stringResource(R.string.backup_title))
    BackupLine(R.string.backup_save, R.string.backup_save_sub, isBusy = busy == BackupTask.Save, isEnabled = busy == null, onSave)
    Divider(inset = LectriceTheme.space.l)
    BackupLine(R.string.backup_restore, R.string.backup_restore_sub, isBusy = busy == BackupTask.Open, isEnabled = busy == null, onRestore)
}

@Composable
private fun BackupLine(title: Int, subtitle: Int, isBusy: Boolean, isEnabled: Boolean, onClick: () -> Unit) {
    ListRow(stringResource(title), subtitle = stringResource(subtitle), onClick = if (isEnabled) onClick else null, trailing = { if (isBusy) Spinner(size = LectriceTheme.size.icon) else ChevronRight() })
}

/** What a backup led to, over the whole page. */
@Composable
internal fun BackupDialogs(step: BackupStep, actions: BackupActions) {
    if (step == BackupStep.Idle || step is BackupStep.Busy) return
    BackHandler(onBack = actions::dismiss)
    when (step) {
        BackupStep.Idle, is BackupStep.Busy -> Unit
        is BackupStep.Saved -> Result(stringResource(R.string.backup_saved_title), savedLines(step.backup), actions::dismiss)
        is BackupStep.Failed -> Result(
            stringResource(if (step.task == BackupTask.Save) R.string.backup_not_saved_title else R.string.backup_not_opened_title),
            listOf(stringResource(step.name.backupMessage(step.task))),
            actions::dismiss,
        )
        is BackupStep.Asking -> RestoreQuestion(step, actions)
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
    if (summary.booksHere + summary.booksMissing == 0) stringResource(R.string.backup_books_none) else null,
    count(R.plurals.backup_books_damaged, summary.booksSkipped),
)

/** What it came to. A line only where it says something. */
@Composable
private fun reportLines(report: RestoreReport): List<String> = listOfNotNull(
    count(R.plurals.backup_report_failed, report.booksFailed),
    count(R.plurals.backup_report_updated, report.booksUpdated),
    count(R.plurals.backup_report_unchanged, report.booksUnchanged),
    count(R.plurals.backup_report_waiting, report.booksWaiting),
    if (report.openBookKeptPlace) stringResource(R.string.backup_report_open_book) else null,
    if (report.settings != null) stringResource(R.string.backup_report_settings) else null,
    count(R.plurals.backup_report_bookmarks_left_out, report.bookmarksLeftOut),
    count(R.plurals.backup_report_left_out, report.booksLeftOut),
    count(R.plurals.backup_books_damaged, report.booksSkipped),
)

/** Null for none. */
@Composable
private fun count(text: Int, number: Int): String? = if (number > 0) pluralStringResource(text, number, number) else null

private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.UK)
