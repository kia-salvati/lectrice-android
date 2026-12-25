#!/usr/bin/env bash
# Makes a GitHub Ubuntu machine ready to build the app: JDK, Android SDK parts, Rust and cargo-ndk at the versions of docs/versions.md.
# The JDK is checked against the SHA-256 GitHub shows for Eclipse Temurin's file; sdkmanager, rustup and Cargo check what they load.
set -euo pipefail

JDK_VERSION=21.0.13+9
JDK_SHA256=d7f5d5cf865a2902b70ff549b97586a7d3f234e016f041ab447ea740c7d66d1c
RUST_VERSION=1.99.1
CARGO_NDK_VERSION=4.1.2

[ -n "${GITHUB_ENV:-}" ] || { echo "This changes the machine's tools; run it on a GitHub machine." >&2; exit 1; }
cd "$(dirname "$0")/.."
version_of() { sed -n "s/^$1 = \"\(.*\)\"$/\1/p" gradle/libs.versions.toml; }

jdk="$RUNNER_TEMP/jdk"
mkdir "$jdk"
curl -fsSL --proto '=https' --retry 5 -o "$jdk.tar.gz" \
  "https://github.com/adoptium/temurin21-binaries/releases/download/jdk-${JDK_VERSION/+/%2B}/OpenJDK21U-jdk_x64_linux_hotspot_${JDK_VERSION/+/_}.tar.gz"
echo "$JDK_SHA256  $jdk.tar.gz" | sha256sum --check --quiet --strict
tar -xzf "$jdk.tar.gz" -C "$jdk" --strip-components=1
export JAVA_HOME="$jdk"

ndk="$(version_of ndk)"
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --install "platforms;android-$(version_of compileSdk).0" "build-tools;$(version_of buildTools)" "ndk;$ndk" >/dev/null
{
  echo "JAVA_HOME=$JAVA_HOME"
  echo "ANDROID_NDK_HOME=$ANDROID_HOME/ndk/$ndk"
  echo "ANDROID_NDK_ROOT=$ANDROID_HOME/ndk/$ndk"
} >>"$GITHUB_ENV"

rustup toolchain install "$RUST_VERSION" --profile minimal --component clippy,rustfmt --target aarch64-linux-android --no-self-update
echo "RUSTUP_TOOLCHAIN=$RUST_VERSION" >>"$GITHUB_ENV"
RUSTUP_TOOLCHAIN="$RUST_VERSION" cargo install cargo-ndk --locked --version "=$CARGO_NDK_VERSION"
"$JAVA_HOME/bin/java" -version
