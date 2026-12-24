# Images in the Android reader: UI brief (Opus → Fable, 2026-12-20)

Core and data: `lectrice` repo, `docs/2026-12-20-images-spec.md`. Look: the phone frames of option A in
`lectrice` `design/2026-12-20-images-options.html`, dark theme choice 1. The data layer is done: `ReaderBlock.figure`
(`ReaderFigure`: image, caption, pageLabel), `FigureImage` (id, pixel size, columnShare) and
`LibraryRepository.figureImage(documentId, imageId): ByteArray`.

## In the text (`feature/reader`, a new `FigureBlock.kt`)
- A block of kind `Figure` draws, top to bottom: the page chip if `chipBeforeBlock` is set (as `BoxBlock` does), the picture, the
  16 dp paragraph gap (4 dp when a caption follows). Side padding like the text.
- Width = `columnShare` × text width, centred; height from `width`/`height`. **The space is there before the picture is**, so the
  text never jumps: flat `bg2`, 6 dp corners, no spinner. The picture fades in over 150 ms (none with `LocalReducedMotion`).
- The picture keeps its own colours on white with 6 dp corners; in the dark theme it is dimmed to 90 % brightness.
- No `image`, or loading or decoding fails: a one-line `bg2` box with a `line` border: "This image couldn't be shown. It's on page 37 of the PDF."
- Tap opens the viewer. TalkBack: the caption, else "Figure on page 37"; the action is "Enlarge". A figure has no sentence: it is
  never highlighted, and tapping it doesn't move playback. Follow-scroll keeps working for the sentences around it.

## Memory (matters most)
- Bytes are fetched and decoded only for items `LazyColumn` composes (it already keeps only what is near the view).
- Decode off the main thread with `BitmapFactory`: first `inJustDecodeBounds`, then an `inSampleSize` so that the bitmap is the
  smallest power-of-two reduction that is still at least as wide as it is drawn. Photos (JPEG) as `RGB_565`, PNG as `ARGB_8888`.
- A small `LruCache` for the reader screen, sized in bytes (1/16 of `Runtime.maxMemory()`, at most 24 MB), emptied when the screen
  goes and on low memory. Cancelled items stop their work. Never recycle a bitmap by hand.
- The sample-size and layout maths are pure functions with JVM unit tests.

## Viewer (`FigureViewer.kt`)
- Full screen over the reader (the app's own dialog or overlay pattern), dark backdrop, picture fitted to the screen, caption under it
  (at most 4 lines, then it scrolls), Close button top right (48 dp target). Back, Close and a tap on the backdrop close it.
- Pinch zoom 1–5×, double-tap switches between fit and 2.5× at that point, drag moves a zoomed picture, always within its edges.
- It decodes its own larger bitmap (long side at most 2400 px) and drops it on close. Playback goes on while it is open.
- Survives rotation (saveable: which figure is open).

## Rules
- Kotlin + Compose as the code around it: `LectriceTheme` colours and type, strings in `strings.xml`, no new dependency, no Telegram code.
- Pass the loader in from the screen/ViewModel; the composables don't know the core.
- No visible scrollbars. 200 % font and 360 dp width must work.
- Tests (JVM): sample size, layout size, zoom limits, the failure state.
