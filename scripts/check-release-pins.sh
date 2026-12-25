#!/usr/bin/env bash
# Fails unless a release is made of one state: the app's version (and the tag it is built for), and the core's tag in lectrice-ffi's
# Cargo.toml with its commit in Cargo.lock. With a folder it also puts the core's repo there at that commit: the tests read shared-cases/.
# Usage: scripts/check-release-pins.sh [version tag this build is for, or ""] [new folder for the core's repo]
set -euo pipefail

CORE_URL="https://github.com/kia-salvati/lectrice"
FFI=rust/lectrice-ffi/Cargo.toml
wrong() { echo "Not a release state: $1" >&2; exit 1; }
cd "$(dirname "$0")/.."
[ ! -e .cargo/config.toml ] || wrong ".cargo/config.toml replaces the pinned core"

version="$(sed -n 's/^lectrice\.versionName=//p' gradle.properties)"
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || wrong "gradle.properties has no version: $version"
[ -z "${1:-}" ] || [ "$1" = "v$version" ] || wrong "the tag is $1, the app's version $version"

core_tag="$(grep -F "git = \"$CORE_URL\"" "$FFI" | sed 's/.*tag = "\([^"]*\)".*/\1/' | sort -u)"
[[ "$core_tag" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]] || wrong "$FFI must pin every core crate to one version tag, it has: $core_tag"
source="$(grep '^source = "git+' Cargo.lock | sort -u)"
pin="$(sed -n 's/.*#\([0-9a-f]\{40\}\)"$/\1/p' <<<"$source")"
[ -n "$pin" ] && [ "$source" = "source = \"git+$CORE_URL?tag=$core_tag#$pin\"" ] || wrong "Cargo.lock doesn't take the core from $core_tag: $source"

if [ -n "${2:-}" ]; then
  git clone --quiet --branch "$core_tag" --depth 1 "$CORE_URL" "$2"
  [ "$(git -C "$2" rev-parse HEAD)" = "$pin" ] || wrong "the core's $core_tag is commit $(git -C "$2" rev-parse HEAD), Cargo.lock has $pin"
fi
echo "Lectrice for Android $version with core $core_tag ($pin)"
