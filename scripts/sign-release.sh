#!/usr/bin/env bash
# Signs the APK that GitHub built, on the computer that has the key. Before: the run belongs to this repo's own workflow and was green, it
# built the commit that is checked out here, the download is what GitHub stored, the APK is unsigned, aligned and of the right version, and it
# is the same as one built here, byte for byte: a bad tool on GitHub's machine would show in nothing else.
# After: the certificate is Lectrice's, nothing but the signature is new, and the checks of a release APK pass.
# Usage: scripts/sign-release.sh <run id> <new folder for the result> <unsigned APK built here from the same commit>
# The key is read from keystore.properties, as Gradle does; LECTRICE_KEYSTORE_PROPERTIES names another file.
# With LECTRICE_CERTIFICATE_SHA256 another certificate is expected (to try the script with a key made for that).
# Needs gh (logged in), curl, node, unzip and the Android SDK.
set -euo pipefail

REPO=kia-salvati/lectrice-android
WORKFLOW=.github/workflows/android-release.yml
ARTIFACT=lectrice-android-unsigned
PACKAGE=app.lectrice
CERTIFICATE_SHA256="${LECTRICE_CERTIFICATE_SHA256:-aef9c7f05e9da1e26e84f107ad267a7eb6871026287f1fba2e4f0a1f02f1678c}"
PAGE_KB=16
DOWNLOAD_TRIES=5

[ "$#" = 3 ] || { echo "usage: $0 <run id> <new folder> <unsigned APK built here>" >&2; exit 2; }
run="$1"
out="$(realpath -m "$2")"
root="$(cd "$(dirname "$0")/.." && pwd)"
keystore_properties="$(realpath "${LECTRICE_KEYSTORE_PROPERTIES:-$root/keystore.properties}")"
wrong() { echo "NOT SIGNED: $1" >&2; exit 1; }
[[ "$run" =~ ^[0-9]+$ ]] || wrong "$run is no run id"
[ ! -e "$out" ] || wrong "$out is there already"
[ -f "$3" ] || wrong "there is no APK built here: $3"
local_apk="$(realpath "$3")"
cd "$root"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
build_tools="${ANDROID_HOME:-$HOME/Android/Sdk}/build-tools/$(sed -n 's/^buildTools = "\(.*\)"$/\1/p' gradle/libs.versions.toml)"
of_json() { node -e 'const [text, ...path] = process.argv.slice(1); let value = JSON.parse(text); for (const key of path) value = value?.[key]; console.log(value ?? "")' "$@"; }

# 1. The run.
info="$(gh api "repos/$REPO/actions/runs/$run")"
[ "$(of_json "$info" path)" = "$WORKFLOW" ] || wrong "run $run belongs to $(of_json "$info" path)"
[ "$(of_json "$info" head_repository full_name)" = "$REPO" ] || wrong "run $run built the code of $(of_json "$info" head_repository full_name)"
[ "$(of_json "$info" conclusion)" = success ] || wrong "run $run isn't green: $(of_json "$info" status) $(of_json "$info" conclusion)"
commit="$(git rev-parse HEAD)"
[ "$(of_json "$info" head_sha)" = "$commit" ] || wrong "run $run built $(of_json "$info" head_sha), here is $commit"
[ -z "$(git status --porcelain --untracked-files=no)" ] || wrong "files here are changed"
git fetch --quiet origin
git merge-base --is-ancestor "$commit" origin/main || wrong "$commit isn't on GitHub's main"
version="$(sed -n 's/^lectrice\.versionName=//p' gradle.properties)"
version_code="$(sed -n 's/^lectrice\.versionCode=//p' gradle.properties)"

# 2. The download is what the run stored.
artifacts="$(gh api "repos/$REPO/actions/runs/$run/artifacts?name=$ARTIFACT")"
[ "$(of_json "$artifacts" total_count)" = 1 ] || wrong "run $run has $(of_json "$artifacts" total_count) artifacts named $ARTIFACT"
digest="$(of_json "$artifacts" artifacts 0 digest)"
[[ "$digest" =~ ^sha256:[0-9a-f]{64}$ ]] || wrong "GitHub names no checksum for the artifact"
for ((try = 1; try <= DOWNLOAD_TRIES; try++)); do
  if gh api "repos/$REPO/actions/artifacts/$(of_json "$artifacts" artifacts 0 id)/zip" >"$work/artifact.zip"; then break; fi
  [ "$try" -lt "$DOWNLOAD_TRIES" ] || wrong "the artifact can't be downloaded"
  sleep 5
done
echo "${digest#sha256:}  $work/artifact.zip" | sha256sum --check --quiet --strict || wrong "the download isn't what GitHub stored"
unsigned="Lectrice-$version-unsigned.apk"
[ "$(unzip -Z1 "$work/artifact.zip" | sort)" = "$(printf '%s\n' "$unsigned" SHA256SUMS | sort)" ] || wrong "the artifact holds other files than $unsigned and SHA256SUMS"
mkdir "$work/artifact"
unzip -q "$work/artifact.zip" -d "$work/artifact"
(cd "$work/artifact" && sha256sum --check --quiet --strict SHA256SUMS && grep -Fq "  $unsigned" SHA256SUMS) || wrong "SHA256SUMS doesn't match"
apk="$work/artifact/$unsigned"
echo "Run $run built $commit; $unsigned is $(sha256sum "$apk" | cut -d' ' -f1)"

# 3. What is in it.
! "$build_tools/apksigner" verify "$apk" >/dev/null 2>&1 || wrong "the APK is signed already"
# The Android Gradle plugin writes the commit into every release APK.
unzip -p "$apk" META-INF/version-control-info.textproto | grep -Fq "revision: \"$commit\"" || wrong "the APK doesn't say that it was built from $commit"
badging="$("$build_tools/aapt2" dump badging "$apk")"
grep -Fq "package: name='$PACKAGE' versionCode='$version_code' versionName='$version'" <<<"$badging" || wrong "the APK is $(head -n 1 <<<"$badging")"
! grep -q '^application-debuggable' <<<"$badging" || wrong "the APK is a debug build"
"$build_tools/zipalign" -c -P "$PAGE_KB" 4 "$apk" >/dev/null || wrong "the APK isn't aligned for $PAGE_KB KB pages"
# The first says which files are different, the second sees every byte, also between the files.
scripts/compare-apks.sh "$local_apk" "$apk" || wrong "the APK built here is different"
cmp "$local_apk" "$apk" || wrong "the APK built here holds the same files, but isn't the same byte for byte"

# 4. The signature, of the same kind (v2) as every version so far has it. The passwords go to apksigner alone, and not on its command line.
property() { sed -n "s/^$1=//p" "$keystore_properties"; }
store="$(property storeFile)"
[ -f "$store" ] || store="$(dirname "$keystore_properties")/$store"
mkdir "$work/signed"
signed="$work/signed/Lectrice-$version.apk"
STORE_PASSWORD="$(property storePassword)" KEY_PASSWORD="$(property keyPassword)" "$build_tools/apksigner" sign \
  --ks "$store" --ks-key-alias "$(property keyAlias)" --ks-pass env:STORE_PASSWORD --key-pass env:KEY_PASSWORD \
  --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled false --v4-signing-enabled false \
  --out "$signed" "$apk"

# 5. The result.
certificates="$("$build_tools/apksigner" verify --print-certs "$signed" | sed -n 's/^Signer .* certificate SHA-256 digest: //p')"
[ "$certificates" = "$CERTIFICATE_SHA256" ] || wrong "the certificate is $certificates, not $CERTIFICATE_SHA256"
"$build_tools/zipalign" -c -P "$PAGE_KB" 4 "$signed" >/dev/null || wrong "the signed APK isn't aligned any more"
scripts/compare-apks.sh "$apk" "$signed" || wrong "signing changed more than the signature"
scripts/check-release-apk.sh "$signed"
scripts/check-transfer-rules.sh "$signed" | tail -n 1

(cd "$work/signed" && sha256sum -- *.apk >SHA256SUMS)
mkdir -p "$(dirname "$out")"
cp -r "$work/signed" "$out"
echo "Signed: $out/Lectrice-$version.apk"
cat "$out/SHA256SUMS"
