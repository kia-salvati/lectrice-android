# Lectrice for Android

The Android app of [Lectrice](https://github.com/kia-salvati/lectrice), a free reader that reads PDFs aloud on your own phone. It cleans a PDF into a calm
reading view and reads it with a natural voice (Kokoro). No account and no cloud: nothing leaves your phone, unless you pair your own computer: then it gets the
sentences to read, encrypted. The only download is the voice, once.

Status: beta (v0.3.0, core v0.6.0). The signed APK is on the [releases page](https://github.com/kia-salvati/lectrice-android/releases); what changed is in
[CHANGELOG.md](CHANGELOG.md).

## What it does
- **Clean reading view:** page headers, page numbers and reference lists go; text, headings, pictures, tables, code and footnotes stay, in reading order.
- **Reads aloud** in 28 English voices from 0.75× to 2×, also with the screen off, with lock screen and headset buttons and a sleep timer.
- **Chapters, search, bookmarks with notes,** and any page as the PDF shows it.
- **Audiobooks:** a whole book as one M4B file with chapters. A book can also be played from such a file.
- **For slower phones:** chapters are prepared while the phone charges, or a paired [computer](https://github.com/kia-salvati/lectrice-desktop) makes the speech, inside your own Wi-Fi.
- **Backup** of places, bookmarks with their notes, and settings, also to and from the desktop app. The file shows which books you read, and your notes.

## Which phones
Android 10 or newer, 64-bit ARM (arm64-v8a). Tested phones: a Galaxy S26 Ultra makes speech more than twice as fast as it is heard. A Galaxy S10+ (2019) is about as
fast as you listen, so it can pause for a moment now and then; let it prepare chapters while it charges. The voice takes 140 MB to download, or 350 MB in full quality.

It isn't on Google Play. Open the APK on the phone and allow your browser or file manager to install it.

## How it is made
- **App:** Kotlin + Jetpack Compose, Media3 for playback.
- **Core:** the shared Rust core from the main Lectrice repo, used as Cargo git dependencies pinned to the commit of a core release, through the
  `lectrice-ffi` bridge crate in this repo (uniffi → Kotlin).
- The feature specs are in the main repo's `docs/android-logic/`.

## Building it
You need JDK 21, the Android SDK with the versions in `gradle/libs.versions.toml` (also the NDK), Rust 1.92 or newer with the target `aarch64-linux-android`, and `cargo-ndk`.

```bash
./gradlew :app:assembleDebug      # fetches and checks sherpa-onnx and PDFium, builds the core, then the app
./gradlew testDebugUnitTest
```

The tests of `core:model` and `core:playback` read `shared-cases/` from a checkout of the main repo at `../lectrice`. To build against that checkout instead of the pinned commit, copy
`.cargo/config.toml.example` to `.cargo/config.toml`. A release build needs a key of your own in `keystore.properties`.

`scripts/check-model-links.sh` checks that every voice model in the app's list can still be downloaded and is the expected file. GitHub runs it every day.

## License

Licensed under either of [Apache License, Version 2.0](LICENSE-APACHE) or [MIT license](LICENSE-MIT),
at your option. Builds that include sherpa-onnx 1.13.x also contain espeak-ng (GPL-3.0), so the APK as a whole is under GPL-3.0.
