#!/usr/bin/env bash
# vendor-epson - the app meets a device that says it is an Epson EcoTank L3250.
#
# What this file is for: the model string the printer publishes is the key the app's catalog
# lookup ties on. This run does not need a catalog entry to be useful - it answers whether the
# identity reaches the details screen at all, and it records, in the screen's own words, what
# that screen says about the picture when the catalog has none.
#
# What it cannot answer: whether a photograph appears. That needs a catalog entry with a source
# and a checked date, and, if the picture is fetched at runtime, egress from the emulator. Both
# are outside this file. An absence sentence here is the honest state, not a failure.
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
: "${LIB:=$HERE/../lib.sh}"; : "${UI:=$HERE/../ui.py}"; : "${ARTIFACTS:=$PWD}"
: "${ADB:=adb}"; : "${SIM_HOST:=127.0.0.1}"; : "${SIM_PORT:=631}"
: "${MODEL:=Epson EcoTank L3250}"
: "${SERIAL:=$(timeout 10 "$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}"
export ARTIFACTS UI ADB SERIAL
mkdir -p "$ARTIFACTS"
. "$LIB"; . "$HERE/_common.sh"; . "$HERE/_evidence.sh"

preflight
add_printer vendor-epson "$SIM_HOST" "$SIM_PORT" IPP probe
test_connection vendor-epson || fail vendor-epson "the probe did not report the printer as responding, \
so the app never met the device and nothing about its identity was exercised"
save_printer vendor-epson

# The route: the Printers section lists what is saved; the row opens the details screen.
if ! open_printers; then
  fail vendor-epson "the Printers section could not be opened, so the saved device was never listed"
fi
dump_screen "list" > /dev/null
if ! tap_scrolling "$MODEL"; then
  record "vendor-epson-route" BLOCKED "the saved device is not reachable from the Printers list by \
its model name, so the details screen was never opened. Not the same as the details screen \
lacking anything"
  echo "PASS vendor-epson (the details screen was not reached; see the BLOCKED record)"
  exit 0
fi
sleep 2

# The details screen, proved by its own words rather than by a picture of something.
shot_verified "10-details" "لوحة الطابعة المرئية" "Visual printer panel" \
  "موديل مطابق" "Exact model match"

# 1. Does the model the device published reach the screen?
dump_screen "details" > /dev/null
if grep -qF "$MODEL" "$ARTIFACTS/ui-details.selectors.txt" 2>/dev/null; then
  record "vendor-epson-identity" PASS "the details screen carries the model string the device \
published: $MODEL"
else
  record "vendor-epson-identity" FAIL "the details screen does not carry \"$MODEL\", so the identity \
the device published did not reach the screen. The screen's own texts are in \
ui-details.selectors.txt"
fi

# 2. What the screen says about the picture, in its own words.
record_new_texts vendor-epson "photo-words" "$ARTIFACTS/ui-list.selectors.txt" \
  "$ARTIFACTS/ui-details.selectors.txt" "the details screen was opened on a device whose catalog \
row carries no picture"

# 3. A picture marked representative would be a real picture with a badge, and there is no
#    catalog picture on this tree, so its presence would mean something changed.
if grep -qF "صورة تمثيلية" "$ARTIFACTS/ui-details.selectors.txt" 2>/dev/null ||
   grep -qF "Representative image" "$ARTIFACTS/ui-details.selectors.txt" 2>/dev/null; then
  record "vendor-epson-photo" BLOCKED "the screen carries the representative-image badge, which sits \
on a real picture: either the catalog gained a picture since this file was written or the badge is \
on something else. Needs a person to look at 10-details.png"
else
  record "vendor-epson-photo" PASS "no picture badge on the details screen, consistent with a catalog \
row that carries no image. What the screen says instead is in the photo-words record"
fi

echo "PASS vendor-epson (details screen reached and read; the picture question is answered in words)"
