# Footnotes and the fifth round (2026-12-20)

Branch `feature/images` (local, not pushed). Core side, rules and measurements: `lectrice`, branch `feature/cleaner-order-images`,
`docs/progress/cleaner-order-images.md`. UI brief: `docs/2026-12-20-footnotes-ui-brief.md` there.

## What changed
- **Footnotes** are blocks of their own (`BlockKind.Footnote`), small and grey under the paragraph with their mark.
- **"Read footnotes aloud"** in the player sheet, on the export page and in the settings; off at first. It travels with "Read code & tables
  aloud" as one value, `ReadAloud`, through the FFI, playback, prepared ranges and exports. A range prepared by an older version says
  nothing about footnotes, which counts as off.
- **Resume after a kill:** the saved place is the sentence that is playing, at any moment. A test stops the clock every 100 ms.
- **Pictures over the memory budget** stay at their reduced size; they were scaled up again.
- **Import of a voice model:** another app that stalls while it hands over the file no longer blocks a download from being installed.

## Checked
140 unit tests, lint, the FFI's clippy and tests, and the debug build.

## Not checked
Nothing ran on a phone: the two switches at 200 % font, TalkBack on a note, and how long a book of 1,000 pages takes to import.
