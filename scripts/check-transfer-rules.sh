#!/usr/bin/env bash
# Shows what Android may take from an APK's app to another phone or a cloud, as the APK says it, and fails when that is
# anything but the folder files/new-phone from phone to phone (app/src/main/res/xml/data_extraction_rules.xml).
# `assembleRelease` runs it on the release APK; by hand: scripts/check-transfer-rules.sh <apk>
set -euo pipefail

APK="$1"
AAPT2="$(ls -d "${ANDROID_HOME:-$HOME/Android/Sdk}"/build-tools/*/aapt2 | sort -V | tail -1)"
FOLDER="new-phone/"

manifest="$("$AAPT2" dump xmltree --file AndroidManifest.xml "$APK")"
resources="$("$AAPT2" dump resources "$APK")"

# The rules file that an attribute of <application> names, one line for each tag: "device-transfer", "include file new-phone/".
rules() {
  local id file
  id="$(grep -o "android:$1(0x[0-9a-f]*)=@0x[0-9a-f]*" <<<"$manifest" | sed 's/.*@//')"
  [ -n "$id" ] || { echo "no $1" >&2; return 1; }
  file="$(grep -A1 "resource $id " <<<"$resources" | grep -o 'res/[^ ]*')"
  "$AAPT2" dump xmltree --file "$file" "$APK" | awk '
    /E: /          { if (tag) print tag; tag = $2 }
    /A: (domain|path|requireFlags)=/ { split($0, value, "\""); tag = tag " " value[2] }
    END            { print tag }'
}

grep -q 'android:allowBackup(0x[0-9a-f]*)=false' <<<"$manifest" || { echo "allowBackup is not off" >&2; exit 1; }
! grep -q 'android:backupAgent(' <<<"$manifest" || { echo "there is a backup agent" >&2; exit 1; }

now="$(rules dataExtractionRules)"
older="$(rules fullBackupContent)"
echo "$now"
echo "$older"

transfer="$(sed -n '/^device-transfer/,$p' <<<"$now")"
[ "$transfer" = "device-transfer"$'\n'"include file $FOLDER" ] || { echo "a transfer takes something else" >&2; exit 1; }
[ "$(grep -c '^include' <<<"$now")" = 1 ] || { echo "a cloud backup has something to take" >&2; exit 1; }
[ "$(grep -c '^exclude .* \.$' <<<"$now")" = 9 ] || { echo "a cloud backup doesn't leave out all" >&2; exit 1; }
[ "$(tail -n +2 <<<"$older")" = "include file $FOLDER deviceToDeviceTransfer" ] || { echo "the older rules take something else" >&2; exit 1; }
echo "ok: allowBackup off, and only files/$FOLDER from phone to phone"
