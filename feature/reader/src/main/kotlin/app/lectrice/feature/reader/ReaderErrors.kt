package app.lectrice.feature.reader

import androidx.annotation.StringRes
import app.lectrice.core.model.ErrorName

/** The reader's words for a failed audiobook link. */
@StringRes
internal fun ErrorName.audiobookMessage(): Int = when (this) {
    ErrorName.AudiobookUnreadable -> R.string.reader_snack_audiobook_unreadable
    ErrorName.AudiobookOtherBook -> R.string.reader_snack_audiobook_other_book
    ErrorName.AudiobookNotLectrice -> R.string.reader_snack_audiobook_not_lectrice
    else -> R.string.reader_snack_audiobook_failed
}

/** The export page's words for a failed export. */
@StringRes
internal fun ErrorName.exportMessage(): Int = when (this) {
    ErrorName.StorageFull -> R.string.export_snack_storage_full
    ErrorName.VoiceUnknown -> R.string.export_snack_voice_unknown
    ErrorName.SpeechEngineUnavailable -> R.string.export_snack_no_voice
    ErrorName.DocumentDamaged -> R.string.reader_snack_book_damaged
    else -> R.string.reader_failed
}

/** What a page of the PDF that isn't shown leaves the reader with. */
@StringRes
internal fun ErrorName.pageMessage(): Int = when (this) {
    ErrorName.PdfReadFailed, ErrorName.PdfTooComplex -> R.string.page_error_not_safe
    // The book was read from this PDF and has this page, so what is damaged is the copy that Lectrice keeps.
    ErrorName.PdfInvalid, ErrorName.PageNotFound -> R.string.page_error_damaged
    ErrorName.PdfEncrypted -> R.string.page_error_locked
    ErrorName.DocumentNotFound -> R.string.page_error_no_copy
    ErrorName.DocumentDamaged -> R.string.reader_snack_book_damaged
    ErrorName.PdfReaderMissing -> R.string.page_error_reader_missing
    ErrorName.NotEnoughMemory -> R.string.page_error_memory
    else -> R.string.page_error_other
}

/** False when the same request can't end differently: something else has to be done first. */
internal fun ErrorName.canTryPageAgain(): Boolean = when (this) {
    ErrorName.PdfInvalid, ErrorName.PageNotFound, ErrorName.PdfEncrypted, ErrorName.DocumentNotFound, ErrorName.DocumentDamaged, ErrorName.PdfReaderMissing -> false
    else -> true
}

@StringRes
internal fun ErrorName.noteMessage(): Int = when (this) {
    ErrorName.TooManyBookmarks -> R.string.bookmark_error_full
    ErrorName.DocumentDamaged -> R.string.reader_snack_book_damaged
    ErrorName.StorageFull -> R.string.note_error_space
    else -> R.string.note_error_other
}

@StringRes
internal fun ErrorName.bookmarkMessage(): Int = when (this) {
    ErrorName.TooManyBookmarks -> R.string.bookmark_error_full
    ErrorName.DocumentDamaged -> R.string.reader_snack_book_damaged
    ErrorName.StorageFull -> R.string.bookmark_error_space
    else -> R.string.bookmark_error_other
}
