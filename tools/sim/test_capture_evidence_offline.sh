#!/usr/bin/env bash
# Offline control for the copies row's evidence reader. No emulator, no dispatch.
#
# Why this exists. Run 49218063689 sent a real Print-Job - capture 032-Print-Job, job-id 100,
# copies=2, media=iso_a4_210x297mm, a 1067-byte three-page A4 PDF, and the printer completed it by
# that id - and the step failed the round anyway, printing "copies= media=" empty. The capture it
# had just opened holds both values under request.job_attributes; the reader looked for a top-level
# "attributes" key that no capture has ever had. The data was in the file and the reader looked in
# the wrong place.
#
# What this proves: the reader finds the attributes where the capture actually puts them, judges the
# fixture's own document as the fixture once, and reports the printer's job id. The capture fixture
# here is the shape run 49218063689 produced, byte for byte in the fields that matter.
#
# What it does not prove: that the app sends them. That is the device's job, and the run above is
# the record of it doing so.
set -uo pipefail
ROOT=${ROOT:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}
OUT=$(mktemp -d); FAILS=0
FIXTURE="$ROOT/tools/sim/fixtures/repeat-print-3page.pdf"

check() {
  local case="$1" field="$2" want="$3" got="$4"
  if [ "$want" = "$got" ]; then printf 'PASS  %-8s %-16s %s\n' "$case" "$field" "$got"
  else printf 'FAIL  %-8s %-16s wanted %s, got %s\n' "$case" "$field" "$want" "$got"; FAILS=$((FAILS+1)); fi
}

field() { printf '%s' "$1" | tr ' ' '\n' | sed -n "s/^$2=//p" | head -1; }

mkdir -p "$OUT/capture/ipp"
cp "$FIXTURE" "$OUT/capture/ipp/032-Print-Job.document"
: > "$OUT/capture/ipp/032-Print-Job.bin"
cat > "$OUT/capture/ipp/032-Print-Job.json" <<'JSON'
{
  "seq": 32,
  "kind": "ipp",
  "operation": "Print-Job",
  "peer": "127.0.0.1",
  "status": "0x0000",
  "bytes": 1383,
  "request": {
    "operation": "Print-Job",
    "operation_code": 2,
    "request_id": -1842768614,
    "version": "2.0",
    "operation_attributes": {
      "attributes-charset": "utf-8",
      "attributes-natural-language": "en",
      "printer-uri": "ipp://10.0.2.2:631/",
      "requesting-user-name": "tolbaprint",
      "job-name": "tolba-sim.pdf",
      "document-format": "application/pdf"
    },
    "job_attributes": {
      "copies": 2,
      "media": "iso_a4_210x297mm",
      "sides": "one-sided",
      "print-quality": 4,
      "orientation-requested": 3
    },
    "document_bytes": 1067
  },
  "response": {
    "job-id": 100,
    "job-uri": "ipp://localhost/jobs/100",
    "job-state": 3,
    "job-state-reasons": "none"
  },
  "files": {
    "body": "ipp/032-Print-Job.bin",
    "document": "ipp/032-Print-Job.document"
  },
  "document": {
    "bytes": 1067,
    "sha256": "d865eaf78b68484de8180b72e9b220f898632b5363e8f113b45a6a6bd55dfd71",
    "format": "application/pdf",
    "truncated": false
  }
}
JSON

export REPEAT_PRINT_LIB_ONLY=1
export ARTIFACTS="$OUT"
export CAPTURE_DIR="$OUT/capture"
cd "$OUT" || exit 1
. "$ROOT/tools/sim/lib.sh" 2>/dev/null
. "$ROOT/tools/sim/steps/repeat-print.sh" 2>/dev/null

ev=$( copy_evidence 1 2>/dev/null )
echo "evidence: $ev"

echo "== the attributes are read where the capture puts them"
check capture copies 2 "$(field "$ev" copies)"
check capture media iso_a4_210x297mm "$(field "$ev" media)"
check capture job-id 100 "$(field "$ev" job_id)"
check capture pages 3 "$(field "$ev" pages)"
check capture identity-once repeat "$(field "$ev" identity_once)"
check capture identity-twice no "$(field "$ev" identity)"
check capture not-truncated no "$(field "$ev" truncated)"
check capture page-sizes "595x842,595x842,595x842" "$(field "$ev" page_sizes)"

echo "== the same capture under an older writer's flat shape still reads"
python3 - "$OUT/capture/ipp/032-Print-Job.json" <<'PY'
import json, sys
path = sys.argv[1]
data = json.load(open(path))
data.pop("request")
data["attributes"] = [["copies", 21, 2], ["media", 49, "iso_a4_210x297mm"]]
json.dump(data, open(path, "w"))
PY
ev2=$( copy_evidence 1 2>/dev/null )
check flat copies 2 "$(field "$ev2" copies)"
check flat media iso_a4_210x297mm "$(field "$ev2" media)"

echo "== a capture with neither shape reports nothing rather than guessing"
python3 - "$OUT/capture/ipp/032-Print-Job.json" <<'PY'
import json, sys
path = sys.argv[1]
data = json.load(open(path))
data.pop("attributes", None)
json.dump(data, open(path, "w"))
PY
ev3=$( copy_evidence 1 2>/dev/null )
check unknown copies "" "$(field "$ev3" copies)"
check unknown attrs-seen 0 "$(field "$ev3" attrs_seen)"

echo "== the verdict: what was read decides, and what was not read blocks"
# Run 49218063689's failure reached FAIL on an unreadable capture. The four outcomes, one line each.
v() { copies_row_verdict 1 "$1" 2; printf '\n'; }
check verdict nothing-read blocked "$(v "copies= media= pages=3 truncated=no identity=no identity_once=repeat fixture_pages=3 attrs_seen=0" | cut -d: -f1)"
check verdict nothing-read-says-so 1 "$(v "copies= media= pages=3 truncated=no identity=no identity_once=repeat fixture_pages=3 attrs_seen=0" | grep -c 'no attribute map this reader understands' || true)"
check verdict protocol-shape pass "$(v "$( printf '%s' "$ev" | sed 's/$/ attrs_seen=5/')" | cut -d: -f1)"
check verdict duplicated-content pass "$(v "copies= media=iso_a4_210x297mm pages=6 truncated=no identity=inorder identity_once=no fixture_pages=3 attrs_seen=2" | cut -d: -f1)"
check verdict read-and-no-copies fail "$(v "copies= media=iso_a4_210x297mm pages=3 truncated=no identity=no identity_once=repeat fixture_pages=3 attrs_seen=5" | cut -d: -f1)"
check verdict read-and-no-copies-says-so 1 "$(v "copies= media=iso_a4_210x297mm pages=3 truncated=no identity=no identity_once=repeat fixture_pages=3 attrs_seen=5" | grep -c 'did not reach the printer' || true)"

echo
if [ "$FAILS" -eq 0 ]; then echo "all capture-evidence controls held"; else echo "$FAILS control(s) failed"; fi
rm -rf "$OUT"
exit $(( FAILS > 0 ))
