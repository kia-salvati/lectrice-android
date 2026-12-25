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

## The core after its round-12 fixes (worker protocol 3)

- **Shared build folder.** `target` is a link into `lectrice-android-images`. The gitignored `.cargo/config.toml` gives the six Lectrice crates codegen units of
  their own (release 5, dev and test 23), so their files have other names there. Without that, cargo can take the other worktree's core for this one's. Checked with
  `-v`, and in the APK: `strings liblectrice_ffi.so | grep -o 'lectrice-core[a-z-]*' | sort -u` names one core.
- **Room for cleaning.** `PdfWorkerHost.room_for_cleaning`: the core asks after the worker has answered. `CleaningMemory` takes Android's own numbers: free memory less the
  low-memory threshold, under which Android begins to end apps, and one in the background first. It waits until the worker's process is gone, because its memory
  still counts as taken. At least 64 MB always count as there (Android gets that much by closing one app), so no short PDF is refused. No answer counts as enough, as before.
- A refusal ends in "There isn’t enough free memory to open “…” now. Close other apps and try again." It said "Something went wrong" until now. A book that is only *updated* opens as it
  was (the core's rule).
- Opening a book that was removed meanwhile leads back to the library, which says "That book isn’t in the library any more." (was so already).

## A4: find, bookmarks, holding a sentence

- **Chapters sheet:** `ChaptersSheet` = `PlacesList` (bookmarks, chapters) or, from two letters on, `FoundList`. `BookFinder` and `BookmarkKeeper` hold the rules and follow the page's hooks
  (`useBookSearch.ts`, `useBookmarks.ts`). `Folding` is the page's `fold.ts`, with the same cases in its test.
- The words stay in the field when the sheet closes, and are underlined in the text until the field is cleared. Another page of results comes by itself near the end of the list.
- **Bookmarks:** changes show at once, go to the core one after the other, and are taken back if it refuses. A deleted one keeps its line, with "Undo", for 8 seconds; marking the same sentence
  again in that time brings its name back.
- **The sign** stands in the margin, level with the line the sentence starts on, so the text doesn't move when one is set. Code and tables have it beside the box.
- **Holding a sentence** opens `LectriceMenu` where the finger is, and the sentence gets a light background. The tap, scroll and hold are one detector (`detectTapGestures`), so a scroll never opens it. "Play from
  here" jumps and plays.
- **TalkBack:** a paragraph is one stop there. Its actions name each sentence by its first words: "Play from “…”", "Bookmark “…”". Android allows 32 actions, so this covers the first 15 sentences of a paragraph; the
  current sentence can always be marked in the player sheet and the Listen view. "Play from here" now plays; before, it only jumped.
- **A place that isn't read aloud** (a caption, a line of code): `ReaderUiState.lookAt` brings the match itself into view, the reading goes to the next sentence that is read, and the view doesn't follow it.
- Messages now also show over an open sheet and the Listen view. They were drawn under them, so "This book has 500 bookmarks" would have been missed.

**Not as in the picture:** each bookmark's line has "⋮" (the spec asks for a menu, the picture has none). When the sheet opens at a chapter far down, "↑ Bookmarks · 12" floats at the bottom, because the
bookmarks are far above then.

## A5: the page as the PDF shows it

- `PageViewer`, with one `PageLoader` in the ViewModel. `ZoomablePicture` is the picture viewer's part, now shared; a page can also be turned by a swipe while it isn't enlarged.
- Opened by the page number in the text (its box and 8 dp around it), "See page" in the sheet (the current sentence's page), the note of a missing picture, and a TalkBack action of the paragraph. Closing leads back to
  the text or the Listen view.
- The page before stays, dimmed, until the next is there. After 3 s: "Lectrice is busy reading a PDF. This page comes right after it." A problem has its reason and "Try again".
- Decoded off the main thread. The picture goes when the viewer closes and when the app leaves the screen, and is drawn again when it comes back; that also ends a worker that is drawing. One that is being
  looked at stays when memory is short, like the pictures in the text.

## A6: a book's name, and backup

- **Rename:** hold a book → "Rename…", or its TalkBack action. `BookNames` has the page's rules (the PDF's name typed out counts as the PDF's own). `PlaybackController.retitle` tells the player, which puts the new name on the
  lock screen and the notification without a break in the sound. The reader reads the name when it opens. Exports that aren't finished take it in the core.
- **Backup:** `BackupWork` and `BackupSection` in Settings. There is one for the whole app, so a restore that has begun also puts its settings to use when the person leaves the page. The open book's id
  goes along, so its place stays; its name and what is read aloud follow at once.
- What was left out has its own line each: books that can't be read or found no room, waiting books, bookmarks ("there is no room for more", which isn't always the limit of 500).
- Files go through the system's dialogs only. No new permission.

**The app stood still for 6 s after a rename while playing** (found on the phone; the core needs 35 ms). `refreshMetadata` replaced the player's 200 items one by one, and each is a change of the whole
playlist. The switch "Sentence on the lock screen" uses the same function, follows the same rule and had the same freeze. All items are replaced in one step now: about 0.6 s in the debug build.

## Checked for A4 to A6
- JVM tests of all modules, `lectrice-ffi` tests (also those that need PDFium), clippy, fmt, lint (0 errors, no new warnings).
- On the Galaxy S10+, debug build, an invented book of 31 pages with chapters, code, tables and drawings; light and dark, 411 dp, and 360 dp with 200 % font.
- **A4:** marking by holding a sentence and a code box, in the sheet and in the Listen view; the sign; name, delete, undo; 8 bookmarks folded and shown; a jump from a result and a bookmark, with "Back to p. …"; a match in
  code; the words underlined; a tap still jumps without playing, "Play from here" plays, scrolling opens nothing. 161 matches are there within the wait of 2 s.
- **A5:** 1.2 to 2.0 s from the request to the page (also when the voice model is loaded); zoom with a sharper picture, a swipe, two quick presses on "next" (the page between is given up), just beside the page number, Home and back, a damaged PDF
  and "Try again", a missing picture, a page during the import of a 184 MB file. No worker process is left after closing.
- **A6:** a new name while playing: list, notification, sound; the PDF's name again. A backup saved to a folder; a file that is no backup; one "from a computer" with a missing book, a damaged entry and settings; the missing book's
  PDF added later opened at its place with its name; the open book kept its place, and the report says so.
- 3.2 GB were free for cleaning on the S10+, so nothing was refused; the refusal is checked in the `lectrice-ffi` tests.

**Not checked:** TalkBack by ear (the labels were read from the accessibility tree, which doesn't list the actions of a paragraph), pinching with two fingers (double tap was), the lock screen itself, a new export with
a renamed book, a file from the real desktop app, cloud folders in the system's dialogs.

## After the review of A1 to A6

| Problem | Cause | Now |
|---|---|---|
| A save over an older backup that failed deleted the older one | the file was taken for one that the dialog had just made | what is in the file is read and copied first (`BackupFiles`, `noBackupFilesDir/older-backups`), and put back when the save fails |
| Over the lock screen, Chapters led to the search, the bookmarks and their names; sheets and viewers left open stayed usable | Chapters asked for no unlocking, and the window showed over the lock screen whatever lay over the Listen view | `ListeningGuard`, and `ReaderScreenState.showsOnlyListening` decides about the window |
| Backup stayed busy without an end when another app didn't answer | a blocking call without a limit, and no Cancel | `ForeignCalls` and "Cancel" on the busy line |
| A panic of the core ended the app, with the panic's text in the crash log | the bindings report it with an exception nobody caught | an ordinary `Internal` error; only the class is logged |
| Chapter titles were searched on the main thread at each key and each answer | `publishFound` ran there | off the main thread, once for each query |
| A result of Backup was lost when Settings was left | each visit had its own view model | `BackupWork` lives as long as the app |

**Rules for a failed save.** The backup is made before the file is touched. A file that can't be read whole is not overwritten. A new file is deleted. An older one is put back and compared; when that fails, or a
call to the other app was given up and can still reach the file, the copy stays in Lectrice: the message says so, and "Save the older backup…" stands in Settings, also after a restart. It goes with the next backup that is saved.

**What depends on the same rules**

| Depends on it | Same rule? | Now |
|---|---|---|
| "Save as…" for an audiobook | no: too large to keep the older file, and the export stays in the app | `ExportCopy`: the export is opened before the file is touched; only a new file is deleted; a damaged older one is said. It also wrote without cutting off the end of a longer older file, and said nothing when there was no file to write to; both fixed |
| "Save to Audiobooks" | no: always a new entry | untouched |
| Picked and shared PDFs, audiobooks and model files | yes: another app that never answers held up all later imports, also after a cancel | `ForeignCalls`: 60 s without a byte, 10 minutes until the file is open (a cloud folder can fetch it all first), 10 s for a name or a type; Cancel at once |
| The `:pdf` process | yes, for a panic | the same error; the app sees the closed pipes |
| Taking a bookmark away in the Listen view | yes: it can delete a name | asks to unlock; setting one doesn't |
| Speed, sleep timer, sections, "Back to p. …" | listening | also while locked |

A sheet or a viewer that is open when the phone locks is behind the lock screen, and is still there after unlocking. The Listen view is over the lock screen again the next time it is open alone.

**Checked.** JVM tests of all modules (288); put back, the old behaviour fails 15 of them (all but the ones for the export and the kept result). `lectrice-ffi` tests, clippy and fmt (no Rust was changed), lint (0 errors) in every module touched, the debug APK builds.

**Not checked on a phone** (another app's question was on its screen):
- a failed "Overwrite" with the system's dialog, "Save the older backup…", Cancel and the busy line at 360 dp with 200 % font;
- a result that waits after Settings was left;
- a made-up lock state: Chapters, More and a set bookmark ask to unlock, speed and sleep don't; `setShowWhenLocked` with each sheet and viewer open;
- "Save as…" over a longer older file;
- by the user, because an agent must not lock the phone: the real lock screen with the setting on, with nothing, Chapters, the player sheet and a page open.

## Round 12 of the desktop, on the phone

**"Back".** After "Back" the phone offered the place just left, and the next jump kept that as its target: `JumpHistory` had the page's old rule. Now "Back" leaves nothing to go back to. The corrected
`shared-cases/jump-history.json` failed before.
Depends on it: the button and its 10 seconds (`BackOffer`), the line in Chapters, the pill's TalkBack action. They only show what `JumpHistory` says, so they follow by themselves.

**Sleep timer.** `SleepRules` (`core:model`) holds the rules, with `shared-cases/sleep-timer.json`, and `SleepWatch` (`core:playback`) the time, the last sentence and its fade.
- The timer looked once a second whether the time *was* up. At a high speed with short sentences the sentence was over before that. Now a sentence in which the time will be up is known as the last one from its start.
- The fade took the 3 seconds from the text's own length, so at 2× it was 1.5 s. It is 3 s for the ear at every speed.
- Going on to another sentence during the fade left the volume down until its last 3 seconds. The volume comes back with every other sentence, a pause and another choice.
- A pause no longer loses up to a second of the count, and listening to the same book from its audiobook file no longer turns the timer off without a word.
- "End of chapter" goes through the same code. It asks again when the speed or what is read aloud changes.

**The core's news**
- `document_overview` says whether a book is outdated. The phone compared cleaner versions in three places: the reader, the card in the library, and `peek_document` in `lectrice-ffi`. A book whose update had failed counted as opened each time
  the library looked at it, had no place on its card, and showed "Updating this book's text…". The versions are gone from the summary, so nothing here can compare them again.
- `DocumentDamaged` (1106): the reader goes back to the library, which says "This book's saved data is damaged. Add its PDF again to repair it." The same words for a page, a bookmark, a new name and an export.
- `list_damaged`: one quiet line under "Recent", or in the empty library: "“The Ferry” can't be read. Add “ferry.pdf” again to repair it." Several books share a line that names up to three files. It is asked each time the library is shown.
- `stay_awake` and `letter_keys` in a backup are the computer's switches. The phone has no use for them and shows them nowhere. It keeps what a restored backup said (`AppSettings.ofComputer`, only when the settings were restored, too) and writes it into its own backups. A phone that was never
  told leaves them out, and a computer then keeps its own.
- `failed_update`, `WorkLimits`, `PlaceFinder::anchor` and `NewExport.text` stay inside the core; nothing here uses them.

**Faults of the desktop, looked for here**

| Report 12 | Here? | |
|---|---|---|
| D12-2 typing in the search is slow in a long book | no | on the S10+, debug build, nine letters in a book of 1,200 pages and 2,520 chapters: half of the frames within 24 ms, 9 of 10 within 53 ms; in one of 12 pages 30 and 81 ms |
| D12-6 the sentence that is read is out of view | after a change of size, yes | the phone turned, a split screen or another display size moves the text without a scroll, and nothing looked again until the next sentence. The follow-scroll now runs for every new size of the text's window or its letters. It also ran once before the text had a size, and then took the first scroll for done. Opening a book was right each time it was tried |
| D12-8 the question before a removal | yes, twice | the library and Settings → Storage name the bookmarks and the book's name |
| D12-1 places on repeated words, D12-4 damaged data | in the core | fixed with it; the texts are above |
| D12-9 switches missing in a backup | no | the phone's own settings are all in it |
| D12-10 a damaged `meta.json` is missing without a word | yes | the line above |
| D12-5 ways out below the edge, D12-7 the bookmark's sign one line too high | not tried | from the code: the player sheet is pulled up and scrolls; the sign stands at the line that the sentence itself starts on |

**Checked.** JVM tests of all modules (303); with the old rule put back, the shared cases and the tests of `SleepWatch` fail. `lectrice-ffi` tests (17, and the 6 that need PDFium), clippy, fmt, lint (0 errors, no new warnings) in every module touched.
The library in the APK names one core, `lectrice-core-features`.

On the Galaxy S10+, debug build, invented books of 6, 12 and 1,200 pages:
- typing in the search, as in the table; before the fix, the sentence out of view after turning the phone, and in view after it: turned, turned back, letters 14 % larger, opened again;
- a backup saved over an older one with the system's own dialog, into a place made for this test whose files refuse the writing. Once: "The file you chose is as it was before", and it was. Always: the copy is kept, "Save the older backup…" stands in
  Settings, also after a restart, puts the older file into another folder byte for byte, and is gone then;
- Cancel while that place doesn't answer, at 360 dp with 200 % font: whole, readable, and it ends at once.

**Not checked: the phone left the Wi-Fi in the middle and didn't come back within 50 minutes.**
- a result of Backup after Settings was left; the made-up lock state (Chapters, More and a set bookmark ask to unlock; `setShowWhenLocked` with each sheet and viewer open); "Save as…" over a longer older file;
- the new things on a screen: "Back", the sleep timer's end and fade (15 minutes and the chapter), the line and the message about damaged books and their repair, the question before a removal;
- the real lock screen, by the user, as before.

## After test round 13

**P13-1, "Export audiobook" did nothing after "Listen from this file".** The wish to close the page was a flag in the page's state, and nobody took it back. That view model lives as long as the book is open, so every page opened
later found the flag and closed at once. A test shows it. Now it is an event (`closeRequests`): it reaches the page that is open, and none that comes later, also when the person left before the file was linked.
Looked at, the same kind of flag: messages and `lookAt` are taken back (`messageShown`, `looked`), `followRequest` is a counter. Nothing else.

**With the desktop's small faults, same rules here**

| Report 13 | Here |
|---|---|
| D13-2 a second removal ended the first's Undo | the same rule, written in file 21. Now all of them can be brought back ("Removed 2 books." and "Undo all"), and each removal starts the 8 s again. Going to the background still deletes them. |
| – found with it | the snackbar offered Undo although the books were deleted already (Home and back within 8 s); it follows `RemovalController.pending` now. Read in the code, not seen: the controller's own timer cancelled itself in the middle of the delete; it starts the delete elsewhere now. |
| D13-3 numbers of a restore, and an empty library that says nothing | the same texts as the page; new binding `count_waiting` |
| D13-4 damaged copy of the PDF, "Try again" that can't help | the same texts and rule |
| D13-5 a bookmark on a full phone | "Your phone is out of space." now says that the change wasn't saved, and what helps; the rename dialog, too |

**The sentence in the phone's system log (P13-2, Q13-2).** Lectrice hands Android a title for each sentence (`Media3PlaybackController.item`): with "Sentence on the lock screen" on, the sentence, cut to 120 characters; off, the
section's title. Android passes it to everything that shows media controls. Measured on the S10+ (Android 12), 25 s of an invented book each:

| "Sentence on the lock screen" | Lines of the system log with a sentence | Lines with the book's title |
|---|---|---|
| on (as delivered) | 36, all from `com.android.systemui`, tags `FaceWidgetNotificationControllerWrapper`, `FaceWidgetMusicViewModel`, `FaceWidgetMusicPageObserver` (level D) | 25, the same program |
| off | 0; the section's title instead | 7, the same program |

- The setting is what decides it. Lectrice itself writes neither.
- Android has no mark "don't log this" for media titles, and the lock screen can only show what it is handed. So nothing can be done on our side without losing the feature. Other apps can't read that log; it is seen over USB debugging
  and goes into a bug report that the owner makes.
- For the user to decide: leave it (then R9.2 should say "Lectrice's own logs"), have the setting off at first, or add half a sentence to its description.

**Checked on the Galaxy S10+** (debug app, invented books of 2 and 24 pages, volume 0)
- P13-1: a finished export, "Listen from this file", the sheet again, "Export audiobook": the page opens and stays.
- Two books removed within seconds: "Removed 2 books.", "Undo all", both back; removed again, both gone after 8 s. Home and back within the 8 s: no Undo for a book that is deleted.
- With the phone's library put aside: a backup with two unknown books: "1 book waits…", "1 book had no place, bookmark or name to bring back", the line in the empty library, and it goes when the PDF is added.
- A cut copy of a PDF: the new text, no "Try again"; adding the PDF repairs it.

**Of the checks left open before**
- A cut `meta.json` and a cut `document.json`: the line in the library, the message on opening, both repaired by adding the PDF.
- The question before a removal names the bookmarks, the name and the exported audiobook.
- "Save as…" over a file of 9 MB: afterwards it is the export, byte for byte (2.5 MB).
- A made-up lock (temporary build): Chapters and More ask to unlock; setting a bookmark, speed and sleep don't.
- "Back to p. 1" after a jump to a chapter; after "Back" nothing is offered. The sleep timer of 15 minutes stopped after 904 s, paused.

**Still open on a phone:** a result of Backup after Settings was left (my script couldn't leave the page in time), taking a bookmark away under the made-up lock, `setShowWhenLocked` with each viewer, the sound of the fade (the volume
was 0), a bookmark or a name on a full phone (the texts are in the tests), and by the user the real lock screen.

Gates: 313 JVM tests, `lectrice-ffi` tests, clippy, fmt, lint (0 errors) in every module touched.

## Waiting books and a new phone (2026-12-23)

**Waiting books.** Settings → Backup: "3 books wait for their PDF." and "Forget", which asks first and names what is lost. `BackupWork` counts at the start, after a restore, after each import and after Forget; the library asks again
when it is shown. New bindings `forget_waiting`, and `books_with_nothing` in the summary and the report: the core counts the same before and after a restore now, so `RestoreReport.booksWithNothing(…)`, which worked it out, is gone.

**A new phone.**

| Part | Where |
|---|---|
| What Android may take | `res/xml/data_extraction_rules.xml` (12 and later) and `full_backup_rules.xml` (10 and 11): only `files/new-phone/`. `allowBackup` stays `false`, so no cloud backup. `scripts/check-transfer-rules.sh <apk>` checks an APK, `TransferRulesTest` the sources |
| The file | `TransferFiles`: `files/new-phone/lectrice-backup.json`, made by the core's `make_backup` like one made by hand, and replaced as a whole. Whose it is stands in `no_backup/new-phone/settled`, which Android never takes |
| When it is written, and restored | `PhoneTransfer` (`core:model`) |

- **Written** a second after the app is left, or after listening in the background ends, and only when `RustCore.changes` or the settings say something new; once after each start of the app, because nobody knows what the last one still wrote. Never while someone
  reads or listens. 0.5 s for 11 books on the S10+.
- **Restored** at the first start, before the library is shown, through the core's `restore_backup` with all its limits. Not when a book is here or waits already, not when this phone has started before. A damaged file is given up without a word.
  Without room it is kept for the next start. After three tries it is given up: a file that ended the app each time would otherwise lock the person out.
- **Settings:** the file holds those of a backup, so the voice model, threads, hints, the lock-screen switches and the computer helper can't be in it. A voice that the model here lacks is kept and the default one is used.

**Proven on the Galaxy S10+ (Android 12)**, with the system's own backup service and its local test transport, which has no account. The debug app's data was put aside before and back afterwards.

| | App of round 13 | Now |
|---|---|---|
| Cloud backup | "Backup is not allowed" | "Backup is not allowed" |
| Transfer to another phone | allowed in spite of `allowBackup="false"`, with everything: "Size quota exceeded" (25 MB, 267 MB of data) | `files/new-phone` and the one file, 5 kB |
| After the restore | – | the app's folder holds that file and nothing else, byte for byte the same |
| First start | – | 9 books wait, speed, text size and theme are the old phone's, the empty library says so; not restored at the second start; a damaged file: no message, the app starts |

- The phone's framework has the rule in its code (`BackupEligibilityRules`, read from `services.jar`) and switched on (`dumpsys platform_compat`: `IGNORE_ALLOW_BACKUP_IN_D2D`, for apps that target 31 and later), as Android's documentation and source say.
- iOS (Android 16 QPR2): an app without a `cross-platform-transfer` section or with `allowBackup="false"` isn't asked. From Android's source, not tried.
- With `allowBackup="true"` Google's nightly backup ended playback (`H5.md`). A reason more to leave it off, also on Android 10 and 11.

**Not proven**
- A real transfer between two phones, by Google's setup or by Samsung's Smart Switch. Smart Switch is Samsung's own program; whether it keeps to these rules is documented nowhere I could find.
- Whether the system brings the data of an app that didn't come from Google Play. Android restores when an app is installed; an APK that is installed by hand after the setup may find nothing. The backup made by hand always works.
- Android 10 and 11 as the *old* phone: `allowBackup="false"` ends transfers there, so nothing comes along. No such phone here.
- That the count in Settings follows an import, on a screen (JVM test).

**Known from the test:** Android empties the app's folder and its keys before a restore. The debug app on the S10+ has a new pairing key since, so the computers it was paired with have to be paired again there.

## Small faults before the release (2026-12-23)
- **Back right after "Remove", or after "Undo".** On Android 10 and 11 Back in the library ends the activity, and with it the purge, which had already taken the books off its list. They stayed on the phone, hidden, until the next start, which then
  kept the audiobooks that should have gone. The same rule was broken in three more places: "Remove book" on the Storage page, a removal cut off half-way, and "Undo", after which the next start would have deleted the book. Now whatever
  `RemovalController` has begun it finishes, whoever asked (test: remove, purge and undo with the caller gone; it fails without the change), and leaving the app uses `purgeSoon`.
- **The file for a new phone** read the text of every book with a place each time the app was left. `make_backup` takes the file written before now, and reads only books with a place that isn't in it, usually the open one.
- **`files/new-phone/`** holds nothing but that file: everything else in it is deleted when the app starts and before each writing.
- **`assembleRelease`** also runs `scripts/check-transfer-rules.sh` on the APK.

**For the release notes:** nothing comes along from a phone with 0.1.0. Update the old phone and leave the app once before moving.

**Left as it is**
- A book of nearly a million sentences may be too large for the app's Java memory. The longest real one has 22,000. Nobody has tried it on a phone, and a limit of the phone's own needs a new setting through all layers of the core.
- An exported part's file name has its sentence numbers and not the cleaner version. After a re-clean another part could get the same name, if both ends match. The names are also used to find and delete files, so that needs a step of its own.
- A removed book that is added again and is cleaned for more than 8 s loses its link to an audiobook: the core only says how many books it deleted, not which.

## After test round 14 (2026-12-23)
Each new test fails with the old behaviour put back.

**P14-3, the audiobook file is gone.** The player knew it (`audiobookMissing`), but only the sheet "Audio" said so, and the pill cut its words off. The export page took the word of the record: any app can delete a file in Audiobooks, and nobody tells.
- **Reader:** a banner says that the file can't be read, with "Use this phone's voice", which goes on at the same sentence. Play and "Play from here" say it, too, also in the Listen view. The pill says "File missing".
- **Export page:** it looks for the file each time it is opened, and when "Listen from this file" can't read it. Without the file it offers to make it again and, when the book plays from it, the phone's voice.
- **Settings → Storage**, same rule: "File deleted or moved" instead of "In Audiobooks" (`AudiobookRepository.canRead`).
- A file that comes back is found when the book is opened again, or with "Find it again…".

**P14-4, the words of a switch.** The click was on the switch only. `SwitchRow` makes the whole row the switch, for TalkBack one thing with its state. `SwitchMark` is only the drawing now, so a switch without a row that reacts can't be written any more. All eleven: the
sheet and the export page (2 each), Settings (5), the computer helper (2).

**P14-5.** "Chapters" opens with an empty field; "Find" keeps the words.

**P14-6.** The bar takes 160 dp, so its words never had room beside it. They stand under it now. There is no percentage because the core doesn't tell one (file 03: an indeterminate bar).

**P14-7, several PDFs, more than one bad.** One error took the place of the one before, and a good book that opened by itself took a seen one away. Now the sheet lists them all, until OK or until the user hands over another file; that rule (P11-1) stays.

**With the desktop's small faults**

| Report 14 | Here |
|---|---|
| D14-2 the place in short sentences | no: `PositionSaver` writes at each sentence, at most once a second, and always did |
| D14-3 a full phone keeps a book shut | the same core, so fixed with it. New: "Your place isn't being saved: your phone is out of space…", said once, until a place is saved again |
| D14-4 a hidden message | see P14-7 |
| D14-5 no sound output | no: a phone always has one |

**P14-8 and P14-9, a voice download after the app was ended.** Two sources didn't agree: a card took its state from the part file on disk, but "Resume" and "Cancel" asked for the running download, which only lived in memory. After a restart there was none, so they did nothing;
with two part files they would have meant the other model. The download page took "none" for a cancelled one and led to the first-run choice (P14-9).
- `ModelInstaller` begins with what an earlier run left, paused, the newest if there are several. "Wait for Wi-Fi" is kept beside the part file (`<model>.wifi-only`), or a resumed download could use mobile data unasked.
- Resume, Try again and Cancel name their model. One download at a time: resuming another one pauses the one that runs.
- After "Cancel" the voices page comes when a voice is installed, and the first-run choice only without one. The speed is gone while paused.
- Looked at too: the first-run page (it worked, because it names the model), the import (discards the part file of its model already), the question about notifications (must not come for a paused download).

**P14-10 to P14-14**
- **P14-10:** the model's name, "Recommended" and the size shared one line; the last two go under the name when it hasn't its own width (`BesideOrStacked`).
- **P14-11:** the library was the only scrolling page without `StatusBarScrim`.
- **P14-12:** the library had words for two reasons only. Each reason why an audiobook file can't be linked has its own now, and a test that none is "Something went wrong."
- **P14-13:** the player's tip begins at 0.95 s of work per second of speech, the card and Prepare looked for more than 1. In between (the tester's log has 0.96 and 0.98) they contradicted each other. `SpeechPace` is the one answer. The cards say "Fast enough for 1× on this phone" or "Not always fast enough for 1×…".
- **P14-14:** the row "Prepare while charging" was hidden on a phone that was measured as fast enough, also when the tip had just asked for a chapter. What was asked for is always shown now. The message itself was there for 4 s; it says now where to look.

**Not checked on a phone:** TalkBack by ear, a book opened and played on a full phone.

Gates: 351 JVM tests, lint (0 errors) in every module touched. No Rust of this repo was changed.

**Seen on the Galaxy S10+ (2026-12-24)**, debug app, invented books, voices from the local mock server. The app's data was put aside before and back afterwards, byte for byte.
- **P14-8:** Small, ended by a force-stop while it ran and while it was paused: "Paused", and Resume asks for the next byte. Cancel leaves no part file, also after another start. With part files of two models each button means its own.
- **P14-9:** ended in the background with the download page open: the same page, paused. After Cancel the voices, or the first choice when none is installed.
- **P14-3:** the banner (also at 360 dp with 200 % letters), Play, the export page, Storage; "Use this phone's voice" goes on at the same sentence. The file was deleted over USB debugging.
- **P14-4:** the words switch the switch in Settings (5), "Read aloud" (2), the export page (2) and the computer helper (1 of 2: the one before a computer is paired was not seen). In the accessibility tree each is one thing with its state.
- **P14-5, 6, 7, 10, 11, 12, 14:** as described above. The words of a search stay for "Find" until "Chapters" is opened.
- **P14-13:** the card with 0.95 and 0.97 written into the measured number; the player's tip only at 1.5×.
- **The place** in a list of two-word sentences at 2×, three force-stops: the sentence that was heard last.

**Found there and fixed**
- After a force-stop during the *first* download the library said "Voice not installed" and led to an empty choice. Setting up the computer helper at each start calls `EngineHost.modelChanged`, and that forgot the download. The state without an engine
  now always comes from one place. The banner says "Voice download paused", and the reader's "Voice not installed" leads to the download, too.
- A second model's paused card had no words, only its bar. While a finished download was checked, its last speed was still shown.

**Seen, not changed:** a chapter waits to be prepared, the phone charges and no engine can be loaded (here: the voice was taken away by hand): the work service tries again every second and stays in the foreground.

## Before the release: a chapter that waits and no voice (2026-12-24)

**Cause.** `PrepareCenter.hasWork` said yes for every range that isn't ready while the phone charges, and the work service runs as long as there is work. Whether a voice could be loaded, or a start had failed, wasn't asked.
Shown first with a test on the unchanged rule: the service "ran for 7200 s", which is where the test gives up. For that the Android parts (preferences, battery, core calls) went out of `PrepareCenter` into `PreparePorts.kt`.

**Now.** `EngineHost.canLoad` answers whether loading makes sense: not without an installed voice, and not after one failed. Without it a range is no work, and the service ends after one try. `EngineHost.voiceChanges` goes up when a
voice is installed, chosen, or loads after a failure; `WorkCenter` then goes on by itself. When the app comes to the front, or the charger or the computer is there, a voice that failed is tried once more.
- Reasons that pass by themselves (an engine that is being built, too little memory) get up to 30 tries in a row, a second apart (`Tries`). After that the range is "Stopped", until something changes.
- **Shown** in the player sheet: "Waits for the voice", or "Stopped. Lectrice tries again later." Before, both said "Waits for the charger", with the charger plugged in.

| Depends on it | Same rule? | Now |
|---|---|---|
| A range whose start fails (a damaged book) or that ends early (a full phone, a full cache) | yes, it was started again every second, too | stops after the tries |
| A removed book whose range still waited | yes, for up to 14 days | the range goes with the book |
| An export whose voice model was deleted, isn't known, or doesn't fit into memory | yes, it "waited while you listen" for as long as the app ran | paused after the tries, with the reason; goes on with the voice, or when the app is opened |
| An export whose engine fails to load | no: the core pauses it itself | untouched |
| A range on the computer | another: a computer that refuses is asked every 30 s | untouched, with a test; without a voice on the phone it can't run and waits, too |
| Read-ahead | no: it follows what is heard and asks for nothing without an engine | untouched |
| The computer helper | no: it loads the voice only when something happens | untouched |
| A voice download that was cut off by the end of the app | no: it waits for "Resume" | the range says "Waits for the voice" from the start and goes on when the download ends |

**License texts** are loaded in pieces and no longer kept with the screen's state: the new list of the Rust libraries (`rust-crates.txt`, written by `scripts/licenses.mjs`) has 390 kB, near to what Android lets an app keep.

Not seen on a phone yet: the new words in the sheet and on the export page, and the license page.

## Mobile data only after a yes (2026-12-24)
**Cause.** Only the first start of a download asked about mobile data. Going on with a paused one didn't, and since it works after a restart of the app that can be days later on another network. The export page never asked. "Wait for Wi-Fi" was kept beside
the part file, but the other answer wasn't, so nobody could tell "yes" from "not asked".
- Both answers are kept now (`<model>.wifi-only`, `<model>.any-network`), and `needsNetworkChoice` is the one question for all: the first start, Resume, Try again, and the export page. A download from 0.1.0 has no answer, so it asks.
- **Without an answer a download uses Wi-Fi only.** One that began on Wi-Fi used to go on over mobile data when the Wi-Fi ended; now it says "Waiting for Wi-Fi". To use mobile data all the same: Pause, Resume, "Download now".
- Untouched: an import from a file and the model that is in use need no network; the link to the computer is Wi-Fi by itself.

## N5 and N6: notes on bookmarks (2026-12-24)
Spec: main repo, `docs/2026-12-24-reader-buttons-and-notes-spec.md`, option A everywhere. The core's contract is in its `quality-of-life-core.md`, the page's rules in `quality-of-life-page.md`.

| Part | Where |
|---|---|
| What a press does (`shared-cases/bookmark-press.json`), the note's text and its limit | `core:model`, `Notes.kt` |
| Reading waits and goes on (`shared-cases/note-resume.json`) | `core:model`, `NotePause`; the player tells it what happens |
| Which sheet is open, when it is saved, what Undo brings back | `NoteWriter` |
| Notes that aren't saved yet, over the end of the reader and of the app | `UnsavedNotes` (`core:model`), `ReservedNotesFile` (`core:data`) |
| The sheet, the message | `NoteSheet`, `BookmarkMessageBar` |
| What a locked phone may do | `ListeningGuard`, `ReaderUiState.showsOnlyListening` |

- **A note replaces the name** in the bindings, the repository, the list, the menus and the texts about backups. The core reads a `name` of the older test builds as the note, also from their backups.
  The limit comes from the core (`max_note_chars`).
- **One rule for every Bookmark button** (player sheet, Listen view, menu of a held sentence): the first press saves, the next one opens the sheet. "Remove bookmark" is in the sheet and the menu; the list keeps "Delete" with its line.
- **Saving:** every 2 s while something new is typed, when the app goes out of sight, and with every way of closing. When that isn't possible, the sheet comes back up with the text and the reason. "Remove bookmark" always leads out.
- **The field keeps its text itself.** `NoteWriter` knows it, too; the screen's state doesn't, so a letter doesn't draw the reader again. At the moment Android saves the screen, the text is asked for (`KeepNote`).

**No note gets lost** (after the review of the notes)

| Case | Now |
|---|---|
| A press on Bookmark while the list isn't read, couldn't be read, or a change is under way | The press waits for the list. Marking a sentence and giving it a note are two calls (`addBookmark`, `setNote`), and the first one never touches a note, in the core as well |
| The core refuses a note, or the Undo of a removed bookmark | The note is kept until it is saved or its bookmark is removed, and its sheet comes up with it. A bookmark without a note gets its message or its line again |
| The reader goes away with the sheet open, because another app sent a file | The changes of a book run in a lane that outlives the reader, and the next reader of the book waits for its end. If the note is refused, the library says so |
| The phone is full and the app is ended | The unsaved notes are in two files in `noBackupFilesDir`, which take turns, so one that is cut off leaves the other. Their room (64 kB each) is taken at the first start and only written over later, because a full phone gives no new room |
| Afterwards | Tried again when the app comes to the front, the library is shown or the book is opened. A note that was changed elsewhere meanwhile, by a backup, isn't written over: the sheet opens with the unsaved one, and Undo leads back |
| Letters typed while a slow save runs | The last text wins: one change after the other, and the sheet closes only when nothing is left to save |


**Reading waits.** The player does it, not the screen, because Play and Pause also come from the lock screen, the notification, headsets and cars.
- Whatever somebody else decides ends the waiting: play, pause (also one that arrives while nothing plays), next, a jump, another app that takes the sound for good, a headset that is pulled out.
- **A phone call** doesn't end it, also when its screen hides the app. A note that is closed during the call goes on when the call is over; started at once, it would speak into the call.
- Out of sight for any other reason: after up to 2 minutes (`NotePause.SHORT_LOOK_MS`, without the time of a call) reading still goes on when the note is closed. After more it stays paused.
- An ordinary pause otherwise: the sleep timer stands still, and after 5 minutes the step back applies.

**Over the lock screen** a bookmark can be set and that taken back. Everything that reads or writes a note asks to unlock first, "Add a note" and the other Undos as well. With the sheet open the window goes behind the lock screen, and the sheet isn't
drawn while the phone is locked.

**Never seen elsewhere:** notes go into no notification, no media title and no log. `Bookmark`, its rows, found places and the sheet's state leave the words out of `toString`. In the recent-apps picture a sheet that is open is seen as the
book's own text is.

**Changed with it**
- `BottomSheet` keeps its stop when its room changes. It went to the stop nearest to its old place, so a sheet that isn't of full height closed when the keyboard came up. The speed and sleep sheets have the same rule when the phone is turned.
- `Countdown` came out of `BackOffer`: the time of the bookmark's message stands still, too, while it is covered.
- An answer of the core to an older change of a bookmark no longer hides a newer one. After a refused change the list counts as unknown until it was read again.
- TalkBack: a sentence with a bookmark has three actions, so whole sentences are counted now, up to Android's limit for one paragraph.

- The Listen view took the focus when the phone was turned, also under a sheet, so the keyboard closed and letters were lost. Now only when nothing covers it; the same for the search field over it.
- A text with half an emoji, from a broken paste or a query cut at 200 characters, ended the app: the bindings can't hand it over. It is an ordinary `RequestInvalid` now, and a note leaves the half out.

**Backup.** A restore keeps the note that was changed later. `notes_replaced` and `notes_not_used` have a line each in the report, and the question no longer says "Nothing is deleted".

**Exports.** `waiting_for_other_speech` of the core is in the bindings. The export page and the notification say that the export waits, as they do for another voice model (`AudioExport.isWaiting`).

**N6:** the core finds the words in the notes. They stand between the chapters and the text, and a saved change searches again.

**Checked on the Galaxy S10+** (Android 12, debug app, invented books, volume 0; the app's data was put aside before and back afterwards, byte for byte)

| What | Seen |
|---|---|
| Setting, message, "Add a note", sheet, list, menu of a held sentence, find | as in the approved pictures, dark and light |
| Keyboard | the sheet stands on it; 411 dp, 360 dp with 200 % font, and on its side at 100 and 200 %. A note of 1,000 characters scrolls, the cursor stays in view |
| Reading waits, 12 cases with media keys and a second sound | all as in `note-resume.json`: also paused before, play and pause pressed meanwhile, next, another app's sound, a call that ends meanwhile, one that hides the app, and "Done" during a call |
| Sleep timer | still 15 min after 130 s of writing |
| An audiobook file as the source | waits and goes on at the same place |
| Process ended by Android with the sheet open | the sheet comes back with the text, paused |
| The book's folder refuses writing | the reason in the sheet; Back and a press beside keep it open; it survives the end of the process, a file from another app and a force-stop, and is saved at the next start with room |
| Made-up lock (temporary build) | a bookmark is set and taken back; "Add a note" and "Bookmark, open" ask to unlock; an open sheet isn't drawn and comes back with its text |
| Log and crash log | no word of a note |

The call was a second sound with a call's kind of audio focus, not a call; the full phone was a folder that can't be written to.

**Not checked:** the real lock screen, a real phone call, a computer that makes the audio (none was paired; the player waits before anybody makes the sound), TalkBack by ear (labels and actions were read from the accessibility tree), a phone that is really
full, the export page while an export waits, a transfer between two phones.

Gates: 432 JVM tests, `lectrice-ffi` tests (26), clippy, fmt, lint (0 errors) in every module touched, `check-transfer-rules.sh`. The APK names one core, `lectrice-core-features` at `f78254c`.

## After test round 15 on the phone (2026-12-25)

**P15-1, the sheet after a turn.** The player sheet took its half height from Compose's window size, and that stays the one from before the last turn. Measured on the build of round 15: 1008 px high after the phone was upright again, which is
70 % of the 1440 px it had on its side, and so every time until the app was ended. `BottomSheet` now gives the half height the room it has itself (`halfHeight`), and nothing in the app asks for the window size any more.
It is at least 480 dp. On its side the wrong size had hidden another fault: with the right one the sheet stopped at 70 % of 411 dp, without Chapters, as it already did when the app was started on its side.

| Depends on it | Same rule? | Now |
|---|---|---|
| The player sheet, from the reader and the Listen view | yes, the only one with a height of its own | fixed |
| Default voice (half of the sheet's own height), all other sheets (as high as their content or the room) | no window size in them | untouched, looked at |

**P15-2, a note and another app.** Going out of sight ended the waiting at once. Now it is counted: after up to **2 minutes** (`NotePause.SHORT_LOOK_MS`) "Done" goes on reading, after more it stays paused. Long enough to look something up; later nobody
expects the phone to speak. As before, play, pause, a jump, a pulled-out headset and another app that keeps the sound end the waiting. A call doesn't, and its time isn't counted. `background` in `note-resume.json` means the longer absence.

**P15-3, typing without a pause.** Each letter put the saving off. Now the first letter after a save starts the 2 s, and the next ones don't move them.

**P15-4, left as it is.** A note that was a bookmark's name in a test build has no time, and the core takes the other note only when it was *surely* changed later. Only test builds wrote such names, the rule is there so that no note is lost on a guess,
and changing it would mean another core. The report after the restore says that a note wasn't used.

**Seen on the Galaxy S10+** (debug app, invented book, volume 0; the app's data was put aside before and back afterwards)
- **P15-1:** the player sheet opened upright, on each side and upright again, turned while open, and with the app started on its side: the same height every time the phone is upright (67 %), all of the sheet on its side. At 411 dp, and at 360 dp with
  200 % letters. There, on its side, Chapters and Find need a scroll, because the title fills the room. Every other sheet of the reader, the Listen view and Settings has the same height before and after the turns.
- **P15-2:** goes on after 3 s in another app, 5 s at home and a look at the notifications; stays paused after 130 s, and when play and pause were pressed in the other app.
- **P15-3:** 52 letters in 7.6 s and 78 in 3.8 s, each followed by a force-stop: the last 1.5 and 1.6 s were missing. On the build before, none of the 52 letters was kept.

Gates: 436 JVM tests, lint (0 errors) in every module touched, `check-transfer-rules.sh`. No Rust was touched, here or in the core.

## Paused and closed: work that went on (2026-12-25)

**The question:** "when I just pause the reading and close the app, does the background work that tries to create 10 min ahead still work?" Yes, it did. The rule since then: paused and the app left, swiped away or ended, no speech is
made ahead any more. What somebody started goes on: reading aloud with the screen off or another app in front, exports, a chapter that is prepared, downloads.

| Case | Before | Now |
|---|---|---|
| Paused, then home, another app, the library and home, screen off | 60 s more on four cores | nothing more is planned. The player still fills its own buffer (at most 15 s of speech) |
| Paused, then swiped away | the same; the media service with its notification stayed for up to 10 minutes, the voice (about 600 MB) for 5 | stops, service and notification go at once, the voice after 3 s |
| Paused while the voice gets ready or catches up, or during a call; a voice that fails | **no end:** all 10 minutes were made (30 with a computer), and the voice was never let go | like every pause |
| Paused with the app open; a headset pulled out | 60 s | 60 s, on purpose (below) |
| A call that goes on | the whole call long | 60 s; the reading goes on after the call |
| Sleep timer; end of the book | stops at once; nothing left to make | the same |
| A book that was only opened, with a computer paired | the link and the search for the computer stayed while the process lived | end when the app is left |
| A chapter prepared on the computer, the book paused | the computer also went on with the listener's 30 minutes | only the chapter |
| A voice sample, a jump or another book while paused | the voice was loaded and stayed without limit | it goes after 5 minutes |
| An audiobook file as the source | no voice, no read-ahead | the same |
| Wake lock | only while it plays | the same |

**Causes**
1. The governor didn't know whether the app is on the screen. Now it does (`isAppInFront`).
2. The player only told `isPlaying`, which doesn't change when somebody pauses while it waits for speech. `ReadingWatch` tells each change: under way, interrupted by a call, stopped.
3. A request for speech that was on its way when the read-ahead was stopped planned it again. The stop is repeated after such a request (`ReadAheadController.speak`).
4. The 5 minutes until the voice is unloaded only started when somebody let it go, not after a load that nobody held.
5. Swiped away, the media service asked to stop, but the app's own controller kept it bound, and Media3 kept it in the foreground (seen on the phone).
6. `stop()` (a book is removed while it plays) left the wish to play in the player, so the next book counted as playing.

1 to 4 have tests that failed first. 5 and 6 are in code that needs Android: seen on the phone, before and after.

**Why a minute with the app open.** It makes 1 to 3 minutes of reserve, and never the whole 10. After coming back Play starts at once from the player's buffer, and the next minutes are planned again at that moment, not only when the buffer runs low.

**Depends on it, looked at:** an export or "Prepare" runs in the work service, which holds the voice, also while it is still being loaded. One that is asked for with the last touch before the swipe holds it a moment later: that is what the 3 seconds are for.
A download needs no voice. "Prepare" on the computer keeps the link, now also between the request and the start (`PrepareCenter.needsHelper`).

**Also fixed**
- Play while a book opens or is updated went to the player, which still held the book before, and started that one: it was the only button of the pill that wasn't disabled. Now it is for this book. The button shows that it waits, a second press or leaving
  the reader takes it back. Taps in the text, next, previous and Back don't reach the book before either.
- `stop_read_ahead failed: SpeechEngineUnavailable` after a start: harmless, because the plan and its queue go with the voice. Stopping without a voice is no failure any more.
- The search for computers on the pairing page ended only with the page; now it also ends when the app is left. A computer that is lost while nobody listens no longer makes the phone load its own voice. (Both from the code, no computer was paired.)

**Looked at and fine:** page pictures and the search in a book end with their screen. Pictures that an import had to leave out are drawn for 60 s at most, three times per book. Updating a book ends when the reader is left. The new-phone file is written once, a
second after leaving. A download without a network looks every 3 s, with its notification.

**Measured on the Galaxy S10+** (debug app, invented book, on the charger, volume 0; the core as published in 0.5.0, so the phone's fix works alone)

| After the pause | Build of round 16 | Now |
|---|---|---|
| Home | 240 s of processor time in 64 s, 14 new clips, then quiet | 26 and 37 s, 2 and 3 clips, quiet within about 20 s |
| Swiped away | 237 s, 14 clips; service in the foreground and 614 MB to the end of the measurement | 6 and 15 s, 1 clip (the one being made); no service from the first look on, the voice gone after 4 s, 318 and 341 MB |
| While the voice gets ready, then home | 832 s and 46 clips in 214 s, and no end in sight | 62 to 103 s, 5 or 6 clips, quiet within 20 to 40 s; 4½ hours later still the same 6 clips, no service, 237 MB |
| Plays on behind the home screen | not measured | 350 s, 25 clips in 87 s: goes on as it should |
| Home for 20 s, back, Play | not measured | plays after 0.2 to 0.3 s; 13 new clips in 45 s |

- **An export under way, the book paused, the app swiped away:** went on to 16 of 16 sentences in 15 minutes with its notification and wrote the file; its service ended by itself, and the voice went five minutes later to the second (976 MB, then 417).
- **Play while a book is updated,** with another book in the player: that one stays paused, and the new book plays when it is there (24 s). Two presses: the button waits, then doesn't, and the book stays paused.
- **A playing book removed, another one opened:** the build of round 16 showed "Pause" for it; now it shows "Play".

**Not checked on the phone:** the screen off (nobody may lock it; it takes the same way as home), a real call, a headset, a paired computer.

**For the next version:** an import has no notification of its own, so Android may end it when the app is left or swiped away. A sample that is still being made is played even if the app was left meanwhile. The decoder of an audiobook file stays open while the
process lives. The player's own buffer could stop at the current sentence. Another app that borrows the sound for hours keeps the player awake.

Gates: 475 JVM tests, `lectrice-ffi` tests (27; 7 need a voice model or PDFs and were left out), clippy, fmt, lint (0 errors) in every module touched.
