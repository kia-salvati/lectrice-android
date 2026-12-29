#!/usr/bin/env bash
# Fails unless a release is made of one state: the app's version (and the tag it is built for), and the core's tag or commit in lectrice-ffi's
# Cargo.toml with its commit in Cargo.lock. That commit must be on the main branch of the core's repo, with the version of the lock file.
# With a folder it also leaves the core's repo there at that commit: the tests read shared-cases/.
# A core pinned by its commit (`rev`) needs no tag yet, so that the APK can be tested before the tag is made for good. With a version tag of
# the app the core's tag must be there, on the same commit.
# Usage: scripts/check-release-pins.sh [version tag this build is for, or ""] [new folder for the core's repo]
set -euo pipefail

CORE_URL="https://github.com/kia-salvati/lectrice"
FFI=rust/lectrice-ffi/Cargo.toml
wrong() { echo "Not a release state: $1" >&2; exit 1; }
if [ -n "${2:-}" ]; then
  core="$(realpath -m "$2")"
else
  temporary="$(mktemp -d)"
  trap 'rm -rf "$temporary"' EXIT
  core="$temporary/core"
fi
cd "$(dirname "$0")/.."
# Cargo reads the name without an ending, too.
for file in .cargo/config.toml .cargo/config; do [ ! -e "$file" ] || wrong "$file replaces the pinned core"; done

version="$(sed -n 's/^lectrice\.versionName=//p' gradle.properties)"
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || wrong "gradle.properties has no version: $version"
[ -z "${1:-}" ] || [ "$1" = "v$version" ] || wrong "the tag is $1, the app's version $version"

local_crates="$(grep -hE '^lectrice-|^\[(patch|replace)' Cargo.toml "$FFI" | grep -vF "git = \"$CORE_URL\"")" || true
[ -z "$local_crates" ] || wrong "Cargo.toml doesn't take everything of the core from its repo: $local_crates"
core_pin="$(grep -F "git = \"$CORE_URL\"" "$FFI" | sed -E 's/.*(tag|rev) = "([^"]*)".*/\1=\2/' | sort -u)" || true
[[ "$core_pin" =~ ^(tag=v[0-9]+\.[0-9]+\.[0-9]+|rev=[0-9a-f]{40})$ ]] || wrong "$FFI must pin every core crate to one version tag or one whole commit, it has: $core_pin"
source="$(grep '^source = "git+' Cargo.lock | sort -u)" || true
pin="$(sed -n 's/.*#\([0-9a-f]\{40\}\)"$/\1/p' <<<"$source")"
[ -n "$pin" ] && [ "$source" = "source = \"git+$CORE_URL?$core_pin#$pin\"" ] || wrong "Cargo.lock doesn't take the core from $core_pin: $source"
core_version="$(grep -A1 '^name = "lectrice-domain"$' Cargo.lock | sed -n 's/^version = "\(.*\)"$/\1/p')"
[ "$core_pin" = "tag=v$core_version" ] || [ "$core_pin" = "rev=$pin" ] || wrong "$FFI has $core_pin, Cargo.lock $core_version at $pin"
# In Cargo.lock's blocks of one package each. A crate from a local path has no source there.
others="$(awk -v RS= -v version="$core_version" '
  /name = "lectrice-/ && !/name = "lectrice-ffi"/ && (!/\nsource = "git\+/ || index($0, "\nversion = \"" version "\"\n") == 0) { print $4 }' Cargo.lock)"
[ -z "$others" ] || wrong "Cargo.lock has core crates that aren't version $core_version from its repo: $others"

git clone --quiet --no-checkout "$CORE_URL" "$core"
git -C "$core" merge-base --is-ancestor "$pin" origin/main || wrong "$pin isn't on the core's main"
git -C "$core" checkout --quiet --detach "$pin"
tagged="$(git -C "$core" rev-parse --verify --quiet "refs/tags/v$core_version^{commit}")" || tagged=""
if [ -n "$tagged" ]; then
  [ "$tagged" = "$pin" ] || wrong "the core's v$core_version is commit $tagged, Cargo.lock has $pin"
elif [ "$core_pin" = "rev=$pin" ] && [ -z "${1:-}" ]; then
  echo "The core has no tag v$core_version yet: an APK to test, not to publish."
else
  wrong "the core has no tag v$core_version"
fi
core_has="$(sed -n '/^\[workspace\.package\]/,/^\[/s/^version = "\(.*\)"$/\1/p' "$core/backend/Cargo.toml")"
[ "$core_has" = "$core_version" ] || wrong "the core at $pin says $core_has, Cargo.lock $core_version"
echo "Lectrice for Android $version with core v$core_version ($pin)"
