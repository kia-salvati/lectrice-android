package app.lectrice.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import app.lectrice.core.designsystem.LectriceIcons
import app.lectrice.core.model.AudiobookKind
import app.lectrice.core.model.AudiobookMode
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.ReadAloud

/** Typed reader labels to the screen's words. */
@Composable
internal fun PrepareSummary.text(): String = when (this) {
    PrepareSummary.Off -> stringResource(R.string.prepare_off)
    PrepareSummary.WaitsForCharger -> stringResource(R.string.prepare_waits_for_charger)
    PrepareSummary.WaitsForVoice -> stringResource(R.string.prepare_waits_for_voice)
    PrepareSummary.Stopped -> stringResource(R.string.prepare_stopped)
    is PrepareSummary.Preparing -> computer?.let { stringResource(R.string.prepare_running_on, it, percent) } ?: stringResource(R.string.prepare_running, percent)
    is PrepareSummary.Ready -> stringResource(R.string.prepare_ready_up_to, upTo)
}

/** "2 h 41 min · Heart · made at 1.5× · from this phone" */
@Composable
internal fun AudiobookUi.detailText(): String {
    val origin = stringResource(if (kind == AudiobookKind.OwnExport) R.string.audiobook_from_this_phone else R.string.audiobook_imported)
    val made = madeAt?.let { stringResource(R.string.audiobook_made_at, it) }
    return listOfNotNull(duration, voiceName, made, origin).joinToString(" · ")
}

@Composable
internal fun AudiobookUi.followsText(): String = stringResource(
    when (mode) {
        AudiobookMode.Sentences -> R.string.audiobook_follows_sentences
        AudiobookMode.Chapters -> R.string.audiobook_follows_chapters
        AudiobookMode.Unaligned -> R.string.audiobook_follows_nothing
    },
)

@Composable
internal fun ExportMessage.text(): String = stringResource(
    when (this) {
        ExportMessage.SavedToAudiobooks -> R.string.export_snack_saved
        ExportMessage.CantFollowText -> R.string.export_snack_cant_follow
        is ExportMessage.Failed -> name.exportMessage()
        is ExportMessage.CopyNotSaved -> when {
            isFileDamaged -> R.string.export_snack_copy_damaged
            name == ErrorName.StorageFull -> R.string.export_snack_storage_full
            else -> R.string.export_snack_copy_failed
        }
    },
)

/** "Back to page 37", for TalkBack. */
@Composable
internal fun BackUi.spokenLabel(): String = stringResource(R.string.reader_back_to_page_a11y, pageLabel)

internal fun bookmarkIcon(isBookmarked: Boolean): ImageVector = if (isBookmarked) LectriceIcons.Bookmark else LectriceIcons.BookmarkBorder

/** For TalkBack, after "Bookmark this sentence". */
@Composable
internal fun bookmarkState(isBookmarked: Boolean): String = stringResource(if (isBookmarked) R.string.bookmark_on else R.string.bookmark_off)

@Composable
internal fun BookmarkNotice.text(): String = stringResource(
    when (this) {
        BookmarkNotice.Added -> R.string.bookmark_on
        BookmarkNotice.Deleted -> R.string.bookmark_deleted
        BookmarkNotice.Restored -> R.string.bookmark_restored
    },
)

/** "Footnotes on · code and tables off" */
@Composable
internal fun ReadAloud.summary(): String = stringResource(
    when {
        footnotes && skippedBlocks -> R.string.sheet_read_aloud_both
        footnotes -> R.string.sheet_read_aloud_footnotes
        skippedBlocks -> R.string.sheet_read_aloud_code
        else -> R.string.sheet_read_aloud_none
    },
)
