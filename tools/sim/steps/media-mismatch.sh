#!/usr/bin/env bash
# media-mismatch - the tray holds Letter, the job asks for A4.
#
# Rows: 31.5 (change the tray, settings re-checked), 32.5 (mismatch caught before send with
# a fix suggested), 38.18 (settings chosen from the printer's own constraints).
#
# The app has a paper source control - setupPaperSource, "Paper source (tray)" - and the
# drive had never touched it. That is what 31.5 needed and did not have.
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
: "${LIB:=$HERE/../lib.sh}"; : "${UI:=$HERE/../ui.py}"; : "${ARTIFACTS:=$PWD}"
: "${ADB:=adb}"; : "${SIM_HOST:=127.0.0.1}"; : "${SIM_PORT:=631}"
: "${SERIAL:=$(timeout 10 "$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}"
export ARTIFACTS UI ADB SERIAL
mkdir -p "$ARTIFACTS"
. "$LIB"; . "$HERE/_common.sh"; . "$HERE/_evidence.sh"
FIXTURE_PDF="${FIXTURE_PDF:-$HERE/../fixtures/tolba-test.pdf}"

preflight
add_printer media-mismatch "$SIM_HOST" "$SIM_PORT" IPP probe
test_connection media-mismatch || fail media-mismatch "the probe did not report the printer \
as responding, so every setting below is about a device the app never reached"
save_printer media-mismatch

share_pdf media-mismatch
enter_print_flow media-mismatch
goto_setup media-mismatch || fail media-mismatch "the app could not load print settings from \
a device that answers IPP on $SIM_HOST:$SIM_PORT"

# 38.18: the settings sheet, with the options the printer actually reports.
dump_screen "setup-before"
shot_verified "20-setup" "Print setup" "إعدادات الطباعة" "Supported printing options" \
  "خيارات الطباعة المدعومة"

# 31.5: change the paper source by hand, then read the sheet again. The device reports A4
# supported and Letter ready, so moving the source has to make the app re-read something.
before="$ARTIFACTS/ui-setup-before.selectors.txt"
dump_screen "tray-before" > /dev/null
if tap_scrolling "$L10N_setupPaperSource_ar" "$L10N_setupPaperSource_en"; then
  sleep 1
  shot_verified "21-paper-source" "$L10N_setupPaperSource_ar" "$L10N_setupPaperSource_en" "Letter" "A4"
  dump_screen "tray-after" > /dev/null
  record_new_texts media-mismatch "tray-reread" "$ARTIFACTS/ui-tray-before.selectors.txt" \
    "$ARTIFACTS/ui-tray-after.selectors.txt" "the paper source was opened on a device whose ready media disagrees with the request"
else
  record "media-mismatch-tray" BLOCKED "could not bring the paper source control into view \
after scrolling; the app publishes setupPaperSource (\"Paper source (tray)\"), so either the \
control is not drawn on this screen or this step cannot reach it. Not the same as the app \
having no tray control."
fi

# 32.5: the warning. The app publishes a Warnings block (setupWarningsTitle); whether it
# appears for this mismatch, and what it says, is what the run reports.
dump_screen "warn-before" > /dev/null
shot_verified "22-warning" "Warnings" "تنبيهات" "Warning" "تحذير"
record_new_texts media-mismatch "warning-wording" "$ARTIFACTS/ui-warn-before.selectors.txt" \
  "$ARTIFACTS/ui-setup-before.selectors.txt" "the setup sheet was read after the source was chosen"

echo "media-mismatch: journey driven; any assertion this file could not ground is recorded BLOCKED in steps.jsonl and its row stays open"
