#!/usr/bin/env bash
# Fails unless two APKs hold the same: the same files in the same order, packed the same way, byte for byte. The signature lies outside of
# the files (APK Signature Scheme v2), so an unsigned APK and the signed one made from it are the same here. What else lies outside of the
# files isn't looked at: two APKs that should be the same file need cmp, too.
# Usage: scripts/compare-apks.sh <apk> <other apk>
set -euo pipefail

[ "$#" = 2 ] || { echo "usage: $0 <apk> <other apk>" >&2; exit 2; }
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

# Size, method, packed size, checksum and name of every entry.
entries() { unzip -v "$1" | awk 'NR > 3 && NF >= 8 { print $1, $2, $3, $7, $8 }'; }
entries "$1" >"$work/one.txt"
entries "$2" >"$work/two.txt"
count="$(wc -l <"$work/one.txt")"
[ "$count" -gt 0 ] || { echo "$1 has no files in it" >&2; exit 1; }

same=yes
diff "$work/one.txt" "$work/two.txt" >"$work/differences.txt" || same=no
# The checksum in an APK is only CRC-32, so the content is compared, too.
mkdir "$work/one" "$work/two"
unzip -q "$1" -d "$work/one"
unzip -q "$2" -d "$work/two"
# No APK of ours has a link in it. unzip would make one of a file that says it is one, while Android takes its content as it is.
links="$(find "$work/one" "$work/two" -type l -printf '%P\n')"
[ -z "$links" ] || { echo "Links in an APK: $links" >&2; exit 1; }
(cd "$work" && diff -rq --no-dereference one two) >>"$work/differences.txt" || same=no
if [ "$same" = no ]; then
  cat "$work/differences.txt"
  echo "The APKs are different" >&2
  exit 1
fi
echo "The same $count files in both APKs, byte for byte"
