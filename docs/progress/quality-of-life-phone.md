# Quality of life on the phone

Spec: main repo, `docs/2026-12-23-quality-of-life-spec.md`; screens: `design/2026-12-23-quality-of-life-options.html`, option A of every feature
(F8 also C). Branch `feature/quality-of-life` (local), built on `feature/images`. The core is the branch of the same name: worktree
`lectrice-core-features`, through the gitignored `.cargo/config.toml`.

## Before the features: an old import error came back (P11-1, on `feature/images`)

**Cause.** The library keeps the error of a failed import until OK is tapped. The sheet covers only the library, so a file sent by another app
goes on past it: the error stayed under the question, over the next import, and was there again after the book was closed. Shown by tests that
failed before the fix.

**Rule.** A message about one file goes by itself when the user goes on to the next: another app sends a file (also when the answer is "Not
now"), a file is picked, or a later import opens its book. Only once it was on screen for 1.5 s; one that nobody could read yet (the app was in
the background, or the question about the next file covered it) stays.

| Depends on it | Same rule? | Now |
|---|---|---|
| "Open with" and Share, for PDFs and audiobooks | yes | a file that arrives drops a seen message; the sheet no longer shows under the question |
| Files picked in the app | yes | the same |
| "This audiobook belongs to another book" | yes, it is about one file too | fixed together |
| Import rows and Cancel | no, they show what runs now | untouched; a cancelled import says nothing and drops nothing |
| Library banner (voice missing, download, engine), "list failed" | no, they show a state and go when it ends | untouched |
| Snackbars | no, they go after 4 s | untouched |
| App restart | – | the message is only in memory; what a killed import left on disk is deleted at the start, as before |

## A1: one speed, in steps of 0.05

- `PlaybackSpeed` is a whole percent on the grid 75–200, step 5, no longer an enum used by position. The core repo's
  `shared-cases/speed-grid.json` runs in the JVM tests here and in the page's tests. The build finds the folder through `.cargo/config.toml`, else
  `../lectrice`; without it the tests fail.
- `AppSettings.speed` is the speed of every book, saved under the old key `defaultSpeed`, as the voice was. A speed set in the reader or in
  Settings reaches the open book the same way: through the settings.
- **Speeds saved per book** (until v0.1.0): the one of the book played last becomes the speed of all, else the old default stays; then they are
  deleted. The voice kept the old default only; for the speed the spec asks for what the user hears today.
- An old speed stays the same. A number off the grid goes to the nearest step, 0 or less counts as none.
- One control, `SpeedControl` in `core:designsystem`: player sheet, Listen view, export page and Settings. A known speed closes the small sheets, − and
  + keep them open. For TalkBack the value is a slider ("Speed, 1.1 times") that says each new value; the buttons are "Slower" and "Faster", as on
  the page.
- Holding ⏯ offers the six known speeds and your own between them. The chips never go past the top edge now.
- The slow-phone tip offers the highest step that plays smoothly, rounded down.
- An audiobook file can be made at a speed off the grid (0.5×, 3×), so its "made at" text no longer goes through the player's speeds.
- A finished export says the voice, model and speed of the file. It said what the page had picked, so "1×" stood over a file made at 1.1×.
- Holding the round (collapsed) ⏯ showed chips cut off at the screen's right edge; they move in now.
- The library card's time left follows a speed changed in Settings.

**Checked.** JVM tests of all modules, `lectrice-ffi` tests and clippy, lint (0 errors) in every module touched. On the Galaxy S10+, debug build,
invented texts: − and + while playing (the player's rate follows at once, 0.75 to 2), the read-ahead plan grows and shrinks with the speed
(452 s of 1× audio at 0.75×, 543 s at 0.9×, for a setting of 10 min), a restart and another book, the speed set in Settings while a book plays, an
export at 1.1×, and that file as the source (rate 0.91 at 1×, 1.0 at 1.1×, 1.82 at 2×). 411 dp, and 360 dp with 200 % font.
**Not checked:** a computer that makes the audio (none was reachable; its plan got the new rate, seen in the log), how it sounds (the volume
was 0), and TalkBack by ear (the labels, the slider and the disabled ends were read from the accessibility tree).

## The export page's text in one letter per line (old bug, fixed)

**Cause**, shown on the S10+ at 360 dp and 200 % font: in the list of voice models the download button ("Download · 326 MB") was laid out first and
took 260 dp. The text beside it got what was left, 19.5 dp. A long word had one letter per line.

**Rule.** The button goes under the text when fewer than about ten letters would fit beside it (`BesideOrStacked`, in the design system).
Looked at, not affected: the model cards, banners and storage lists (buttons on a line of their own), "Fix" and "Undo" (short words).

## A2: bindings and repositories

| What | Rust (`lectrice-ffi`) | Kotlin |
|---|---|---|
| Heard places | `save_position(…, listened)`; `listened_at_epoch_ms` in document and summary | `LibraryRepository.savePosition(…, listened)`, `Document.listenedAtMs` |
| Own names | `rename_document`; `pdf_title` in the summary | `LibraryRepository.rename`, `DocumentSummary.pdfTitle` |
| Bookmarks | `list_`, `set_`, `delete_bookmark` | `BookmarkRepository` |
| Find | `search_document` with a cancel signal | `BookSearch`; cancelling the coroutine ends the search |
| Page pictures | `page_image` with a cancel signal | `PageRepository`, and `PageLoader` for the viewer |
| Backup | `make_`, `inspect_`, `restore_backup`, `max_backup_bytes` | `BackupRepository`, `BackupSettings.of` and `.applyTo` |
| Memory | `release_memory` | `RustCore.releaseMemory`, on every call of `onTrimMemory` |

- **Pages are drawn in the `:pdf` process only.** `Adapters.page_source` is the same `IsolatedPdfReader` that reads the books. A core without the
  worker gets `None` and answers `PdfReaderMissing`. App and worker are one library, so both speak protocol version 2.
- `PageLoader` holds one picture and draws one page at a time: the next request starts when the one before has ended. Closing it, or the end of its
  scope, ends the worker. After 3 s it says that it takes long.
- A backup says which books it left out (`SavedBackup`, `RestoreReport.booksLeftOut`). These fields need the core's "After the review" changes.
- A backup file is read up to the core's limit and not further. A failed save deletes the file that the system's dialog had made.
- **Error texts:** `ErrorName.pageMessage()` and `bookmarkMessage()` in the reader, `backupMessage()` in Settings. The words are the desktop's where it has them.
- `delete_unfinished_at_start` was called already; it now also clears waiting places that were used.
- Several small interfaces instead of a longer `LibraryRepository`, so a screen and its test see only what they need.

**Measured on the Galaxy S10+** (debug build of the app, release build of the core, screen on), from the request to the picture, invented PDFs. A new process
is started for every page.

| PDF | fit | zoom | Worker's memory at its peak |
|---|---|---|---|
| 184 MB, 400 pages, a raw picture on every fourth page | 0.9 to 1.6 s | 1.3 to 2.7 s | 441 MB |
| 2 MB, 60 pages | 0.6 to 1.0 s | 0.9 to 1.2 s | 225 MB |

The larger numbers are from a run that also read the worker's memory all the time. Drawing alone takes 0.1 to 0.7 s; the rest is the new process and handing
over the PDF. Files are 0.3 to 0.4 MB (fit) and 0.6 to 1.1 MB (zoom); decoded 6 and 17 MB. The app itself never holds the PDF. A page that nobody waits for any more ends
within 0.3 s. Finding a word in a book of 2,302 sentences: 20 ms the first time, 5 to 10 ms after that.

## A3: grouped sheet, back after a jump, step back after a pause

- **Player sheet (P A):** where you are, how it sounds, the book. The two "read aloud" switches share one line that opens. "Chapters" is the only
  button of its row so far. The audiobook and computer lines stay in the sound group, "Prepare" in the book group: the picture leaves them out, but
  they only show when they apply.
- **`PlaceMemory`** (`core:model`) knows when the place was last heard and the way back. The player asks it, so every button follows the same rules. The page's
  cases (`jump-history.json`, `step-back.json`) run against it.
- **Every play goes through `Media3PlaybackController.prepareToPlay`:** the app's button and, through `SentencePlayer`, the lock screen, the
  notification, headsets and cars. A phone call that ends does the same.
- **Next and previous from outside** went straight to the player. Now they count as steps: a step in silence is saved at once and is not "heard".
- **A place is written again only when it was heard again.** The core stamps the time of the write, so closing a book an hour after the pause must not
  write.
- **The sleep timer** moves to the next sentence, which counts as heard, and that place is saved. Before, the finished sentence stayed on disk.
- After a step back, a second press on Play while the audio is prepared doesn't step again.
- **Back button:** 10 seconds in which it can be seen. While a sheet or a picture covers it, or a keyboard's focus is on it, its time stands still. So after
  a jump with the slider it comes when the sheet closes. It also stands in the Listen view. Above the pill it shares the line with "Back to current"; if they
  don't fit, they stand above each other. TalkBack hears it once, and the pill keeps the action "Back to page 37" as long as there is a way back.
- Both ways back and the messages now stand above the slow-phone tip; "Back to current" was drawn over it.

**Checked**
- JVM tests of all modules, `lectrice-ffi` tests (also those that need PDFium, now each in a worker process of its own), clippy, fmt, lint (0 errors).
- On the Galaxy S10+, debug build, invented texts. A place that was heard 10 minutes ago, and Play from the app after a restart, from a media key with the
  app gone (as from the lock screen), and with an exported audiobook as the source: one sentence back each time. A real pause in the running app with a media key:
  nothing before 5 minutes, one sentence after. Nothing after 4 minutes, after a move in silence, at the first sentence of a chapter, or with the switch off.
- The sleep timer at the end of a chapter; next from a media key in silence; the Back button's 10 seconds, its swap, the line in Chapters, the Listen view.
- 411 dp, and 360 dp with 200 % font; light and dark. Labels were read from the accessibility tree.

**Not checked:** a real computer helper (none was paired; the step is decided before anybody makes the sound), a real phone call, the lock screen itself (the
phone must not be locked; the media keys take the same way), TalkBack by ear, how it sounds (the volume was 0).

## For A4, A5 and A6
- **A4:** `ToolRow` in the sheet's place group takes Find and Bookmark. `BackRow` stays above the list of the Chapters sheet. `BookSearch.search` belongs in a
  `collectLatest` or `mapLatest`: a new word then ends the old search. Results and bookmarks move with `actions.jumpToSentence`, which makes them a jump. The
  Listen view's top bar has room at the right for the bookmark.
- **A5:** one `PageLoader(container.pages, documentId, viewModelScope)`; `show`, `sharpen`, `close`. "See page" joins the `ToolRow`. Add the viewer to `backHeld` in
  `ReaderScreen`, as the picture viewer is. Decode the picture off the main thread.
- **A6:** `LibraryRepository.rename`, `container.backups`. Say when a backup left books out. The open player keeps its old title until it is told (spec §15, `retitle`, not built). After a
  restore: `settings.update { report.settings?.applyTo(it) ?: it }`, then load the library again; pass the open book's id to `restore`.
