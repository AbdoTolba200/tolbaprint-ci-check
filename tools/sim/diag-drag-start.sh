#!/usr/bin/env bash
# One-minute device check for the drag that never moved the list. It asserts nothing; it prints.
#   bash tools/sim/diag-drag-start.sh
# Run it on the emulator with the app on the screen that failed (Manual add for healthy, Print setup
# for repeat-print). It answers three things with numbers: which y the harness would drag from and
# why, what owns that y, and how far the content actually moves from that y versus from a gap.
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
: "${LIB:=$HERE/lib.sh}"
: "${ARTIFACTS:=${PWD}/diag}"
: "${ADB:=adb}"
mkdir -p "$ARTIFACTS"
. "$LIB"
. "$HERE/steps/_common.sh"
sleep() { :; }
read -r W H <<< "$(screen_size)"
echo "window: ${W:-?}x${H:-?}"
DUMP="$ARTIFACTS/diag-before.selectors.txt"
_selectors_snapshot "$DUMP" || { echo "the tree could not be read"; exit 1; }
chosen=$(_drag_start_y "$DUMP" "$((H * 55 / 100))" "$H")
echo "drag start the harness would choose: $chosen"
x=$(cut -d" " -f1 <<< "$chosen"); y=$(cut -d" " -f2 <<< "$chosen")
echo "  dragging from x=$x (the page padding, not the centre) so the gesture starts outside any card"
echo "--- what owns y=$y"
python3 - "$DUMP" "$y" <<'PY'
import re, sys
path, y = sys.argv[1], int(sys.argv[2])
NODE = re.compile(r"text='((?:[^'\\]|\\.)*)' desc='((?:[^'\\]|\\.)*)' id='((?:[^'\\]|\\.)*)'"
                  r" clickable=(True|False) bounds=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")
hits = []
for line in open(path, encoding="utf-8", errors="replace"):
    if line.startswith("#"):
        continue
    m = NODE.search(line)
    if not m:
        continue
    label = (m.group(1) or m.group(2) or m.group(3)).strip()
    y1, y2 = int(m.group(6)), int(m.group(8))
    if y1 <= y <= y2:
        hits.append("%s%s" % ("CLICKABLE " if m.group(4) == "True" else "", label[:60]))
print("  " + ("; ".join(hits) if hits else "nothing at that y"))
PY

echo "--- one slow swipe from the chosen y"
cp "$DUMP" "$ARTIFACTS/diag-a-before.txt"
adb shell input swipe "$x" "$y" "$x" "$((y - H * 30 / 100))" 900 > /dev/null 2>&1 || true
sleep 1
_selectors_snapshot "$ARTIFACTS/diag-a-after.txt" || true
echo "  content moved $(_scroll_anchor_shift "$ARTIFACTS/diag-a-before.txt" "$ARTIFACTS/diag-a-after.txt" "$y")"

echo "--- one slow swipe from the start the dump offers next"
gap=$(_drag_start_y "$ARTIFACTS/diag-a-after.txt" "$((H * 40 / 100))" "$H")
gx=$(cut -d" " -f1 <<< "$gap"); g=$(cut -d" " -f2 <<< "$gap")
echo "  second start: $gap"
cp "$ARTIFACTS/diag-a-after.txt" "$ARTIFACTS/diag-b-before.txt"
adb shell input swipe "$gx" "$g" "$gx" "$((g - H * 30 / 100))" 900 > /dev/null 2>&1 || true
sleep 1
_selectors_snapshot "$ARTIFACTS/diag-b-after.txt" || true
echo "  content moved $(_scroll_anchor_shift "$ARTIFACTS/diag-b-before.txt" "$ARTIFACTS/diag-b-after.txt" "$g")"

echo
echo "Reading it: first swipe 0 px and second swipe non-zero means the start point is the cause and"
echo "the list is fine. Both 0 px means the list is not scrollable where the harness is looking, which"
echo "is a different finding. Every dump is in $ARTIFACTS."
