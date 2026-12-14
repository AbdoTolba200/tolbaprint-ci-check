#!/usr/bin/env bash
# Offline control for tap_scrolling's measured search: no emulator, no dispatch.
#
# Why this exists. Run 49153067046 could not tap Start printing on the confirmation screen and its
# failure line could not say whether the page had scrolled: eight looks, swipes between them, no
# record of a single drag, and the frame it gave up on overwritten by the next step. The screen in the
# failing screenshot still had content under the tab bar, so "not on screen" was a claim about frames
# nobody had proved moved.
#
# What this proves: every look is recorded, every drag's movement is written beside it, the frame the
# search gave up on is kept under its own name, and the failure sentence carries the frame count, the
# drag count and the last measurement.
#
# What it does not prove: that the app draws the button. That is the device's job, and a step that
# says "in no frame" after a measured walk is a screen finding to report, not a reason to look more.
set -uo pipefail
ROOT=${ROOT:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}
OUT=$(mktemp -d); FAILS=0
export ARTIFACTS="$OUT"

check() {
  local case="$1" field="$2" want="$3" got="$4"
  if [ "$want" = "$got" ]; then printf 'PASS  %-8s %-20s %s\n' "$case" "$field" "$got"
  else printf 'FAIL  %-8s %-20s wanted %s, got %s\n' "$case" "$field" "$want" "$got"; FAILS=$((FAILS+1)); fi
}

. "$ROOT/tools/sim/lib.sh" 2>/dev/null
. "$ROOT/tools/sim/steps/_common.sh"

mkdir -p "$OUT/screens"
row() { printf "text='' desc='%s' id='' clickable=%s bounds=[%s][%s] focused=False\n" "$1" "$2" "$3" "$4"; }
# The screen title, in the place the app draws it: the row after "Back to Home". _screen_title reads
# that row, and the search records it with every look so a report can say which screen it was on.
title_row() { row 'Back to Home' True '8,84' '56,132'; row "$1" False '60,97' '312,118'; }
# A page that scrolls: the plan card moves up 128 px per drag, and the action row is either below it
# or not there at all.
for n in 0 1 2 3 4 5 6; do
  y1=$(( 470 - 128 * n )); y2=$(( y1 + 90 ))
  { printf '# frame %s\n' "$n"; title_row 'Print confirmation'
    row 'Step 4 of 5: Confirm' False '20,156' '300,219'
    row 'Printer\nRunner printer\n10.0.2.2' False '20,312' '300,414'
    row 'Document plan and compatibility\nCopies: 2' False "20,$y1" "300,$y2"; } > "$OUT/screens/f$n.txt"
done
# The same page with the action row on it, below the plan card.
{ printf '# frame with the action row\n'; title_row 'Print confirmation'
  row 'Step 4 of 5: Confirm' False '20,156' '300,219'
  row 'Printer\nRunner printer\n10.0.2.2' False '20,312' '300,414'
  row 'Document plan and compatibility\nCopies: 2' False '20,150' '300,240'
  row 'Start printing' True '24,420' '296,476'; } > "$OUT/screens/action.txt"

PLAYLIST=(); LAST=0; INDEX=0; TAPS=0; TAPPABLE=1
screen_size() { echo "320 640"; }
sleep() { :; }
_selectors_snapshot() { cp "$OUT/screens/${PLAYLIST[$INDEX]}.txt" "$1"; }
_scroll_content() { INDEX=$((INDEX + 1)); [ "$INDEX" -gt "$LAST" ] && INDEX=$LAST; return 0; }
_scroll_content_back() { INDEX=$((INDEX - 1)); [ "$INDEX" -lt 0 ] && INDEX=0; return 0; }
MOVE='forward 128'
# MOVE_SEQ holds one value per line for a case whose page moves, stalls, then moves again; without it
# every drag reports MOVE. The counter lives in a file because _anchor_move runs in a command
# substitution and cannot keep state in a variable.
_anchor_move() {
  local n
  if [ -s "$OUT/move_seq" ]; then
    n=$(cat "$OUT/move_idx" 2>/dev/null || echo 0); n=$((n + 1)); printf '%s' "$n" > "$OUT/move_idx"
    sed -n "${n}p" "$OUT/move_seq"
  else
    printf '%s' "$MOVE"
  fi
}
tap_in_dump() {
  local dump="$1"; shift
  local label
  for label in "$@"; do
    [ -n "$label" ] || continue
    if grep -qF "$label" "$dump" 2>/dev/null && [ "${TAPPABLE:-1}" = "1" ]; then
      printf 'tap\n' >> "$OUT/taps.log"; return 0
    fi
  done
  return 1
}
# tap_label_scrolling ends the step through fail(), which exits the subshell the case runs in, so the
# sentence and the taps are written to files rather than to variables the parent cannot see.
fail() { printf '%s' "$2" > "$OUT/fail.txt"; exit 1; }
# pass() keeps the sentence: the frame a search found the control in belongs to the PASS line, not
# only to the record, or a report can say "tapped" without saying where.
pass() { printf '%s\n' "$2" >> "$OUT/pass.txt"; }

run() {
  local case="$1"; shift
  PLAYLIST=("$@"); LAST=$(( ${#PLAYLIST[@]} - 1 )); INDEX=0
  rm -f "$OUT/tap-drags.tsv" "$OUT/tap-drags-r1.tsv" "$OUT/ui-tapfail.selectors.txt" "$OUT/ui-tapfurthest.selectors.txt" "$OUT/taps.log" "$OUT/fail.txt" "$OUT/pass.txt" "$OUT/move_idx"
  ( tap_label_scrolling "confirm" "ابدأ الطباعة" "Start printing" "Start printing" ) > "$OUT/$case.out" 2>&1
  RC=$?
  TAPS=0; [ -f "$OUT/taps.log" ] && TAPS=$(wc -l < "$OUT/taps.log" | tr -d ' ')
  FAIL_TEXT=$(cat "$OUT/fail.txt" 2>/dev/null || true)
  RECORD=$( [ -f "$OUT/tap-drags.tsv" ] && wc -l < "$OUT/tap-drags.tsv" | tr -d ' ' || echo 0 )
}

noseq() { rm -f "$OUT/move_seq" "$OUT/move_idx"; }

echo "== the action row is below the fold and comes up after drags"
noseq; run found f0 f1 f2 action
check found rc 0 "$RC"
check found tapped 1 "${TAPS:-0}"
check found record-lines 4 "${RECORD:-?}"
check found record-absent 3 "$(grep -c '<label absent>' "$OUT/tap-drags.tsv" 2>/dev/null || true)"
check found record-present 1 "$(grep -c 'Start printing' "$OUT/tap-drags.tsv" 2>/dev/null || true)"
check found last-line-measured 1 "$(tail -1 "$OUT/tap-drags.tsv" | grep -c 'forward 128' || true)"

echo "== the row is never there: fail naming the frames, the drags and both artifacts"
noseq; run missing f0 f0 f0 f0 f0 f0 f0 f0
check missing rc 1 "$RC"
check missing tapped 0 "${TAPS:-0}"
check missing says-frames 1 "$(printf '%s' "$FAIL_TEXT" | grep -c 'frame(s) with a measured swipe')"
check missing says-drags 1 "$(printf '%s' "$FAIL_TEXT" | grep -c 'drag(s) were sent')"
check missing says-move 1 "$(printf '%s' "$FAIL_TEXT" | grep -c 'last measured movement was forward 128')"
check missing says-record 1 "$(printf '%s' "$FAIL_TEXT" | grep -c 'tap-drags.tsv')"
check missing says-frame-kept 1 "$(printf '%s' "$FAIL_TEXT" | grep -c 'ui-tapfail.selectors.txt')"
check missing keeps-dump 1 "$([ -s "$OUT/ui-tapfail.selectors.txt" ] && echo 1 || echo 0)"
check missing dump-is-the-last-frame 1 "$(grep -c 'frame 0' "$OUT/ui-tapfail.selectors.txt" 2>/dev/null || true)"
check missing record-one-per-frame 42 "${RECORD:-?}"
check missing says-still-moving 1 "$(printf '%s' "$FAIL_TEXT" | grep -c 'while the page was still moving' || true)"
check missing names-the-cap 1 "$(printf '%s' "$FAIL_TEXT" | grep -c 'cap (24 looks)' || true)"
check missing keeps-furthest 1 "$([ -s "$OUT/ui-tapfurthest.selectors.txt" ] && echo 1 || echo 0)"
check missing furthest-is-a-frame 1 "$(grep -c '^# frame' "$OUT/ui-tapfurthest.selectors.txt" 2>/dev/null || true)"

echo "== a page that stopped moving: the sentence says it is not a reach limit"
noseq; MOVE='still'; run stalled f0 f0 f0; MOVE='forward 128'
check stalled rc 1 "$RC"
check stalled says-stopped 1 "$(printf '%s' "$FAIL_TEXT" | grep -c 'with the page measured still' || true)"
check stalled names-two-stalls 1 "$(printf '%s' "$FAIL_TEXT" | grep -c 'stopped on two-stalls' || true)"
check stalled left-early 21 "${RECORD:-?}"
check stalled no-furthest 0 "$([ -s "$OUT/ui-tapfurthest.selectors.txt" ] && echo 1 || echo 0)"

echo "== replay of the failure: forward, still, still, forward, then the target"
# This is the shape that stopped run 49170363246 at frame 4 and, in the run before it, was followed by
# four more moving drags. A walk that leaves on two stills after the page has moved cannot pass this.
printf 'forward 128\nstill\nstill\nforward 128\n' > "$OUT/move_seq"; rm -f "$OUT/move_idx"
run replay f0 f0 f0 f0 action
check replay rc 0 "$RC"
check replay tapped 1 "${TAPS:-0}"
check replay kept-going 5 "${RECORD:-?}"
check replay found-the-row 1 "$(grep -c 'Start printing' "$OUT/tap-drags.tsv" 2>/dev/null || true)"

echo "== a page that moved once and then stalls: still followed to the cap"
printf 'forward 128\nstill\nstill\nstill\nstill\nstill\nstill\n' > "$OUT/move_seq"; rm -f "$OUT/move_idx"
run moved-then-stalled f0 f0 f0 f0 f0 f0 f0 f0
check moved-then-stalled rc 1 "$RC"
check moved-then-stalled reached-cap 42 "${RECORD:-?}"
check moved-then-stalled says-cap 1 "$(printf '%s' "$FAIL_TEXT" | grep -c 'cap (24 looks)' || true)"

echo "== a screen that changes under the search stops it and names both screens"
# The shape of run 49208258003's round 2: the confirmation screen was replaced by the print setup
# screen mid-walk, and the search kept looking for a control on the screen it had left. A dump from
# the other screen is not evidence about this one.
{ printf '# the screen the search started on\n'; title_row 'Print confirmation'
  row 'Step 4 of 5: Confirm' False '20,156' '300,219'; } > "$OUT/screens/confirm.txt"
{ printf '# a different screen entirely\n'; title_row 'Print setup'
  row 'Step 3 of 5: Setup' False '20,160' '300,223'
  row 'Confirm printing' True '125,462' '296,548'; } > "$OUT/screens/setup.txt"
noseq; run left-screen confirm confirm setup setup setup
check left-screen rc 1 "$RC"
check left-screen tapped 0 "${TAPS:-0}"
check left-screen stopped-at-the-change 3 "${RECORD:-?}"
check left-screen says-the-change 1 "$(printf '%s' "$FAIL_TEXT" | grep -c 'the screen changed under the search' || true)"
check left-screen names-both 1 "$(printf '%s' "$FAIL_TEXT" | grep -c 'Print confirmation -> Print setup at frame 3' || true)"
check left-screen not-a-cap 0 "$(printf '%s' "$FAIL_TEXT" | grep -c 'cap (24 looks)' || true)"
check left-screen record-names-screen 1 "$(grep -c 'Print setup' "$OUT/tap-drags.tsv" 2>/dev/null || true)"
check left-screen kept-the-frame 1 "$(grep -c 'Print setup' "$OUT/ui-tapfail.selectors.txt" 2>/dev/null || true)"

echo "== the frame is in the PASS line, and a round keeps its own record"
# Round 1 of 49208258003 found the control and its per-look record was then overwritten by round 2's,
# so the report could not say which frame it had appeared in. The suffix separates the records and
# the PASS line carries the frame, the drags and the file it came from.
noseq; TAP_RECORD_SUFFIX='-r1'; run framed f0 f1 f2 action; unset TAP_RECORD_SUFFIX
check framed rc 0 "$RC"
check framed says-the-frame 1 "$(grep -c 'in frame 4 after' "$OUT/pass.txt" 2>/dev/null || true)"
check framed names-the-record 1 "$(grep -c 'tap-drags-r1.tsv' "$OUT/pass.txt" 2>/dev/null || true)"
check framed record-is-per-round 4 "$(wc -l < "$OUT/tap-drags-r1.tsv" 2>/dev/null | tr -d ' ')"
check framed no-shared-record 0 "$([ -f "$OUT/tap-drags.tsv" ] && echo 1 || echo 0)"

echo "== the row is in the tree but nothing takes the tap: keep looking, then fail"
noseq; TAPPABLE=0; run untappable action action action; TAPPABLE=1
check untappable rc 1 "$RC"
check untappable tapped 0 "${TAPS:-0}"
check untappable keeps-looking 42 "${RECORD:-?}"

echo
if [ "$FAILS" -eq 0 ]; then echo "all tap-search controls held"; else echo "$FAILS control(s) failed"; fi
rm -rf "$OUT"
exit $(( FAILS > 0 ))
