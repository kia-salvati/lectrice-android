package app.lectrice.core.data

import app.lectrice.core.model.BackupDevice
import app.lectrice.core.model.BackupPage
import app.lectrice.core.model.BackupSettings
import app.lectrice.core.model.BackupSummary
import app.lectrice.core.model.Block
import app.lectrice.core.model.BlockKind
import app.lectrice.core.model.Bookmark
import app.lectrice.core.model.Correction
import app.lectrice.core.model.CorrectionExample
import app.lectrice.core.model.CorrectionKind
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.Document
import app.lectrice.core.model.DamagedBook
import app.lectrice.core.model.DocumentOverview
import app.lectrice.core.model.DocumentSummary
import app.lectrice.core.model.DocumentUsage
import app.lectrice.core.model.FigureImage
import app.lectrice.core.model.PageImage
import app.lectrice.core.model.PageLabel
import app.lectrice.core.model.PauseStyle
import app.lectrice.core.model.ReadingLength
import app.lectrice.core.model.ReadingParts
import app.lectrice.core.model.ReadingProgress
import app.lectrice.core.model.RestoreReport
import app.lectrice.core.model.SavedBackup
import app.lectrice.core.model.SearchMatch
import app.lectrice.core.model.SearchPage
import app.lectrice.core.model.Sentence
import app.lectrice.core.model.StorageUsage
import app.lectrice.core.model.SummaryPage
import app.lectrice.core.model.TocEntry
import app.lectrice.core.model.Voice
import app.lectrice.core.model.VoiceGender
import app.lectrice.core.model.VoiceLanguage
import uniffi.lectrice_ffi.BackupDeviceRecord
import uniffi.lectrice_ffi.BackupPageRecord
import uniffi.lectrice_ffi.BackupSettingsRecord
import uniffi.lectrice_ffi.BackupSummaryRecord
import uniffi.lectrice_ffi.BlockRecord
import uniffi.lectrice_ffi.BookmarkRecord
import uniffi.lectrice_ffi.CorrectionKindRecord
import uniffi.lectrice_ffi.CorrectionRecord
import uniffi.lectrice_ffi.DamagedBookRecord
import uniffi.lectrice_ffi.DocumentOverviewRecord
import uniffi.lectrice_ffi.DocumentRecord
import uniffi.lectrice_ffi.DocumentSummaryRecord
import uniffi.lectrice_ffi.MadeBackupRecord
import uniffi.lectrice_ffi.PageImageRecord
import uniffi.lectrice_ffi.PauseStyleRecord
import uniffi.lectrice_ffi.ReadingLengthRecord
import uniffi.lectrice_ffi.ReadingProgressRecord
import uniffi.lectrice_ffi.RestoreReportRecord
import uniffi.lectrice_ffi.SearchMatchRecord
import uniffi.lectrice_ffi.SearchPageRecord
import uniffi.lectrice_ffi.SentenceRecord
import uniffi.lectrice_ffi.StorageUsageRecord
import uniffi.lectrice_ffi.VoiceRecord
import uniffi.lectrice_ffi.BlockKind as RecordKind
import uniffi.lectrice_ffi.ReadAloudRecord
import uniffi.lectrice_ffi.SummaryPage as RecordPage
import uniffi.lectrice_ffi.VoiceGender as RecordGender
import uniffi.lectrice_ffi.VoiceLanguage as RecordLanguage

/** uniffi records → core:model types. The only place that knows both. */
internal object Mappers {
    fun document(record: DocumentRecord) = Document(
        id = record.id,
        title = record.title,
        pageCount = record.pageCount.toInt(),
        cleanerVersion = record.cleanerVersion.toInt(),
        pages = record.pages.map { PageLabel(it.index.toInt(), it.label) },
        toc = record.toc.map { TocEntry(it.id.toInt(), it.title, it.level.toInt(), it.sentenceId.toInt(), it.pageIndex.toInt()) },
        blocks = record.blocks.map(::block),
        lastSentenceId = record.lastSentenceId?.toInt(),
        listenedAtMs = record.listenedAtEpochMs,
    )

    private fun block(record: BlockRecord) = Block(
        id = record.id.toInt(),
        kind = kind(record.kind),
        level = record.level?.toInt(),
        pageIndex = record.pageIndex.toInt(),
        spoken = record.spoken,
        text = record.text,
        sentences = record.sentences.map(::sentence),
        cue = record.cue?.let(::sentence),
        image = record.image?.let { FigureImage(it.id, it.width.toInt(), it.height.toInt(), it.columnShare) },
    )

    private fun sentence(record: SentenceRecord) = Sentence(record.id.toInt(), record.text, record.pageIndex.toInt())

    private fun kind(kind: RecordKind) = when (kind) {
        RecordKind.HEADING -> BlockKind.Heading
        RecordKind.PARAGRAPH -> BlockKind.Paragraph
        RecordKind.LIST_ITEM -> BlockKind.ListItem
        RecordKind.NOTE -> BlockKind.Note
        RecordKind.FOOTNOTE -> BlockKind.Footnote
        RecordKind.CODE -> BlockKind.Code
        RecordKind.TABLE -> BlockKind.Table
        RecordKind.CAPTION -> BlockKind.Caption
        RecordKind.FIGURE -> BlockKind.Figure
    }

    fun summary(record: DocumentSummaryRecord) = DocumentSummary(
        id = record.id,
        title = record.title,
        sourceFileName = record.sourceFileName,
        pageCount = record.pageCount.toInt(),
        sentenceCount = record.sentenceCount.toInt(),
        addedAtEpochS = record.addedAtEpochS,
        lastOpenedAtEpochS = record.lastOpenedAtEpochS,
        lastSentenceId = record.lastSentenceId?.toInt(),
        pdfTitle = record.pdfTitle,
        listenedAtMs = record.listenedAtEpochMs,
        reading = record.reading?.let(::reading),
    )

    private fun reading(record: ReadingProgressRecord) = ReadingProgress(
        isFinished = record.isFinished,
        left = record.left.run { ReadingParts(length(text), length(cues), length(skipped), length(footnotes)) },
    )

    private fun length(record: ReadingLengthRecord) =
        ReadingLength(record.chars.toLong(), record.sentenceBreaks.toLong(), record.paragraphBreaks.toLong(), record.titleBreaks.toLong())

    fun overview(record: DocumentOverviewRecord) = DocumentOverview(summary(record.summary), record.isOutdated)

    fun damagedBook(record: DamagedBookRecord) = DamagedBook(record.id, record.title, record.sourceFileName)

    fun page(record: RecordPage) = SummaryPage(record.items.map(::summary), record.total.toInt(), record.limit.toInt(), record.offset.toInt())

    fun storage(record: StorageUsageRecord) = StorageUsage(
        libraryDocuments = record.libraryDocuments.toInt(),
        libraryBytes = record.libraryBytes.toLong(),
        cacheBytes = record.cacheBytes.toLong(),
        cacheCapBytes = record.cacheCapBytes.toLong(),
        exportFiles = record.exportFiles.toInt(),
        exportBytes = record.exportBytes.toLong(),
        exportPartsBytes = record.exportPartsBytes.toLong(),
        documents = record.documents.map { DocumentUsage(it.documentId, it.libraryBytes.toLong(), it.cacheBytes.toLong()) },
    )

    fun voice(record: VoiceRecord) = Voice(
        id = record.id,
        name = record.name,
        language = if (record.language == RecordLanguage.EN_US) VoiceLanguage.EnUs else VoiceLanguage.EnGb,
        gender = if (record.gender == RecordGender.FEMALE) VoiceGender.Female else VoiceGender.Male,
    )

    fun correction(record: CorrectionRecord) = Correction(
        id = record.id,
        kind = if (record.kind == CorrectionKindRecord.WORD) CorrectionKind.Word else CorrectionKind.Rule,
        name = record.name,
        explanation = record.explanation,
        examples = record.examples.map { CorrectionExample(it.written, it.spoken) },
        isOn = record.on,
    )

    fun bookmark(record: BookmarkRecord) = Bookmark(record.sentenceId.toInt(), record.createdAtEpochS, record.note)

    fun searchPage(record: SearchPageRecord) = SearchPage(
        total = record.total.toInt(),
        items = record.items.map(::searchMatch),
        notes = record.notes.map(::searchMatch),
    )

    private fun searchMatch(record: SearchMatchRecord) = SearchMatch(record.sentenceId.toInt(), record.pageIndex.toInt(), record.before, record.matched, record.after)

    fun pageImage(record: PageImageRecord) = PageImage(record.width.toInt(), record.height.toInt(), record.bytes)

    fun savedBackup(record: MadeBackupRecord) = SavedBackup(record.books.toInt(), record.booksLeftOut.toInt(), record.waitingLeftOut.toInt())

    fun backupSummary(record: BackupSummaryRecord) = BackupSummary(
        createdAtEpochS = record.createdAtEpochS,
        device = when (record.device) {
            BackupDeviceRecord.DESKTOP -> BackupDevice.Computer
            BackupDeviceRecord.ANDROID -> BackupDevice.Phone
            BackupDeviceRecord.OTHER -> BackupDevice.Other
        },
        booksHere = record.booksHere.toInt(),
        booksMissing = record.booksMissing.toInt(),
        booksWithNothing = record.booksWithNothing.toInt(),
        booksSkipped = record.booksSkipped.toInt(),
        hasSettings = record.hasSettings,
    )

    fun restoreReport(record: RestoreReportRecord) = RestoreReport(
        booksUpdated = record.booksUpdated.toInt(),
        booksUnchanged = record.booksUnchanged.toInt(),
        booksWaiting = record.booksWaiting.toInt(),
        booksLeftOut = record.booksLeftOut.toInt(),
        booksWithNothing = record.booksWithNothing.toInt(),
        booksSkipped = record.booksSkipped.toInt(),
        booksFailed = record.booksFailed.toInt(),
        bookmarksLeftOut = record.bookmarksLeftOut.toInt(),
        notesLeftOut = record.notesLeftOut.toInt(),
        notesReplaced = record.notesReplaced.toInt(),
        notesNotUsed = record.notesNotUsed.toInt(),
        openBookKeptPlace = record.openBookKeptPlace,
        settings = record.settings?.let(::backupSettings),
    )

    private fun backupSettings(record: BackupSettingsRecord) = BackupSettings(
        voiceId = record.voiceId,
        speedPercent = record.speedPercent?.toInt(),
        readSkipped = record.readSkipped,
        readFootnotes = record.readFootnotes,
        textSize = record.textSize?.toInt(),
        theme = record.theme,
        stepBack = record.stepBack,
        stayAwake = record.stayAwake,
        letterKeys = record.letterKeys,
        page = record.page?.let(::backupPage),
        pauses = record.pauses?.toStyle(),
    )

    private fun backupPage(record: BackupPageRecord) = record.run { BackupPage(paper, letters, lines, spacing, width, quiet, screenOn) }

    fun record(settings: BackupSettings) = BackupSettingsRecord(
        voiceId = settings.voiceId,
        speedPercent = settings.speedPercent?.toUInt(),
        readSkipped = settings.readSkipped,
        readFootnotes = settings.readFootnotes,
        textSize = settings.textSize?.toUInt(),
        theme = settings.theme,
        stepBack = settings.stepBack,
        stayAwake = settings.stayAwake,
        letterKeys = settings.letterKeys,
        page = settings.page?.run { BackupPageRecord(paper, letters, lines, spacing, width, quiet, screenOn) },
        pauses = settings.pauses?.toRecord(),
    )

    private fun PauseStyleRecord.toStyle() = when (this) {
        PauseStyleRecord.SHORT -> PauseStyle.Short
        PauseStyleRecord.NATURAL -> PauseStyle.Natural
        PauseStyleRecord.LONG -> PauseStyle.Long
    }
}

fun ReadAloud.toRecord() = ReadAloudRecord(skippedBlocks = skippedBlocks, footnotes = footnotes)

fun PauseStyle.toRecord() = when (this) {
    PauseStyle.Short -> PauseStyleRecord.SHORT
    PauseStyle.Natural -> PauseStyleRecord.NATURAL
    PauseStyle.Long -> PauseStyleRecord.LONG
}
