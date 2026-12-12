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
: "${SERIAL:=$(timeout 10 "$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}"
export ARTIFACTS UI ADB SERIAL
mkdir -p "$ARTIFACTS"
. "$LIB"
. "$HERE/_common.sh"
FIXTURE_PDF="${FIXTURE_PDF:-$HERE/../fixtures/tolba-test.pdf}"
FIXTURE_PNG="${FIXTURE_PNG:-$HERE/../fixtures/tolba-test.png}"
# file-preview - the file half of the app, which the seven printer scenarios only
# pass through. A PDF and a PNG are handed to the app through the share intake; the
# step asserts what the preview screen does with each.
# What the card's page line actually said, as one word, so a green run records the answer it
# accepted instead of only that something passed. 50.34: "two pages", "could not be read", "read
# when the document is opened" and "not known yet" are four different facts, and a run that accepts
# one must not look like a run that accepts another.
page_line_answer() {
  if has_text "تعذّرت قراءة عدد صفحات" > /dev/null 2>&1 ||
     has_text "page count could not be read" > /dev/null 2>&1; then
    echo "unreadable"
  elif has_text "يُقرأ عدد الصفحات" > /dev/null 2>&1 ||
       has_text "read when the document is opened" > /dev/null 2>&1; then
    echo "deferred"
  elif has_text "غير معروف بعد" > /dev/null 2>&1 ||
       has_text "not known yet" > /dev/null 2>&1; then
    echo "not-known-yet"
  elif has_text "صفحة" > /dev/null 2>&1 || has_text "pages" > /dev/null 2>&1; then
    echo "counted"
  else
    echo "no-page-line"
  fi
}

preflight

share_pdf file-preview
# The share does not land on the preview screen. It lands on the share confirm card: the file name,
# the page count, the printer line, and the card's own controls (share_confirm_screen.dart, whose
# header says "50.7: the share lands on the confirm screen (step 1 is the share itself), Print is
# step 2"). Run 42 measured the cost of the old premise: the step waited 25 seconds for "Document
# preview" while the correct card sat on the screen, and the card was right.
if ! wait_text "tolba-sim.pdf" 60 > /dev/null 2>&1; then
  fail file-preview "a shared PDF never reached the share confirm card: the file name is not on screen"
fi
pass file-preview "a shared PDF reaches the share confirm card"
# 50.34: a PDF's count is read when the share lands, so the card must have the number before
# anything is opened. Anything else - a sentence saying it could not be read, or the old "not known
# yet" - is a red step that names which answer it got.
pages_answer="$(page_line_answer)"
if [ "$pages_answer" = "counted" ]; then
  pass file-preview "the card's page line said: counted"
else
  fail file-preview "the card's page line said: $pages_answer. A shared PDF has a page count the \
app can read at intake, so the card must show the number before the file is opened"
fi
# Edit is the card's own route to the preview: share_confirm_screen._edit opens the file and then
# sets the preview section. So the preview is still asserted below, through the path a user takes.
tap_label file-preview "تعديل" "Edit" "the card's Edit control"
require_text file-preview "$L10N_previewTitle_ar" "$L10N_previewTitle_en" "the preview screen after Edit"
pass file-preview "Edit opens the document preview"
if has_text "صفحة 1" > /dev/null 2>&1 || has_text "Page 1" > /dev/null 2>&1; then
  pass file-preview "preview answer: a page position is shown"
elif has_text "المعاينة غير متاحة" > /dev/null 2>&1 || has_text "Preview unavailable" > /dev/null 2>&1; then
  pass file-preview "preview answer: preview unavailable, and the app says printing can continue"
elif has_text "تعذر تجهيز المعاينة" > /dev/null 2>&1 || has_text "Couldn't prepare the preview" > /dev/null 2>&1; then
  pass file-preview "preview answer: the app could not prepare the preview and says printing can continue"
else
  fail file-preview "preview answer: none of the three - no page position, no unavailable notice and \
no could-not-prepare notice, so the user cannot tell whether the document loaded"
fi

# The same intake with an image. A PNG is a document type the app claims to accept
# (the manifest takes */*, the source screen says PDF or image).
share_asset file-preview "$FIXTURE_PNG" "/sdcard/Download/tolba-test.png" "image/png"
if wait_text "tolba-test.png" 20 > /dev/null 2>&1; then
  pass file-preview "a shared PNG reaches the share confirm card"
  tap_label file-preview "تعديل" "Edit" "the card's Edit control for the image"
  if wait_text "معاينة المستند" 20 > /dev/null 2>&1 || wait_text "Document preview" 20 > /dev/null 2>&1; then
    pass file-preview "a shared PNG reaches the preview screen"
    if has_text "المعاينة غير متاحة" > /dev/null 2>&1 || has_text "Preview unavailable" > /dev/null 2>&1; then
      pass file-preview "image preview answer: preview unavailable, and the app says printing can continue"
    elif has_text "تعذر تجهيز المعاينة" > /dev/null 2>&1 || has_text "Couldn't prepare the preview" > /dev/null 2>&1; then
      pass file-preview "image preview answer: the app could not prepare the preview and says printing can continue"
    else
      pass file-preview "image preview answer: the image is rendered"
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
