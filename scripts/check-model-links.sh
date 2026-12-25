#!/usr/bin/env bash
# Checks that every voice model of the app's own catalogue can be downloaded and is the file the app expects. Fails when
# one can't be reached, has another size or another SHA-256.
#   scripts/check-model-links.sh [--list | --download] [catalogue]
# Without --download it asks for the first byte (as a resumed download does) and compares the checksum GitHub states for
# the file. --download fetches each file whole and works out the checksum. --list only prints what it read.
set -euo pipefail

mode=quick
case "${1:-}" in --list | --download) mode="${1#--}"; shift ;; esac
CATALOGUE="${1:-$(cd "$(dirname "$0")/.." && pwd)/core/data/src/main/kotlin/app/lectrice/core/data/ModelCatalog.kt}"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
CURL=(curl --silent --show-error --location --proto '=https' --proto-redir '=https' --retry 4 --connect-timeout 20)
failed=0

fail() {
  echo "FAILED  $1: $2"
  [ -z "${GITHUB_ACTIONS:-}" ] || echo "::error title=Voice model $1::$2"
  failed=1
}

# "id bytes sha256 url" for each model. A model whose four parts aren't all found is an error, not one model less.
models="$(awk '
  /VoiceModelInfo\($/                     { count++ }
  /^ *id = "/                             { split($0, part, "\""); id = part[2] }
  /^ *downloadBytes = [0-9_]+,$/          { bytes = $3; gsub(/[_,]/, "", bytes) }
  /^ *"https:\/\/[^"]*",$/                { split($0, part, "\""); url = part[2] }
  /^ *"[0-9a-f]+",$/ && length($1) == 67  {
    split($0, part, "\"")
    if (id == "" || bytes == "" || url == "") exit 1
    print id, bytes, part[2], url
    id = bytes = url = ""
    complete++
  }
  END { if (!count || complete != count) exit 1 }' "$CATALOGUE")" || { fail catalogue "$CATALOGUE can't be read: its form has changed"; exit 1; }
[ "$mode" != list ] || { echo "$models"; exit 0; }

# The SHA-256 GitHub states for a release file.
stated_sha() {
  local path="${1#https://github.com/}" owner repo tag file auth=()
  [ "$path" != "$1" ] || return 1
  IFS=/ read -r owner repo _ _ tag file <<<"$path"
  [ -z "${GITHUB_TOKEN:-}" ] || auth=(--header "Authorization: Bearer $GITHUB_TOKEN")
  "${CURL[@]}" --fail "${auth[@]}" "https://api.github.com/repos/$owner/$repo/releases/tags/$tag" |
    jq --exit-status --raw-output --arg file "$file" '.assets[] | select(.name == $file) | .digest | ltrimstr("sha256:")'
}

check() {
  local id="$1" bytes="$2" sha="$3" url="$4" status size found
  status="$("${CURL[@]}" --range 0-0 --dump-header "$WORK/headers" --output /dev/null --max-filesize 1000000 --write-out '%{http_code}' "$url")" ||
    { fail "$id" "can't be reached (HTTP ${status:-none}): $url"; return; }
  [ "$status" = 206 ] || { fail "$id" "HTTP $status instead of 206 (a part of the file): $url"; return; }
  size="$(tr -d '\r' <"$WORK/headers" | sed -n 's|^content-range: bytes 0-0/||Ip' | tail -1)"
  [ "$size" = "$bytes" ] || { fail "$id" "has ${size:-no stated} bytes, the app expects $bytes: $url"; return; }

  if [ "$mode" = download ]; then
    "${CURL[@]}" --fail --retry-all-errors --output "$WORK/archive" "$url" || { fail "$id" "the download broke off: $url"; return; }
    found="$(sha256sum "$WORK/archive" | cut -d' ' -f1)"
    rm -f "$WORK/archive"
  else
    found="$(stated_sha "$url")" || { fail "$id" "GitHub states no SHA-256 for $url"; return; }
  fi
  [ "$found" = "$sha" ] || { fail "$id" "has the SHA-256 $found, the app expects $sha: $url"; return; }
  echo "ok      $id: $bytes bytes, SHA-256 $sha ($mode)"
}

while read -r id bytes sha url; do check "$id" "$bytes" "$sha" "$url"; done <<<"$models"
[ "$failed" -eq 0 ] || { echo "The app can't download every voice it offers." >&2; exit 1; }
