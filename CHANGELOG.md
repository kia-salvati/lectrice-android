# Changelog

What changed in Lectrice for Android, in plain words. Versions follow [Semantic Versioning](https://semver.org/spec/v2.0.0.html); while in beta (0.x), a new
minor version can change saved data. The cleaning of PDFs is made in the shared core: its
[changelog](https://github.com/kia-salvati/lectrice/blob/main/CHANGELOG.md) has the details.

## [Unreleased]

### Added
- **The page** (⋯ → The page, and Settings → Reading): three ready pages (Usual, Airy, Clear letters), or one thing at a time: letters (also Atkinson Hyperlegible and OpenDyslexic), lines, spacing and width. A change shows at once, and
  the line you read stays where it is.
- **Seven papers:** cream and two with strong contrast came to system, light, dark and black.
- **Two larger text sizes,** and two fingers on the text change the size.
- The paragraphs that aren't read can be paler. Off at first.
- **Keep the screen on** while it reads and the page follows. Off at first; a pause, a call or scrolling away ends it.

### Fixed
- On a phone on its side and on a tablet, the lines ran over the whole width. They are 640 dp long at most now, in the middle.
- "Previous" on the lock screen, on a headset and in a car goes back one sentence. It started the same sentence again.
- A voice sample ends when you leave the list, the screen or the app, and the book always goes on after it.
- Adding a large PDF goes on when you swipe the app away. A notification says so, without the file's name, and another one if the PDF couldn't be added.
- When you open one book right after another, the last one is always the one that is played.
- Importing a voice from a file no longer takes the buttons away from another voice whose download is paused.
- The file of an audiobook is closed when you open another book or go back to the phone's own voice.
- When the phone's sound output doesn't work, the reading stops and says so. It left out one sentence after another.
- A sentence that can't be read is asked for twice, not eight times, so the silence before the next one is shorter. If it is the last one before the sleep timer, the timer stops there.
- "Try again" on the banner starts the reading again. It only loaded the voice.
- When the voice has stopped, the buttons in the Listen view and in the player's sheet still work.
- When the voice stops while the Listen view is open, the view says why, with "Try again". The reason stood only in the text under it.
- "Try again" on a book that couldn't be opened tries again. It led back to the library.
- A book that you remove in Settings → Storage no longer takes the "Undo" of a book with it that you removed in the library just before. The question there says that it can't be undone, and that an export of the book ends.
- While the reading is paused, a sentence that can't be made no longer moves your place in the book.
- With OpenDyslexic the lines were further apart than meant.

## [0.2.1] - 2026-12-25

Uses the core 0.5.1, like 0.2.0.

### Fixed
- **The voice "Full quality" can be downloaded again.** Since 26 October 2026 its download always failed, in 0.1.0 and 0.2.0: the file at the address Lectrice used, which belongs to another project, was replaced by a different
  one. Lectrice noticed that it wasn't the expected file and refused it, after loading it twice. It now comes from a copy of the original file that we keep ourselves. "Fast" and "Small" were never affected, and a voice you have
  installed stays as it is. An unfinished download of Full quality from the old address is removed and starts again.
- When the file on the server isn't the one Lectrice expects, it says so, before the download when the size already differs, and no longer blames your connection.
- After a change of the voice model, the old one could in some cases stay in memory until the next Play. It now goes after five minutes without use, or when the app is closed.

### Behind the scenes
- Every day GitHub checks that each voice Lectrice offers can be downloaded and is the right file.

## [0.2.0] - 2026-12-25

Uses the core 0.5.1.

### Added
- **Pictures and footnotes** of a book are kept, at their place. Pictures open larger; footnotes are read aloud if you want.
- **Find** for words, bookmarks and chapters in one sheet. Hold a sentence to set a **bookmark**, with a note if you like.
- **The original page** of the PDF, by a tap on a page number.
- **Back** after a jump, and a step back of one or two sentences after a long pause, also from the lock screen.
- Speeds in steps of 0.05. The speed and the voice picked last are used for every book.
- **Backup** of places, bookmarks with their notes, book names and settings, also between phone and computer. The file shows which books you read, and your notes.
- **A move to a new phone** takes settings, places, bookmarks with their notes, and book names along. No PDFs, no audio and no pairing. Nothing goes to a cloud backup.
- Books can be renamed. A voice model can be imported from a file. Imports and updates of a book can be cancelled.
- The voice models say which model and build they are.

### Changed
- PDFs are read in a process of their own. A PDF that breaks it ends in a message.
- The player sheet is in groups: where you are, how it sounds, the book.
- Over the lock screen, the Listen view offers listening only; everything else asks to unlock.
- Saved books are cleaned again once, when you open them the first time. Places and bookmarks stay.

### Fixed
- **A chapter that waits to be prepared no longer costs battery** when no voice can be loaded, the phone is full, or the book is gone. Lectrice tried again every second for as long as the phone was
  charging. Now it says what it waits for, stops, and goes on by itself when the voice is there or the app is opened. An export whose voice is missing does the same.
- **A paused book no longer works in the background.** Lectrice went on making the next minutes of speech for up to a minute after you left it, and for much longer when you pressed pause while the
  voice was still getting ready. Now it stops as soon as the app is left. Swiped away while paused, it also gives back the memory and the notification at once. What you started yourself goes on: reading aloud, exports,
  chapters being prepared, downloads.
- Play while a book opens or is updated starts that book, not the one before. A second press takes it back.
- **Voice downloads:** a complete one is finished as soon as every byte is there, a stuck one goes on by itself, and one that was cut off by closing the app can be continued or cancelled.
- **Mobile data:** a voice download uses it only after you said yes. Lectrice also asks before a paused download goes on, and on the export page. Without an answer it waits for Wi-Fi.
- A voice that needs more memory than is free is refused with a message.
- The place is saved when a sentence starts. A full phone that can't save it says so.
- An audiobook file that was deleted or moved is named, and the phone's own voice can go on at the same sentence.
- Every PDF that can't be opened is named, also when several come at once.
- The sleep timer always stops at the end of a sentence, with a fade.
- Changing the voice or what is read aloud no longer starts the sentence again.
- Large letters on narrow phones: buttons and names no longer run into each other.
- **After the phone was turned,** the player sheet opens at its usual height again, with Chapters, Find, Bookmark and the speed in view.

### The newest parts
- **Notes on bookmarks:** up to 1,000 characters with their line breaks. The first press on Bookmark saves the sentence and offers "Add a note"; another press opens the note, also from the menu
  of a held sentence and in the list. A press never deletes, and what was changed or deleted can be undone for 8 seconds.
- **Reading waits while you write a note** and then goes on, also after a phone call or up to two minutes in another app.
- **No note gets lost** (it is saved every two seconds while you type) when the phone is turned, the app is ended, another app opens a file, or the phone is full: a note that couldn't be saved is kept and tried again.
- **Find** also finds words in your notes, and a backup holds them. Where a note is different on both sides, the one changed later stays, and the report says how many gave way.
- **Over the lock screen** a bookmark can be set. Notes are shown and written only after unlocking. A note is never read aloud, exported or written to a log.
- **An export that waits because you are listening says so,** and its time left no longer counts the waiting.
- **A chapter title that the end of a page cut in two** is one entry in the list of chapters.

### Safety
- Stricter checks of PDFs, audiobook files, backups and files from other apps. Please update the desktop app, too.

### Known limits
- Phones of about the class of a Galaxy S10+ can pause for a moment between sentences when they make the speech live. Prepare chapters while charging, or let a computer help.
- **Moving to a new phone:** update the old phone to this version first and open Lectrice there once. Version 0.1.0 can't hand anything over yet.
- Not on Google Play, and no automatic update.
- Going back to 0.1.0 needs a new installation, which deletes the app's data.

## [0.1.0] - 2026-11-14

The first release, with the core 0.4.0.

[0.2.0]: https://github.com/kia-salvati/lectrice-android/compare/v0.1.0...v0.2.0
[0.1.0]: https://github.com/kia-salvati/lectrice-android/releases/tag/v0.1.0
