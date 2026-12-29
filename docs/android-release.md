# Android release file

`.github/workflows/android-release.yml` tests the app and builds its APK on GitHub, without a signature. The key never leaves the maintainer's computer: `scripts/sign-release.sh`
signs the APK there. The workflow runs on every version tag, and by hand under Actions → "Android release file" → "Run workflow". It publishes nothing.

## What the workflow does
1. Checks that the app's version, the core's tag in `rust/lectrice-ffi/Cargo.toml`, the commit in `Cargo.lock` and (on a tag) the tag agree, and fetches the core at that commit for its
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
3. Wait until the workflow is green for this commit, and take its run id: `gh run list --workflow android-release.yml`.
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
installed over the published version.
