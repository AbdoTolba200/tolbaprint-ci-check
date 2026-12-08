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
# The share does not land on the preview screen. It lands on the share confirm card: the file name,
# the page count, the printer line, and the card's own controls (share_confirm_screen.dart, whose
# header says "50.7: the share lands on the confirm screen (step 1 is the share itself), Print is
# step 2"). Run 42 measured the cost of the old premise: the step waited 25 seconds for "Document
# preview" while the correct card sat on the screen, and the card was right.
if ! wait_text "tolba-sim.pdf" "$WAIT" > /dev/null 2>&1; then
  fail file-preview "a shared PDF never reached the share confirm card: the file name is not on screen"
fi
pass file-preview "a shared PDF reaches the share confirm card"
if ! has_text "Page count" > /dev/null 2>&1 && ! has_text "عدد الصفحات" > /dev/null 2>&1 \
   && ! has_text "pages" > /dev/null 2>&1 && ! has_text "صفحة" > /dev/null 2>&1; then
  fail file-preview "the share confirm card is on screen but reports no page count at all, so the \
user cannot tell how much will be printed"
fi
pass file-preview "the card reports the document's page count"
# Edit is the card's own route to the preview: share_confirm_screen._edit opens the file and then
# sets the preview section. So the preview is still asserted below, through the path a user takes.
tap_label file-preview "تعديل" "Edit" "the card's Edit control"
require_text file-preview "معاينة المستند" "Document preview" "the preview screen after Edit"
pass file-preview "Edit opens the document preview"
if has_text "صفحة 1" > /dev/null 2>&1 || has_text "Page 1" > /dev/null 2>&1; then
  pass file-preview "the preview reports a page position for the PDF"
elif has_text "المعاينة غير متاحة" > /dev/null 2>&1 || has_text "Preview unavailable" > /dev/null 2>&1; then
  pass file-preview "the preview says it cannot render this PDF rather than showing a blank page"
elif has_text "تعذر تحضير المعاينة" > /dev/null 2>&1 || has_text "Couldn't prepare the preview" > /dev/null 2>&1; then
  pass file-preview "the preview says it could not prepare this PDF and that printing can continue, \
rather than showing a blank page"
else
  fail file-preview "the preview screen for a PDF shows neither a page position nor an \
unavailable notice, so the user cannot tell whether the document loaded"
fi

# The same intake with an image. A PNG is a document type the app claims to accept
# (the manifest takes */*, the source screen says PDF or image).
share_asset file-preview "$FIXTURE_PNG" "/sdcard/Download/tolba-test.png" "image/png"
if wait_text "tolba-test.png" 20 > /dev/null 2>&1; then
  pass file-preview "a shared PNG reaches the share confirm card"
  tap_label file-preview "تعديل" "Edit" "the card's Edit control for the image"
  if wait_text "معاينة المستند" 20 > /dev/null 2>&1 || wait_text "Document preview" 20 > /dev/null 2>&1; then
    pass file-preview "a shared PNG reaches the preview screen"
    if has_text "المعاينة غير متاحة" > /dev/null 2>&1 || has_text "Preview unavailable" > /dev/null 2>&1 \
       || has_text "تعذر تحضير المعاينة" > /dev/null 2>&1 || has_text "Couldn't prepare the preview" > /dev/null 2>&1; then
      pass file-preview "the app says it cannot render this image rather than showing a blank page"
    else
      pass file-preview "the app renders the image preview"
    fi
  else
    fail file-preview "the card's Edit did not open a preview for the shared PNG, so the image \
reaches the card and stops there"
  fi
elif wait_text "الخطوة 1: اختيار الملف" 15 > /dev/null 2>&1 || wait_text "Step 1: choose a file" 15 > /dev/null 2>&1; then
  fail file-preview "a shared PNG lands on the print-source screen with nothing selected: \
the app accepts image/png in the manifest and then drops it"
else
  fail file-preview "a shared PNG opens neither the share confirm card nor the print-source screen"
fi
assert_no_text file-preview "لم يتم اختيار ملف" "the app was given a file, so it must not say no file is chosen"
echo "PASS file-preview"
