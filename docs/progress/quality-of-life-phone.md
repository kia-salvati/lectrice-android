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

**Seen, not changed here:** on a 360 dp phone with 200 % font, the export page breaks the text of a voice model that isn't downloaded into one
letter per line, because its download button takes the width. It is the same on `feature/images`.

## For A2 and A3
- `lectrice-ffi` compiles against the new core with two placeholders: `save_position` passes `listened: false` (so the core keeps no time of
  listening), and `Adapters.page_source` is `None` (pages can't be drawn yet: pass the `IsolatedPdfReader`, the same object as `pdf_source`).
- `FsWaitingPlaces` is in `Storage`, not in `assemble_services`: it guards its file with a lock and the services are assembled more than once.
- `ErrorName` mirrors the core's registry, and a Rust test compares the two: every new core error needs its line in `ErrorName.kt`.
- `sharedCases("….json")` in the `core:model` tests reads any file of `shared-cases/` (jump history, step back and sleep timer are there).
- A3 groups the player sheet: `SpeedControl` is one call there and brings its own label.
