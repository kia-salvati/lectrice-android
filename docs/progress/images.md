# Images in the reader (2026-12-20)

Branch `feature/images` (local, not pushed), from `main` at `85cd5d9`. Core side and limits: `lectrice`, branch
`feature/cleaner-order-images`, `docs/2026-12-20-images-spec.md`. UI brief: `docs/2026-12-20-images-ui-brief.md`.

## What was built
- **FFI:** `BlockKind.FIGURE`, `BlockRecord.image` (`FigureImageRecord`: id, pixel size, column share), `figure_image(document_id,
  image_id)`, and `figure_source` in the composition. The new order and cleaning rules come with the core.
- **Reader:** a figure stands at its place with its caption and keeps its space while it loads, so the text never jumps. A tap opens
  the viewer (pinch 1 to 5 times, double tap, drag; Back, Close or a tap beside the picture closes it). Never highlighted or spoken.
- **Memory:** bytes are fetched and decoded only for items near the view, off the main thread, at most two at a time, reduced to
  the size they are drawn at. The cache holds 1/16 of the app's memory, at most 24 MB, and empties when memory is low.

## Checked
Unit tests (111, of which 18 for figures), FFI lint and tests, and the debug build.

## Not checked
Nothing was tried on a phone (the tester has the S10+): real gestures, TalkBack, memory with a book full of pictures, and opening
a book saved by 0.1.0, which is cleaned again first. After closing the viewer, TalkBack focus does not return to the figure.

## Before merging
The branch needs the core that has `figure_source` and `figure_image`. `Cargo.toml` still pins core `v0.4.0`, so it builds only with the
local path override (`.cargo/config.toml`) until that core is released and the pin moves.

## Together with the download fixes
`fix/model-download` is merged in. After the tester's phone report: a height limit for figures, pictures decoded at the size they are drawn (the
cache was already limited), and a message of its own for an empty PDF. 117 unit tests pass and the debug APK builds. `:app:lintDebug` reports 13
errors (a missing opt-in marker for a media API) in three files neither branch changed. Not tried on a phone.
