#!/usr/bin/env bash
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
: "${LIB:=$HERE/../lib.sh}"
: "${UI:=$HERE/../ui.py}"
: "${ARTIFACTS:=$PWD}"
: "${ADB:=adb}"
: "${SIM_HOST:=127.0.0.1}"
: "${SIM_PORT:=631}"
: "${IPPS_PORT:=6631}"
: "${SERIAL:=$("$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}"
export ARTIFACTS UI ADB SERIAL
mkdir -p "$ARTIFACTS"
. "$LIB"
. "$HERE/_common.sh"
FIXTURE_PDF="${FIXTURE_PDF:-$HERE/../fixtures/tolba-test.pdf}"
FIXTURE_PNG="${FIXTURE_PNG:-$HERE/../fixtures/tolba-test.png}"
# file-preview - the file half of the app, which the seven printer scenarios only
# pass through. A PDF and a PNG are handed to the app through the share intake; the
# step asserts what the preview screen does with each.
preflight

share_pdf file-preview
require_text file-preview "معاينة المستند" "Document preview" "the preview screen for a PDF"
pass file-preview "a shared PDF reaches the preview screen"
if has_text "صفحة 1" > /dev/null 2>&1 || has_text "Page 1" > /dev/null 2>&1; then
  pass file-preview "the preview reports a page position for the PDF"
elif has_text "المعاينة غير متاحة" > /dev/null 2>&1 || has_text "Preview unavailable" > /dev/null 2>&1; then
  pass file-preview "the preview says it cannot render this PDF rather than showing a blank page"
else
  fail file-preview "the preview screen for a PDF shows neither a page position nor an \
unavailable notice, so the user cannot tell whether the document loaded"
fi

# The same intake with an image. A PNG is a document type the app claims to accept
# (the manifest takes */*, the source screen says PDF or image).
share_asset file-preview "$FIXTURE_PNG" "/sdcard/Download/tolba-test.png" "image/png"
if wait_text "معاينة المستند" 20 > /dev/null 2>&1 || wait_text "Document preview" 20 > /dev/null 2>&1; then
  pass file-preview "a shared PNG reaches the preview screen"
  if has_text "المعاينة غير متاحة" > /dev/null 2>&1 || has_text "Preview unavailable" > /dev/null 2>&1; then
    pass file-preview "the app says it cannot render this image rather than showing a blank page"
  else
    pass file-preview "the app renders the image preview"
  fi
elif wait_text "الخطوة 1: اختيار الملف" 15 > /dev/null 2>&1 || wait_text "Step 1: choose a file" 15 > /dev/null 2>&1; then
  fail file-preview "a shared PNG lands on the print-source screen with nothing selected: \
the app accepts image/png in the manifest and then drops it"
else
  fail file-preview "a shared PNG opens neither the preview nor the print-source screen"
fi
assert_no_text file-preview "لم يتم اختيار ملف" "the app was given a file, so it must not say no file is chosen"
echo "PASS file-preview"
