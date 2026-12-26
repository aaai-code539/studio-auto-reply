#!/usr/bin/env bash
set -euo pipefail

VERSION="1.3.9"
ARCHIVE="/tmp/pretendard-${VERSION}.zip"
URL="https://github.com/orioncactus/pretendard/releases/download/v${VERSION}/Pretendard-${VERSION}.zip"
EXPECTED_SHA256="04be351a74d6bf7d60c480a3087e51d185485d35a52023142af1df19eb8c428a"
FONT_DIR="app/src/main/res/font"
LICENSE_DIR="app/src/main/res/raw"

mkdir -p "$FONT_DIR" "$LICENSE_DIR"
curl --fail --location --retry 3 --retry-all-errors "$URL" --output "$ARCHIVE"
echo "${EXPECTED_SHA256}  ${ARCHIVE}" | sha256sum --check --status

unzip -p "$ARCHIVE" public/static/Pretendard-Regular.otf > "$FONT_DIR/pretendard_regular.otf"
unzip -p "$ARCHIVE" public/static/Pretendard-Bold.otf > "$FONT_DIR/pretendard_bold.otf"
unzip -p "$ARCHIVE" LICENSE > "$LICENSE_DIR/pretendard_license.txt"

test -s "$FONT_DIR/pretendard_regular.otf"
test -s "$FONT_DIR/pretendard_bold.otf"
test -s "$LICENSE_DIR/pretendard_license.txt"
