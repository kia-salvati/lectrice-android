package app.lectrice

import app.lectrice.core.model.AudioExport
import app.lectrice.core.model.Document
import app.lectrice.core.model.ExportStatus
import app.lectrice.core.model.PauseReason
import app.lectrice.core.model.PlaybackSpeed
import app.lectrice.core.model.Voice
import app.lectrice.core.model.VoiceGender
import app.lectrice.core.model.VoiceLanguage
import app.lectrice.feature.reader.ExportBookState
import app.lectrice.feature.reader.ExportFooter
import app.lectrice.feature.reader.ExportMessage
import app.lectrice.feature.reader.ExportPage
import app.lectrice.feature.reader.ExportUiState
import app.lectrice.feature.reader.ProgressKind
import app.lectrice.feature.reader.QualityRow
import app.lectrice.feature.reader.RangeChoice

/** The export page of an invented book, from the choice to the finished file. */
internal object ExportPagesForTests {
    val book = ExportBookState("Another Invented Book", document = Document("b", "Another Invented Book", 30, 1, emptyList(), emptyList(), emptyList(), lastSentenceId = null))

    private val fits = ExportFooter("about 8 h 10 min · about 231 MB", "Takes about 2 h on this phone", "Start export (about 2 h)", fits = true, neededBytes = 480_000_000, freeBytes = 23_400_000_000, canExportPart = false)
    private val noSpace = fits.copy(fits = false, freeBytes = 210_000_000, canExportPart = true)
    private val chapters = List(12) { RangeChoice(it, "${it + 1}. An Invented Chapter", it * 100, it * 100 + 99, "about 40 min · about 19 MB") }

    val choose = ExportUiState(
        ExportPage.Choose,
        voices = listOf(Voice("af_heart", "Heart", VoiceLanguage.EnUs, VoiceGender.Female)),
        voiceId = "af_heart",
        quality = listOf(
            QualityRow("fast", "Fast", "Kokoro 82M v1.0 · made for phones", "In use · 169 MB", installed = true, downloadLabel = null, downloadPercent = null),
            QualityRow("full", "Full quality", "Kokoro 82M v1.0 · original, 32-bit", "Not downloaded", installed = false, downloadLabel = "Download · 326 MB", downloadPercent = null),
        ),
        modelId = "fast",
        footer = fits,
        rangeChoices = chapters,
        rangeTo = 4,
    )

    private val running = AudioExport(
        "e1", "b", "af_heart", PlaybackSpeed.X1, "engine", range = null, rangeLabel = null, "Another Invented Book", ExportStatus.Running, pausedBy = null, assembling = false, error = null, sentencesDone = 42, sentencesTotal = 100,
        partsDone = 20, partsTotal = 49, secondsLeft = 4_200, fileBytes = null, filePath = null, sharedUri = null, waitingForEngine = false, waitingForOtherSpeech = false,
    )

    private val paused = running.copy(status = ExportStatus.Paused)

    private fun progress(kind: ProgressKind, export: AudioExport = running, detail: String = "Part 21 of 49 · about 1 h 10 min left", needed: Long? = null) =
        choose.copy(page = ExportPage.Progress(export, kind, "Heart · Fast · 1×", detail, needed, needed?.let { 210_000_000 }))

    private val done = choose.copy(page = ExportPage.Done(running.copy(status = ExportStatus.Done, sentencesDone = 100, fileBytes = 231_000_000, filePath = "/exports/e1.m4b"), "Heart · Fast · 1×", "8 h 10 min · 231 MB · M4B", saved = false))

    val all: Map<String, ExportUiState> = mapOf(
        "choose" to choose,
        "no-space" to choose.copy(footer = noSpace),
        "part" to choose.copy(page = ExportPage.Part, footer = fits.copy(summary = "Ch. 1–5 · about 3 h 20 min · about 95 MB")),
        "running" to progress(ProgressKind.Running),
        "paused-no-space" to progress(ProgressKind.OutOfSpaceParts, running.copy(status = ExportStatus.Paused, pausedBy = PauseReason.StorageFull), "42 %", needed = 260_000_000),
        "paused-unreadable" to progress(ProgressKind.PausedUnreadable, paused, "42 %"),
        "paused-no-voice" to progress(ProgressKind.PausedNoVoice, paused, "42 %"),
        "paused-android" to progress(ProgressKind.PausedTimeLimit, paused, "42 %"),
        "ready" to done,
        "ready-left-out" to done.copy(page = (done.page as ExportPage.Done).let { it.copy(export = it.export.copy(sentencesLeftOut = 2)) }),
        "ready-message" to done.copy(message = ExportMessage.CantFollowText),
        "gone" to done.copy(page = (done.page as ExportPage.Done).copy(isFileGone = true), isListeningFromFile = true),
    )
}
