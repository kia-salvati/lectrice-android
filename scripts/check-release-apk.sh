#!/usr/bin/env bash
# Fails when an APK holds what only a debug build may have: the name of the file that sends model downloads to a test
# server (app/src/debug/kotlin/app/lectrice/ModelConnection.kt) and the debug-only start options of MainActivity.
# `assembleRelease` runs it on the release APK; by hand: scripts/check-release-apk.sh <apk>...
set -euo pipefail

DEBUG_ONLY=("mock-download" "lectrice.play" "lectrice.export")

[ "$#" -gt 0 ] || { echo "usage: $0 <apk>..." >&2; exit 2; }
failed=0
for apk in "$@"; do
  # A file that can't be read proves nothing.
  if ! unzip -l "$apk" 'classes*.dex' >/dev/null 2>&1; then
    echo "$apk: not an APK with code in it" >&2
    failed=1
    continue
  fi
  for text in "${DEBUG_ONLY[@]}"; do
    # grep -c ends with an error when it counts none.
    found="$( (unzip -p "$apk" 'classes*.dex' || true) | grep -a -c -F -- "$text" || true)"
    if [ "$found" != "0" ]; then
      echo "$apk: holds the debug-only text \"$text\"" >&2
      failed=1
    fi
  done
done
[ "$failed" -eq 0 ] || { echo "Not a release build: debug-only code is in the APK." >&2; exit 1; }
