# Android release file

`.github/workflows/android-release.yml` tests the app and builds its APK on GitHub, without a signature. The key never leaves the maintainer's computer: `scripts/sign-release.sh`
signs the APK there. The workflow runs by hand under Actions → "Android release file" → "Run workflow", and on every version tag. It publishes nothing.

## What can't be taken back
Since 29 December 2026 GitHub keeps the releases of this repo as they are: once one is published, no file can be added, replaced or deleted, and its tag stays where it is. Tags that begin with
`v` can't be moved or deleted at all, also without a release. So the tag and "Publish" come last, and a fault that is found after that gets a new version number.

## Making a release, in this order
1. **Finish and test the commit on `main`.** The version, `CHANGELOG.md`, `docs/releases/`, the README and the core's commit (`rev`, before its tag is made) are in it
   (`scripts/check-release-pins.sh`).
2. **Build it without a tag:** start the workflow by hand on `main`. It checks the same as with a tag, but for the tag's name. If it fails, correct it on `main` and start again; no version number is lost.
3. **Sign the APK** that this run built, as below, and try the signed file on a phone, installed over the published version.
4. **When the core has its version tag, tag that same commit** (`git tag vX.Y.Z <commit>`, `git push origin vX.Y.Z`), and only that one. The workflow runs once more for the tag; its APK isn't
   needed, and a failure there means nothing for the one that is signed already.
5. **Make the release as a draft** from that tag, with every file at once: `gh release create vX.Y.Z --draft --verify-tag --prerelease --title … --notes-file docs/releases/vX.Y.Z.md Lectrice-X.Y.Z.apk SHA256SUMS`.
   A draft can still be changed.
6. **Download the files of the draft into an empty folder** (`gh release download vX.Y.Z`), check them with `sha256sum --check SHA256SUMS`, compare them with the signed ones (`cmp`), and install exactly this APK on a phone.
7. **Publish** (`gh release edit vX.Y.Z --draft=false`). From here on it stays as it is.

## What the workflow does
1. Checks that the app's version, the core's tag or commit in `rust/lectrice-ffi/Cargo.toml`, the commit in `Cargo.lock` and (on a tag) the tag agree, and fetches the core at that commit for its
   shared test cases (`scripts/check-release-pins.sh`).
2. Installs the JDK, the Android SDK parts, Rust and `cargo-ndk` at fixed versions (`scripts/setup-android-builder.sh`).
3. Tests the bridge to the core (`fmt`, `clippy`, tests, also those that read a PDF in a worker process) and the app (`testDebugUnitTest`), and runs lint.
4. Builds the APK with `-Plectrice.unsignedRelease=true`. `assembleRelease` looks for debug-only code and for what Android may take to another phone, as always.
5. Checks that the list of licenses belongs to this state, and keeps the APK with `SHA256SUMS` as the artifact `lectrice-android-unsigned`.

**A build without a signature must be asked for by name.** Without the key and without that option a release build still fails. No phone installs an unsigned APK, so one that is published by mistake
does no harm.

## Signing, step by step
1. Check out the commit of the version, the one on GitHub's `main`, with no changed files and without a `.cargo/config.toml`. In a normal clone: in a second
   worktree the Android plugin doesn't find the commit, the APK doesn't name it, and the comparison fails.
2. Build the same APK here: `./gradlew :app:assembleRelease -Plectrice.unsignedRelease=true`. It is `app/build/outputs/apk/release/app-release-unsigned.apk`.
3. Wait until the workflow is green for this commit, and take its run id: `gh run list --workflow android-release.yml`. A run that was started by hand is as good as one of a tag.
4. `scripts/sign-release.sh <run id> <new folder> app/build/outputs/apk/release/app-release-unsigned.apk`

**The APK built here is required.** A bad tool or library on GitHub's machine could put something into the APK, and every checksum of the run would still be right. Only an APK that was built
somewhere else shows it. If the two are different, don't sign: find out why.

## What signing checks
`scripts/sign-release.sh` signs only when all of this holds:
- The run belongs to this repo's own workflow, is green, and built the commit that is checked out here, which is on GitHub's `main`.
- The download has the checksum that GitHub states for the artifact, and holds nothing but the APK and `SHA256SUMS`.
- The APK is unsigned, names that commit itself (`META-INF/version-control-info.textproto`), has the right package and version, is no debug build, and is aligned for 16 KB pages.
- It is the same as the APK built here, byte for byte: first every file in it (`scripts/compare-apks.sh`, which names the ones that are different and refuses links), then the whole APK (`cmp`).

Then it signs with `apksigner` (scheme v2, as every version so far), and checks that the certificate is Lectrice's, that nothing but the signature is new (`scripts/compare-apks.sh`), and what
`assembleRelease` checks. The passwords come from `keystore.properties` and are given to `apksigner` alone, not on its command line.

## What is checked when it is fetched
| What | How |
|---|---|
| Actions | commit hash |
| JDK (Eclipse Temurin) | SHA-256 |
| Android SDK, NDK | the checksums in Google's list (`sdkmanager`) |
| Rust, crates | rustup's manifest, `Cargo.lock` |
| Gradle, its plugins and libraries | `gradle-wrapper.properties`, `gradle/verification-metadata.xml` |
| sherpa-onnx, PDFium | `native/SHA256SUMS`; for the tests `scripts/fetch-host-libs.sh` |

## Not covered
No phone and no emulator runs the APK there: it is for 64-bit ARM, and GitHub's machines can't emulate that. The tests that need the voice don't run either. So the signed file still has to be tried on a phone,
installed over the published version, before the tag is made.
