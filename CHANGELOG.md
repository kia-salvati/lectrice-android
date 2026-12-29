# Changelog

What changed in Lectrice for Android, in plain words. Versions follow [Semantic Versioning](https://semver.org/spec/v2.0.0.html); while in beta (0.x), a new
minor version can change saved data. The cleaning of PDFs is made in the shared core: its
[changelog](https://github.com/kia-salvati/lectrice/blob/main/CHANGELOG.md) has the details.

## [Unreleased]

## [0.3.0] - 2026-12-30

Uses the core 0.6.0.

### Added
- **The reading goes on wherever you go in the app.** Opening another book or adding a PDF no longer stops it. It stops when you stop it, when the sleep timer ends, and at the end of the book.
- **Natural pauses** between sentences, paragraphs and titles. The voice went almost straight on, also after a title. A book takes longer this way, a technical one 10 to 14 %. In Settings → Listening → Pauses you choose Short, Natural or
  Long, and can hear each one first; **Short sounds as before.** An audiobook gets the pauses that are set when you start it, and one that isn't finished yet keeps those it was begun with.
- **Words from Lectrice:** short forms, numbers and signs are read as people say them. "Henry VIII" is "Henry the Eighth", "$3.5 million" is "3.5 million dollars", and "Dr. Smith" is "Doctor Smith". Settings → Listening has the whole
  list, with examples, and you can switch off what you don't want. The page still shows what the book says.
- **A small player on every other screen,** with previous, play and next. A press on the book's name leads back to the sentence that is read.
- **Look into another book while you listen.** It opens where you left it. "Listen to …" with its title, or a press on a sentence there, goes over to it, and for ten seconds "Go back" leads to the book before. While you write a note there,
  the reading waits, and then goes on.
- **The page** (⋯ → The page, and Settings → Reading): three ready pages (Usual, Airy, Clear letters), or one thing at a time: letters (also Atkinson Hyperlegible and OpenDyslexic), lines, spacing and width. A change shows at once, and
  the line you read stays where it is.
  - Seven papers: cream and two with strong contrast came to system, light, dark and black.
  - Two larger text sizes, and two fingers on the text change the size.
  - The paragraphs that aren't read can be paler. Off at first.
  - The screen can stay on while it reads and the page follows. Off at first; a pause, a call or scrolling away ends it.
- **A PDF that you open from another app is shown at once,** and your book is read on. When you add a PDF in Lectrice while you listen, a message says that it is there, with "Open".
- **An audiobook of any book:** hold the book in the library and choose "Export audiobook". You can listen to another one meanwhile.
- **The library says how long is left to listen in each book,** at your speed and with your pauses, and how long a new book is. Beside it stands New, the percent, or Finished.
- A backup and a move to a new phone also take the look of the page, the pauses and the words you switched off.

### Changed
- **Another voice model no longer stops the reading.** The sentence you hear ends in the old voice, and after a moment the next one comes in the new one. If the new model can't be loaded, Lectrice goes on with the one before and says so.
- The book you listen to is the first one in the library, with moving bars. The card "Continue listening" is there as long as you haven't listened since the app was started.
- **"Continue now" at a paused export holds while the phone saves battery.** The audiobook is made to its end, also with battery saver on or a low battery, until you pause it yourself. It was paused again at once. While the phone is hot the
  button isn't there: the export goes on by itself when the phone has cooled down.
- An export that is paused says why, on its page and in its notification. One that waits for another audiobook says that, too; it could say that it waits while you listen. Settings → Storage shows both.
- The time that is left counts the pauses. While you listen from an audiobook file, it comes from the file.
- The sleep timer goes on when you go over to another book. If it was set to the end of the chapter and the new book has no chapters, it goes off, and a message says so.
- A place that you found in the text is only shown. The voice stays where it is until you press a sentence.
- What Lectrice has to say about the reading is seen on every screen, not only in the book.
- When Android has ended the app in the background, the book you listened to is back, paused, also if you had left it for another screen.

### Fixed
- **Paused and closed, Lectrice no longer works in the background.** It already made no more speech ahead, but the player still made its next few sentences, up to 20 seconds of full work on a slow phone. Now only the sentence that is just being
  made is finished. A minute later the voice leaves the phone's memory, too, which frees a few hundred MB.
- **A stop key on a headset or in a car pauses the book.** It went silent, but Lectrice believed that it was still reading, kept making speech, and stayed in the notifications. When you swipe the media card away, everything behind it ends, too;
  some phones, such as those with Android 12, only hide the card and don't tell Lectrice.
- **Lectrice no longer closes by itself** in four cases: when Android's daily limit for work in the background is used up (exports are paused then, and go on when you open the app), when you choose another voice model in the middle of a sentence,
  when the paired computer goes away and there is too little memory for the phone's own voice (Lectrice says so now), and when something unforeseen goes wrong while a PDF is added.
- **An export no longer loses its work when the voice fails.** One sentence that couldn't be read ended the export and deleted what was finished. Now that sentence is left out, and the finished audiobook says how many are missing. After three in a row, or
  when the voice has stopped altogether, the export is paused and keeps its finished parts. It goes on by itself when a voice works again; after three unreadable sentences you decide.
- **Exports go on by themselves** when the phone has cooled down or the battery is charged enough, and after you pressed Play or changed the voice model. They could stay paused until you opened the app. When the app is closed, Android can still
  make them wait for that. "Export paused" goes away then, and isn't announced again each time you open the app.
- When the battery runs empty in the middle of an export, its finished parts are safe, and it goes on from them.
- **Several audiobooks** are finished one after the other, also with different voice models, and each one is announced as soon as it is ready. One with another voice model pushed the first one aside, one whose voice model was missing held up the
  others, and only the newest was announced, at the very end.
- **When the voice stops, you see why and can go on.** "Try again" starts the reading again; it only loaded the voice. Three unreadable sentences in a row, and a phone whose sound output doesn't work, are named now; it always said that the voice
  couldn't start, and without sound output it left out one sentence after another. The Listen view says all this, too, and the buttons there and in the player's sheet still work.
- **With a paired computer, a very long sentence no longer holds up the reading.** The computer refuses such a sentence, and now the phone makes it ahead. It began only when you got there, and a slow phone could be silent for minutes. A chapter that
  you prepare gets ready with it, too: the phone makes that sentence while it charges. It asked the computer for it every half minute, without end.
- With a paired computer, a phone with little free memory, or whose own voice can't be loaded, reads on. Only a sentence that is too long for the computer is left out there. The whole reading stopped, or didn't begin.
- With a paired computer, a sentence that you go to while the reading is paused comes from the computer at once. The phone waited for up to three seconds and then made it itself.
- "Read footnotes aloud" and "Read code & tables aloud" in Settings also count for the book you are listening to, from the next sentence on. They did nothing there until you opened the book again.
- The sleep timer is off once it has stopped the reading. If you jumped to another place in that very moment, it could stay on.
- On Android 10 to 13, Lectrice no longer closes by itself when you press Play in its media card some time after a pause and there is nothing to play, such as when the audiobook file was deleted.
- When you begin to listen with a headset while the app is closed, the media card stays after a pause. It went away after about two minutes.
- When you swipe the app away some minutes after a pause, its media card goes, too. It stayed in the notifications. A headset's Play key still goes on at your place.
- "Previous" on the lock screen, on a headset and in a car goes back one sentence. It started the same sentence again.
- After the app was closed, Play on a book that was read to its end starts it again. It read only the last sentence.
- A book with a few sentences left no longer counts as finished. And at its end a book stands at 100 percent, also when lines come after it that aren't read, such as code or a caption.
- With TalkBack, a book in the library also offers "Export audiobook" among its actions.
- With large letters, a line no longer ends between a number and its percent sign.
- With wide spacing, a paragraph of very many pages no longer stops the app. The room between its words stays as usual there.
- The first screen, without any books, scrolls when the letters are large or the phone lies on its side. The round button covered some of its words, and a line could be cut off.
- On a phone on its side and on a tablet, the lines ran over the whole width. They have a comfortable length now and stand in the middle.
- Adding a large PDF goes on when you swipe the app away. A notification says so, without the file's name, and another one if the PDF couldn't be added.
- A chapter that you prepare while an audiobook is made with another voice model waits for it, and is then made with the voice model you listen with. It was made with the other one, and was of no use for listening.
- An audiobook that is half made can always be cancelled, also when its voice model was deleted or memory is short.
- An audiobook file that you linked with version 0.1.0 is heard at the right sentences again. After its book had been cleaned again, voice and text could be some sentences apart.
- If you press pause or go to another place while another voice model is loading, that holds. The reading began again at the sentence from before.
- Downloading or importing a second voice model no longer interrupts the reading or an export. And an import no longer takes the buttons away from another voice whose download is paused.
- After a change of the voice model, the cards of the models and the time that an export takes no longer go by the speed of the old one.
- A sentence that you start again after you changed the voice is read to its end. It could be cut off.
- A voice sample ends when you leave the list, the screen or the app, and the book always goes on after it.
- A sentence that can't be read is asked for twice, not eight times, so the silence before the next one is shorter. If it is the last one before the sleep timer, the timer stops there. While the reading is paused, it no longer moves your place in the book.
- When you open one book right after another, the last one is always the one that is played.
- When a book opens, when you turn the phone and when you come back from another screen, the page stands at once where it belongs. It could show the beginning or another place for a moment, and after a jump it left the place you had scrolled to.
- When the PDF of an open book is added again and gives a new text, the page shows it at your place. It kept the old text.
- After a PDF has opened over another book and you go back, the buttons of the page work. They did nothing.
- "Try again" on a book that couldn't be opened tries again. It led back to the library.
- A book that you removed in the library can still be brought back with "Undo" when you remove another one in Settings → Storage. The question there says that it can't be undone, that the voice stops if it reads this book, and that an export of it ends.
- A book that you remove on the storage page that Android's settings open is gone from the library at once. It stood there for a while and couldn't be opened.
- When you leave while an audiobook file is being added, no half-made copy of it stays on the phone and takes up room.
- The size that is said before an export counts the whole file. It was about 3 % too small.
- TalkBack says which voice and which read-ahead time is chosen in Settings.

### Known limits
- The time that is left is an estimate, except with an audiobook file. A voice reads numbers and names more slowly, so a technical book can take up to 7 % longer than it says.
- On phones of about the class of a Galaxy S10+ it is silent for some seconds after "Listen to …" and after a change of the voice model, while the first sentence is made.
- No reader with weak eyes or dyslexia has tried the new letters, spacing and papers yet. We don't claim that a letter helps against dyslexia.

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

[Unreleased]: https://github.com/kia-salvati/lectrice-android/compare/v0.3.0...HEAD
[0.3.0]: https://github.com/kia-salvati/lectrice-android/compare/v0.2.1...v0.3.0
[0.2.1]: https://github.com/kia-salvati/lectrice-android/compare/v0.2.0...v0.2.1
[0.2.0]: https://github.com/kia-salvati/lectrice-android/compare/v0.1.0...v0.2.0
[0.1.0]: https://github.com/kia-salvati/lectrice-android/releases/tag/v0.1.0
