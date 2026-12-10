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
# settings-export - the data export path, and what it does not contain.
#
# A pass proves: Settings opens, the export screen offers the job formats, choosing
# Jobs (CSV) produces a file the app names on screen, the file exists on the device,
# it has a header, and it carries no credential-shaped field. That last part is the
# redaction claim: a printer was added in this run, so a CSV that leaks credentials is
# the failure this scenario exists for.
preflight

add_printer settings-export "$SIM_HOST" "$SIM_PORT" IPP
if ! test_connection settings-export; then
  fail settings-export "the probe did not report the printer as responding"
fi
save_printer settings-export

open_settings
require_text settings-export "الإعدادات" "Settings" "the settings screen"
tap_label settings-export "تصدير البيانات" "Export data" "the Export data entry"
require_text settings-export "المهام (CSV)" "Jobs (CSV)" "the Jobs CSV export option"
tap_label settings-export "المهام (CSV)" "Jobs (CSV)" "the Jobs CSV export option"

path=""
i=0
while [ "$i" -lt 20 ]; do
  f=$(dump_screen export-result)
  path=$(sed -n "s/.*تم التصدير إلى: \([^']*\)'.*/\1/p" "$f" | head -1)
  [ -z "$path" ] && path=$(sed -n "s/.*Exported to: \([^']*\)'.*/\1/p" "$f" | head -1)
  [ -n "$path" ] && break
  if grep -qF "تعذر التصدير" "$f" 2>/dev/null || grep -qF "Export failed" "$f" 2>/dev/null; then
    fail settings-export "the app reported the export failed; see $f"
  fi
  sleep 1
  i=$((i + 1))
done
if [ -z "$path" ]; then
  fail settings-export "choosing Jobs (CSV) produced neither an exported-to path nor a \
failure message, so the export did nothing the user can see"
fi
pass settings-export "the app reported writing $path"

if ! adb shell "test -s '$path'" > /dev/null 2>&1; then
  fail settings-export "the app said it wrote $path but no non-empty file is there"
fi
pass settings-export "the exported file exists on the device"
adb shell "cat '$path'" > "$ARTIFACTS/export.csv" 2>/dev/null || true
if [ ! -s "$ARTIFACTS/export.csv" ]; then
  fail settings-export "the exported file is empty"
fi
if ! head -1 "$ARTIFACTS/export.csv" | grep -q ','; then
  fail settings-export "the exported CSV has no comma-separated header row"
fi
pass settings-export "the export has a header row"
if grep -qiE 'password|community|credential|secret' "$ARTIFACTS/export.csv"; then
  fail settings-export "the exported jobs CSV contains a credential-shaped field \
($(grep -oiE 'password|community|credential|secret' "$ARTIFACTS/export.csv" | sort -u | tr '\n' ' ')). \
A printer was added with credentials in this run, so this is a redaction defect"
fi
pass settings-export "the export carries no credential-shaped field"
echo "PASS settings-export"
