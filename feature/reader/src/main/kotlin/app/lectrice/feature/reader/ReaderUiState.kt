package app.lectrice.feature.reader

import androidx.annotation.StringRes
import app.lectrice.core.model.AudioSource
import app.lectrice.core.model.AudiobookKind
import app.lectrice.core.model.AudiobookMode
import app.lectrice.core.model.BlockKind
import app.lectrice.core.model.BookmarkState
import app.lectrice.core.model.FigureImage
import app.lectrice.core.model.PageLook
import app.lectrice.core.model.PageLookActions
import app.lectrice.core.model.PageView
import app.lectrice.core.model.PrepareScope
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.PlaybackSpeed
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.VoiceSampleState
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.SleepTimer
import app.lectrice.core.model.StatusPart
import app.lectrice.core.model.TextSize
import app.lectrice.core.model.Voice
import app.lectrice.core.model.VoiceStop

/** A sentence as the reader draws it. */
data class ReaderSentence(val id: Int, val text: String)

/** One reader item (one `LazyColumn` item per block, file 04 §3.1). Built once per open, off the main thread. */
data class ReaderBlock(
    val index: Int,
    val id: Int,
    val kind: BlockKind,
    /** Heading level 1–3 (deeper is drawn as 3). */
    val level: Int,
    val sentences: List<ReaderSentence>,
    /** Code and table text as printed (keeps columns and line breaks). */
    val boxText: String?,
    /** "Code example." / "Table." when the block is read as its cue (read code off). */
    val cue: ReaderSentence?,
    /** Page chips: before the block (code/table), or before a sentence (sentence id → chip). */
    val chipBeforeBlock: PageChip?,
    val chipsBeforeSentence: Map<Int, PageChip>,
    /** Figures only: what to draw. */
    val figure: ReaderFigure? = null,
)

/** A figure as the reader draws it. Without an [image] a short note names [pageLabel] instead. */
data class ReaderFigure(val image: FigureImage?, val caption: String?, val pageLabel: String, val pdfPage: Int)

/** "p. 265"; TalkBack also says "PDF page 279" when [pdfPage] differs from the label. */
data class PageChip(val label: String, val pdfPage: Int)

/** One outline row (file 07 §3.4). */
data class OutlineRow(
    val index: Int,
    val title: String,
    val level: Int,
    val pageLabel: String,
    val sentenceId: Int,
    /** On the current path: accent bar + weight 600. */
    val onPath: Boolean,
)

/** One bookmark in the Chapters sheet. */
data class BookmarkRow(
    val sentenceId: Int,
    /** Shown before [firstWords]. */
    val note: String?,
    /** Of the sentence, or of the code or table whose cue is marked. */
    val firstWords: String,
    val pageLabel: String?,
    /** Deleted a moment ago: the line offers it back. */
    val isDeleted: Boolean,
) {
    /** Without the note, which is private. */
    override fun toString() = "BookmarkRow(sentenceId=$sentenceId, hasNote=${note != null}, isDeleted=$isDeleted)"
}

/** The open sheet of one bookmark. */
data class NoteUi(
    val sentenceId: Int,
    val pageLabel: String,
    /** Of the sentence. */
    val firstWords: String,
    /** As it is kept; null without one. */
    val note: String?,
    val isWriting: Boolean,
    /** In code points ([app.lectrice.core.model.NoteText]). */
    val maxChars: Int,
    /** Why what is typed isn't saved. */
    val problem: ErrorName?,
    /** Another number: the sheet comes up again. */
    val opening: Int,
) {
    /** Without the note, which is private. */
    override fun toString() = "NoteUi(sentenceId=$sentenceId, isWriting=$isWriting, problem=$problem)"
}

/** One place the search found: a chapter's title, or some words around the match, in the text or in a note. */
data class FoundRow(val sentenceId: Int, val before: String, val matched: String, val after: String, val pageLabel: String) {
    /** Without the words, which can be from a note. */
    override fun toString() = "FoundRow(sentenceId=$sentenceId)"
}

/** What the Chapters sheet's field finds. */
data class FindUi(
    val query: String = "",
    /** As the text is compared with it, to mark the words on the page. Empty: nothing is looked for. */
    val foldedQuery: String = "",
    val chapters: List<FoundRow> = emptyList(),
    /** Bookmarks, by their note. */
    val notes: List<FoundRow> = emptyList(),
    val places: List<FoundRow> = emptyList(),
    /** How many places there are in the text; null until the first answer. */
    val total: Int? = null,
    /** There are more than anyone counted. */
    val isCountCut: Boolean = false,
    val isSearching: Boolean = false,
    val isFailed: Boolean = false,
) {
    val isEmpty: Boolean get() = total == 0 && chapters.isEmpty() && notes.isEmpty() && !isSearching
}

/** A sentence to bring into view, whether it is read aloud or not (a caption, a line of code). */
data class LookAt(val blockIndex: Int, val sentenceId: Int)

/** What the pill and the player show about the current place. */
data class PlayerInfo(
    val status: PlaybackStatus,
    val error: ErrorName?,
    val isPlaying: Boolean,
    /** See [app.lectrice.core.model.PlaybackState.isInterrupted]. */
    val isInterrupted: Boolean,
    /** Pill status parts (file 05 §3.2), without the speed and sleep parts (the pill adds them by width). */
    val location: List<StatusPart>,
    /** Pill TalkBack label: "Chapter 7, page 265. Open the Listen view". */
    val locationSpoken: String,
    val speed: PlaybackSpeed,
    val sleep: SleepTimer,
    /** "28 min" while a minutes timer runs; "End of chapter"; null when off. */
    val sleepShort: String?,
    /** "Stops at 23:41" / "Off" / "End of chapter". */
    val sleepSummary: String,
    val bookPercent: Int,
    /** "4 h 12 min left" */
    val bookTimeLeft: String,
    /** Book slider: thumb fraction 0–1 and the buffered fraction ahead of it (core C25). */
    val bookFraction: Float,
    val bufferedFraction: Float,
    /** Slider ticks at chapter starts, as fractions (≤ 60 of them, else empty). */
    val chapterTicks: List<Float>,
    /** "Ch. 7 · 49 %" under the slider. */
    val sliderCaption: String,
    /** Player sheet chapter line. */
    val chapterLineTitle: String,
    val chapterLineDetail: String,
    val hasToc: Boolean,
    val canPreviousSection: Boolean,
    val canNextSection: Boolean,
    val voice: Voice?,
    val readAloud: ReadAloud,
    /** File 23: the book's linked audiobook (the sheet's "Audio" row and the B2 sheet); null when it has none. */
    val audiobook: AudiobookUi? = null,
)

/**
 * File 23 §4, option B of `design/2026-11-13-audiobook-source-options.html`. [active]: the book plays from the file
 * (pill mark, Voice row and "Read code & tables aloud" disabled with "From the audiobook").
 */
data class AudiobookUi(
    val active: Boolean,
    /** "The Long Book – Heart.m4b" */
    val fileName: String,
    /** The detail line is "{duration} · {voiceName} · made at {madeAt} · from this phone|imported" (absent parts left out). */
    val duration: String,
    val voiceName: String?,
    /** The speed the file was made at, when not 1×. */
    val madeAt: String?,
    val kind: AudiobookKind,
    /** How the text follows it: each sentence / chapters (another version of the book) / not at all. */
    val mode: AudiobookMode,
    /** B4: the file can't be read; the Audiobook card shows "File missing" + "Find it again…". */
    val missing: Boolean,
)

/** The Listen view's text and labels (file 06). */
data class ListenInfo(
    val bookTitle: String,
    /** Top bar line 2: the section title, else the chapter title, else "p. 12". */
    val title: String,
    val previous: String?,
    val current: String,
    val next: String?,
    /** Current item is a skipped code/table block: show the R13c card. */
    val currentBlockKind: BlockKind,
    val currentBoxText: String?,
    /** "38 % of chapter 7" */
    val progress: String,
    /** "9 min left" */
    val timeLeft: String,
    /** Chapter progress 0–1 and its section ticks as fractions. */
    val chapterFraction: Float,
    val sectionTicks: List<Float>,
)

/** Why nothing is heard, and what the button that helps is called. */
data class Problem(@StringRes val text: Int, @StringRes val action: Int)

sealed interface ReaderBanner {
    /** Null: the voice goes on. */
    val problem: Problem? get() = null

    /** R9: the voice couldn't start, or has stopped by itself. [lowMemory]: that is why there is no voice. */
    data class VoiceFailed(val lowMemory: Boolean = false, val why: VoiceStop = VoiceStop.NoVoice) : ReaderBanner {
        override val problem: Problem get() = Problem(text, R.string.reader_try_again)

        @get:StringRes
        val text: Int get() = when (why) {
            VoiceStop.NoVoice -> if (lowMemory) R.string.banner_low_memory else R.string.banner_voice_failed
            VoiceStop.SentencesFailed -> R.string.banner_sentences_failed
            VoiceStop.NoSound -> R.string.banner_no_sound
        }
    }

    /** The book plays from an audiobook file that was deleted or moved. The action goes on in speech made on this phone. */
    data object AudiobookMissing : ReaderBanner {
        override val problem: Problem get() = Problem(R.string.banner_audiobook_missing, R.string.audiobook_use_phone_voice)
    }

    /**
     * R7 (file 12 §3.3): slower than the listening speed. [best] = the highest speed that plays smoothly (null: none,
     * no "Set" button); the text says "1× or {best}" when best > 1×, "0.75×" alone, or nothing.
     */
    data class SlowPhone(val speed: PlaybackSpeed, val best: PlaybackSpeed?, val canPrepare: Boolean) : ReaderBanner
}

sealed interface ReaderContent {
    data object Loading : ReaderContent

    /** "Updating this book's text…" (a re-clean after an app update). */
    data object Recleaning : ReaderContent

    data class Failed(val name: ErrorName) : ReaderContent

    data class Ready(
        val title: String,
        val blocks: List<ReaderBlock>,
        val outline: List<OutlineRow>,
        val pageCount: Int,
        /** PDF page → the number printed on it, where they differ or are known. */
        val pageLabels: Map<Int, String>,
    ) : ReaderContent
}

/** The way back after a jump: "Back to p. 37". Later it is a line in the Chapters sheet and an action of the pill. */
data class BackUi(
    val pageLabel: String,
    /** The first 10 seconds: the button is shown. */
    val isOffered: Boolean,
)

data class ReaderUiState(
    val content: ReaderContent = ReaderContent.Loading,
    val textSize: TextSize = TextSize.DEFAULT,
    val look: PageLook = PageLook(),
    /** The switch: the screen may stay on while it reads and the page follows. */
    val isScreenKeptOn: Boolean = false,
    /** While another book is heard, everything of the voice is null here: the current sentence, [back], [player], [listen], [banner] and [helper]. */
    val stand: Stand = Stand.Undecided,
    /** Where the view begins: at the current sentence, or where the book was left. Null until there is a text. */
    val startAt: LookAt? = null,
    /** What of this text is read aloud, whether it is the heard book or not. */
    val readAloud: ReadAloud = ReadAloud(),
    /** Null while the player doesn't have the book. */
    val currentSentenceId: Int? = null,
    /** Index of the block holding [currentSentenceId]. */
    val currentBlockIndex: Int? = null,
    /** The PDF page of [currentSentenceId], from 1. */
    val currentPage: Int? = null,
    /** Null when there is nowhere to go back to. */
    val back: BackUi? = null,
    /** Bumped on every jump the reader should follow (tap, chapter, section, slider, back to current): turns follow-scroll on. */
    val followRequest: Int = 0,
    /** Bumped when somebody comes to the heard book once more: a banner that was closed is there again. */
    val bannerRequest: Int = 0,
    val player: PlayerInfo? = null,
    /** The book is to be listened to, and [player] can't say so yet: the button shows that it waits. The next press on it takes that back. */
    val playsWhenLoaded: Boolean = false,
    val listen: ListenInfo? = null,
    val voices: List<Voice> = emptyList(),
    /** The voice model in use: "Fast · Kokoro 82M v1.0"; null while none is installed. */
    val voiceModel: String? = null,
    val banner: ReaderBanner? = null,
    val voiceMissing: Boolean = false,
    val pillHintSeen: Boolean = true,
    val listenHintSeen: Boolean = true,
    /** Prepare (file 14): shown on slow phones only; null elsewhere. */
    val prepare: PrepareInfo? = null,
    /** Snackbar once: "Already in your library. Continuing where you left off." etc. */
    val message: ReaderMessage? = null,
    val voiceSample: VoiceSampleState = VoiceSampleState(),
    /** File 24 §11.2: the computer helper's line in the player sheet and the pill's mark; null when no computer helps. */
    val helper: HelperLineUi? = null,
    /** In the order of the book. */
    val bookmarks: List<BookmarkRow> = emptyList(),
    /** Block index → its bookmarked sentences, and whether they have a note. */
    val marks: Map<Int, Map<Int, BookmarkState>> = emptyMap(),
    /** The sheet of a bookmark, over everything else. */
    val note: NoteUi? = null,
    /** What was just done to a bookmark, with its way back. */
    val bookmarkMessage: BookmarkMessage? = null,
    /** Said once by TalkBack. */
    val notice: BookmarkNotice? = null,
    val find: FindUi = FindUi(),
    /** Once: brought into view, wherever the voice is. */
    val lookAt: LookAt? = null,
    /** The PDF page that is looked at ([PageActions.showPage]). */
    val page: PageView? = null,
) {
    /** The current sentence's. */
    val bookmark: BookmarkState get() = marks[currentBlockIndex]?.get(currentSentenceId) ?: BookmarkState.Empty
}

/** The player sheet's computer-helper row and the pill's `computer` mark (file 24 §11.2, design option A). */
data class HelperLineUi(
    /** "Making audio on Sam's laptop · 12 min ready", "Sam's laptop is busy · 22 min ready", "Looking for Sam's laptop…",
     *  "Computer not reachable · 24 min ready", or a Needs-attention text. */
    val text: String,
    /** The row shows this text in `warnFg` with a "Fix" button instead of the chevron. */
    val needsAttention: Boolean,
    /** The pill shows the 16 dp `computer` mark (Connected or Busy only). */
    val pillMark: Boolean,
    /** TalkBack addition for the pill: ", audio from Sam's laptop". */
    val pillSpoken: String?,
)

/** The player sheet's "Prepare while charging" row. */
data class PrepareInfo(
    val summary: PrepareSummary,
    val active: Boolean,
    /** The computer's name while it is connected; the row then reads "Prepare on <name>" with the `bolt` icon (no
     *  charger needed). Null: the phone prepares while charging (battery icon). */
    val onComputer: String? = null,
)

/** The Prepare row's subtitle. */
sealed interface PrepareSummary {
    /** "Off" */
    data object Off : PrepareSummary

    /** "Waits for the charger" */
    data object WaitsForCharger : PrepareSummary

    /** "Waits for the voice" */
    data object WaitsForVoice : PrepareSummary

    /** "Waits until the audiobook is made" */
    data object WaitsForExport : PrepareSummary

    /** "Stopped. Lectrice tries again later." */
    data object Stopped : PrepareSummary

    /** "Preparing · 40 %", or "Preparing on {computer} · 40 %" while the computer makes it. */
    data class Preparing(val percent: Int, val computer: String?) : PrepareSummary

    /** "Ready up to {upTo}" ("Ch. 9"). */
    data class Ready(val upTo: String) : PrepareSummary
}

/** About this book. What is about the reading is said on any screen ([app.lectrice.core.model.AppMessages]). */
sealed interface ReaderMessage {
    /** "Lectrice prepares this chapter while the phone charges. ⋯ shows how far it is." */
    data object PrepareQueued : ReaderMessage

    data object BookGone : ReaderMessage

    /** Play, while the audiobook file can't be read ([ReaderBanner.AudiobookMissing]). */
    data object AudiobookMissing : ReaderMessage

    /** Adding its PDF again repairs it. */
    data object BookDamaged : ReaderMessage

    /**
     * File 23 §3.7 snackbar: `AudiobookUnreadable` "This file isn't an audiobook Lectrice can play.",
     * `AudiobookOtherBook` "This audiobook belongs to another book.", `AudiobookNotLectrice` "This audiobook can't follow
     * the text, so it can't be played here yet.", else "The audiobook couldn't be opened."
     */
    data class AudiobookFailed(val name: ErrorName) : ReaderMessage

    /** The last change to a bookmark didn't work and was taken back. */
    data class BookmarkFailed(val name: ErrorName) : ReaderMessage

    data object BookmarksNotLoaded : ReaderMessage
}

interface BookmarkActions {
    /** Marks the sentence, or opens the sheet of its bookmark; null: the current one. */
    fun pressBookmark(sentenceId: Int? = null)
    /** A message offers it back. */
    fun removeBookmark(sentenceId: Int)
    /** In the list, whose line offers it back. */
    fun deleteBookmark(sentenceId: Int)
    fun undoDeleteBookmark()
    fun noticeSpoken()
    /** The two buttons of [ReaderUiState.bookmarkMessage]. */
    fun addNote()
    fun undoBookmark()
    /** Nobody can see the message, or it has the focus: its time stands still meanwhile. */
    fun holdBookmarkMessage(isHeld: Boolean)
}

/** The sheet of one bookmark. */
interface NoteActions {
    fun openNote(sentenceId: Int)
    fun editNote()
    /** The cursor is in the field: reading waits. */
    fun writingNote()
    fun writeNote(text: String)
    /** Saves what is typed; the sheet stays open if that isn't possible. */
    fun closeNote()
    /** "Remove bookmark", with its note. */
    fun removeNotedBookmark()
    /** The app is out of sight with the sheet open. */
    fun noteOutOfSight()
    fun noteInSight()
    /** What is open, with what is typed by now: for the field as it comes up, and to outlive the process. */
    fun keptNote(): NoteDraft?
    fun restoreNote(kept: NoteDraft)
}

interface FindActions {
    fun find(query: String)
    fun retryFind()
    fun loadMoreFound()
    /**
     * A jump to a bookmark, which can be at any sentence. One that isn't read aloud is shown itself; the reading place is the next that is. In a
     * book that is only shown, only the view goes there.
     */
    fun goToPlace(sentenceId: Int)
    /** A place that was found: only the view goes there, also in the heard book. */
    fun lookAtPlace(sentenceId: Int)
    /** [ReaderUiState.lookAt] is in view. */
    fun looked()
}

/** The Prepare row's choices. */
interface PrepareActions {
    /** This chapter · Next 3 chapters · As much as fits. */
    fun prepare(scope: PrepareScope)
    fun cancelPrepare()
}

/** The "Audio" row and the "Listen with" sheet. */
interface AudiobookSourceActions {
    /** "Made on this phone" / "Audiobook file". */
    fun setAudioSource(source: AudioSource)
    /** "Use another file…" / "Find it again…": a picked `content://` URI. */
    fun linkAudiobook(uri: String)
    /** "Remove link" (the file itself stays). */
    fun removeAudiobookLink()
}

/** The pages of the PDF as pictures. */
interface PageActions {
    /** [pageIndex] from 1. Again after a failure: another try. */
    fun showPage(pageIndex: Int)
    /** The shown page with more pixels, for looking closer. */
    fun sharpenPage()
    /** Nobody looks any more: the picture goes, and so does a page that is being drawn. */
    fun closePage()
}

/** What the reader, its pill, sheets and the Listen view can ask for. */
interface ReaderActions : PageLookActions, PrepareActions, AudiobookSourceActions, BookmarkActions, NoteActions, FindActions, PageActions {
    /** While the book is on its way into the player: takes it back that it is to be listened to. */
    fun playPause()
    /** "Listen to {title}": the book takes over from the heard one, at its own place. */
    fun listen()
    fun next()
    fun previous()
    fun nextSection()
    fun previousSection()
    /** A sentence that was pressed. The heard book goes there, playing or not; a book that is only shown is listened to from there. */
    fun jumpToSentence(sentenceId: Int)
    /** In a book that is only shown, only the view goes there. */
    fun goToChapter(sentenceId: Int)
    /** Jumps there and plays. */
    fun playFrom(sentenceId: Int)
    /** To where the listening was before the last jumps. There is no way back from there. */
    fun goBack()
    /** The Back button is covered or has the focus: its time stands still meanwhile. */
    fun holdBackOffer(isHeld: Boolean)
    /** A tap on a code/table/caption block or a heading block as a whole (file 04 §3.5). */
    fun tapBlock(blockIndex: Int)
    /** Book slider release at [fraction] 0–1. */
    fun seekTo(fraction: Float)
    /** The bubble text while dragging the slider: "p. 265 · Ch. 7". */
    fun seekLabel(fraction: Float): String
    fun setSpeed(speed: PlaybackSpeed)
    fun setVoice(voiceId: String)
    fun playVoiceSample(voiceId: String)
    fun stopVoiceSample()
    fun setReadSkipped(readSkipped: Boolean)
    fun setReadFootnotes(readFootnotes: Boolean)
    fun setSleep(timer: SleepTimer)
    fun pillHintDone()
    fun listenHintDone()
    /** The book couldn't be opened ([ReaderContent.Failed]). */
    fun tryAgain()
    fun bannerAction()
    fun dismissBanner()
    fun messageShown()
    fun openLibrary()
    fun openModelSetup()
    /** The helper row (or its "Fix") opens Settings → Computer helper. */
    fun openComputerHelper()
    /** The file of one of this book's figures (PNG or JPEG); null when it can't be read. */
    suspend fun figureBytes(imageId: String): ByteArray?
}
