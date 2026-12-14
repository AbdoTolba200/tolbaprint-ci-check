#!/usr/bin/env bash
# Offline control for where a content drag starts. No emulator, no dispatch.
#
# Why this exists. Run 49208258003 sent its first Print-Job (job 100, completed, copies=2) and then
# lost its second round to a drag: the Start printing search walked the confirmation screen, the plan
# card resolved, the page stopped scrolling, and the next swipe put the app back on the print setup
# screen - the app was dismissed by Android's back gesture, whose edge zone the drag had started in.
# The same run's log also shows three "TypeError: '>' not supported between instances of 'str' and
# 'int'" inside the padding picker, so some drags never had a measured start at all.
#
# What this proves:
#   * the picker's answer "x y gap(...)" is read as two numbers, with the sentence after them dropped
#     (before this, ${y_raw#* } kept the sentence, the numeric test rejected it, and every drag fell
#     back to the centre of the page while the measured gap was printed beside it);
#   * a drag never starts inside the back-gesture edge, even when the page padding sits there;
#   * a padding column that is already clear of both edges is kept;
#   * the start and end of every drag are in the line that reports it;
#   * the padding picker no longer raises on a screen whose band has no gap.
#
# What it does not prove: that the app consumes the gesture. That is the device's job.
set -uo pipefail
ROOT=${ROOT:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}
OUT=$(mktemp -d); FAILS=0
export ARTIFACTS="$OUT"

check() {
  local case="$1" field="$2" want="$3" got="$4"
  if [ "$want" = "$got" ]; then printf 'PASS  %-10s %-22s %s\n' "$case" "$field" "$got"
  else printf 'FAIL  %-10s %-22s wanted %s, got %s\n' "$case" "$field" "$want" "$got"; FAILS=$((FAILS+1)); fi
}

. "$ROOT/tools/sim/lib.sh" 2>/dev/null
. "$ROOT/tools/sim/steps/_common.sh"

row() { printf "text='' desc='%s' id='' clickable=%s bounds=[%s][%s] focused=False\n" "$1" "$2" "$3" "$4"; }

# The confirmation screen as run 49208258003 dumped it: chrome above, a tab bar below, cards from
# x=20, and the page padding at x=18. The widest gap between rows is 458..474.
{ row 'Back to Home' True '8,84' '56,132'
  row 'Print confirmation' False '60,97' '312,118'
  row 'Step 4 of 5: Confirm' False '20,156' '300,219'
  row 'Printer\nRunner printer\n10.0.2.2' False '20,312' '300,414'
  row 'Document plan and compatibility\nCopies: 2' False '20,470' '300,560'
  row 'Home\nTab 1 of 6' True '0,560' '53,640'
  row 'More\nTab 6 of 6' True '267,560' '320,640'; } > "$OUT/confirm.txt"

# The same screen with no gap wide enough for the picker: clickable rows, contiguous, filling the
# band. The gaps are searched between clickable rows only, so a screen of non-clickable cards still
# offers one - this is the case that reaches the fallback, and the fallback is what raised.
{ row 'Back to Home' True '8,84' '56,132'
  row 'A' True '20,0' '300,100'
  row 'B' True '20,100' '300,220'
  row 'C' True '20,220' '300,340'
  row 'D' True '20,340' '300,460'
  row 'E' True '20,460' '300,559'
  row 'Home\nTab 1 of 6' True '0,560' '53,640'; } > "$OUT/nowgap.txt"

# A screen whose padding column is already clear of both edges: the cards start at x=140, so the
# picker's column is 70, which is outside the edge zone and must be kept rather than replaced.
{ row 'Back to Home' True '8,84' '56,132'
  row 'Print confirmation' False '60,97' '312,118'
  row 'Card' False '140,140' '300,520'
  row 'Home\nTab 1 of 6' True '0,560' '53,640'; } > "$OUT/widepad.txt"

screen_size() { echo "320 640"; }
sleep() { :; }
_selectors_snapshot() { cp "$1" /dev/null 2>/dev/null; cp "$OUT/snap.txt" "$1" 2>/dev/null; return 0; }
# _drag_until_moved records the gesture it was handed and answers "moved" so the drag counts as a
# measurement without touching a device.
_drag_until_moved() { printf '%s %s %s\n' "$1" "$2" "$3" >> "$OUT/drags.txt"; return 0; }
DRAG_TOTAL=0; DRAG_MOVED=0

echo "== the picker's sentence is not read as part of the y"
pick=$( _drag_start_y "$OUT/confirm.txt" 352 640 )
check picker y-is-a-number 1 "$(printf '%s' "$pick" | awk '{print ($2 ~ /^[0-9]+$/)}')"
check picker starts-at-the-centre 160 "$(printf '%s' "$pick" | awk '{print $1}')"

echo "== a drag never starts in the back-gesture edge"
rm -f "$OUT/drags.txt"; cp "$OUT/confirm.txt" "$OUT/snap.txt"
_scroll_content 55
check drag x 160 "$(awk '{print $1}' "$OUT/drags.txt")"
check drag start-end-kept 1 "$(grep -c 'drag (160,' <<< "$DRAG_HOW")"
check drag end-named 1 "$(grep -c -- ')->(160,' <<< "$DRAG_HOW")"

echo "== a padding column clear of both edges is kept"
rm -f "$OUT/drags.txt"; cp "$OUT/widepad.txt" "$OUT/snap.txt"
_scroll_content 55
check widepad x 70 "$(awk '{print $1}' "$OUT/drags.txt")"

echo "== a band with no gap still gives a start, and does not raise"
rm -f "$OUT/drags.txt"; cp "$OUT/nowgap.txt" "$OUT/snap.txt"
err=$( _scroll_content 55 2>&1 )
check nowgap no-traceback 0 "$(printf '%s' "$err" | grep -c 'Traceback')"
check nowgap no-typeerror 0 "$(printf '%s' "$err" | grep -c 'not supported between instances')"
check nowgap has-a-start 1 "$([ -s "$OUT/drags.txt" ] && echo 1 || echo 0)"

echo
if [ "$FAILS" -eq 0 ]; then echo "all drag-geometry controls held"; else echo "$FAILS control(s) failed"; fi
rm -rf "$OUT"
exit $(( FAILS > 0 ))
