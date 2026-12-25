#!/usr/bin/env bash
# Fetches what the tests of rust/lectrice-ffi need on a Linux computer: sherpa-onnx for Linux, which its build script would download
# without checking, and PDFium. The same files as in the desktop app. The app itself gets its libraries from native/fetch-libs.sh.
# Usage: scripts/fetch-host-libs.sh <new folder>
set -euo pipefail

SHERPA=sherpa-onnx-v1.13.8-linux-x64-static-lib.tar.bz2
SHERPA_URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.13.8/$SHERPA"
SHERPA_SHA256=e1fdc5b67530e15741ef897fa5ffff297056f3bf0c6d829a27af9225a4c4b5a6
PDFIUM=pdfium-linux-x64.tgz
PDFIUM_URL="https://github.com/bblanchon/pdfium-binaries/releases/download/chromium/7881/$PDFIUM"
PDFIUM_SHA256=1470e21b8b4a3b4ad7f85684e2da11d94f3b69a86d81dee11b9b6709d927ac1d

mkdir "$1"
cd "$1"
curl -fsSL --proto '=https' --retry 5 -O "$SHERPA_URL" -O "$PDFIUM_URL"
printf '%s  %s\n' "$SHERPA_SHA256" "$SHERPA" "$PDFIUM_SHA256" "$PDFIUM" | sha256sum --check --quiet --strict
tar -xzf "$PDFIUM" lib/libpdfium.so
mv lib/libpdfium.so .
