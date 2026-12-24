# Fixes after the black-box reports 1 and 2 (2026-12-20)

Branches (local, not pushed): `feature/images` here, `feature/cleaner-order-images` in the main repo (core and page). The desktop
repo needed no change. UI brief: main repo, `docs/2026-12-20-qa-round-3-ui-brief.md`.

| Bug | Cause | Now |
|---|---|---|
| A1 no import of a voice model | it existed only on the first-run page, which nobody sees again once a model is installed; a finished or paused download also kept its button off | "Import from a file…" is on the voice model page too. The file is checked by SHA-256 and unpacked by the same code as a download. It waits only for a running download |
| A2 empty PDF | fixed before | the core names an empty file (tested), and the phone has a text for that name |
| A3 one sentence early after a kill | the place was saved up to 5 s late | saved when the sentence starts, at most once a second, never the same place twice, one write at a time |
| A4 "1 pages", "document.pdf" | fixed plural; the name came only from the sender's provider | "1 page". The provider's name, then the title the sender gave, then a file name in the address. The book is imported under the name the question showed |
| Lint, 13 errors | the app container was marked with Media3's "unstable" marker, which passes to everything that uses it | the container opts in itself, so nothing is passed on. Lint is not switched off |
| N19 opening an older book | the page had no way to know | page and desktop: "Updating this book…" with the reason (new `GET /api/documents/{id}/summary`). The phone had a short text; the reason is added |
| N20 old audio stays | nothing deleted it | the core deletes a book's cached audio when it cleans the book again |
| N21 exported audiobook not mentioned | desktop: it was mentioned already (see the tester's `remove-dialog.png`). Phone: the numbers were never filled in | phone: the checkbox, its size and a note on where the file stays; the Storage screen's question says it too |
| N22 "• 1." | the bullet was always drawn | the number only, on the page and the phone |

## Choices made here, easy to change
- The import button stands under the last model card. After an import there you stay on the page; "Use this" switches to the new model
  when another one is in use.
- The file picker shows every file: file managers name a `.tar.bz2` in many ways, and a wrong guess would grey it out.
- A refused file also says that its download may be incomplete.
- The library no longer cleans an older book in the background to fill its "Continue" card. The card shows no chapter and no time left
  until the book is opened.
- Exported audiobooks are kept unless the box is ticked. Files saved to Audiobooks are not mentioned, because Lectrice doesn't touch them.
- Numbers hang where the bullet would be. Items with letters ("a)", "(b)") are treated the same way.

## Limits
- Books cleaned again by an earlier test build keep their old audio until the size limit removes it.
- The sender's name can't be read when the sending app gives no permission for the file. `adb shell am start` with a SEND intent may be
  such a case; then the question still says "document.pdf".

## Checked
Core, desktop, FFI and page suites, clippy, fmt and the page's lint pass; Android unit tests pass, with one real released model
archive imported through the installer; `:app:lintDebug` has 0 errors. The page's two changes were looked at in a browser. **Not
tried on a phone**, and no older book was opened in the real desktop app: both are the tester's next round.
The round 4 test builds use core commit `2ce2312`.
