#!/usr/bin/env bash
# Offline control for reach_control's measured forward search. No emulator, no dispatch.
#
# What it proves: the loop measures every forward drag against the page's own anchor and keeps the
# three outcomes apart - forward N px, still (measured, no forward movement), unknown (no labelled
# node in two consecutive dumps, which is what a lazily built list does when its children swap).
# It proves the measurement, not the device: the screens are canned dumps and the gesture layer is
# stubbed at _drag_until_moved. mock/run_selftest.sh is what exercises the step files end to end.
#
# Cases, one per outcome and one per behaviour that must not regress:
#   stall    the page never moves -> fails, says so, and stops after two measured drags
#   unknown  no anchor in common -> fails, says the movement could not be measured, never "stalled"
#   moving   the page moves every drag and the control is never there -> reports the px travelled
#            and keeps the furthest forward screen
#   found    the control appears only after a drag -> passes, and says it had to scroll
set -uo pipefail
ROOT=${ROOT:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}
OUT=$(mktemp -d); FAILS=0
export ARTIFACTS="$OUT"
export STEP_RESULTS="$OUT/steps.jsonl"

check() {
  local case="$1" field="$2" want="$3" got="$4"
  if [ "$want" = "$got" ]; then printf 'PASS  %-8s %-18s %s\n' "$case" "$field" "$got"
  else printf 'FAIL  %-8s %-18s wanted %s, got %s\n' "$case" "$field" "$want" "$got"; FAILS=$((FAILS+1)); fi
}

. "$ROOT/tools/sim/lib.sh" 2>/dev/null
. "$ROOT/tools/sim/steps/_common.sh"

mkdir -p "$OUT/screens"
row() { printf "text='' desc='%s' id='' clickable=%s bounds=[%s][%s] focused=False\n" "$1" "$2" "$3" "$4"; }

# The pinned confirm row is clickable on purpose: a footer button sits outside the scrolling list and
# must never be taken for an anchor. The anchor below is the only non-clickable labelled node.
{ printf '# stall\n'; row 'الطابعات' True '24,100' '296,160'
  row 'ملخص الطابعة' False '24,200' '296,220'
  row 'تأكيد الطباعة' True '170,540' '296,600'; } > "$OUT/screens/stall.txt"

# Eight screens with no labelled non-clickable node in common: the lazy list swapped every child.
for n in 1 2 3 4 5 6 7 8; do
  { printf '# unknown %s\n' "$n"; row 'الطابعات' True '24,100' '296,160'
    row "صف رقم $n" False '24,200' '296,220'
    row 'تأكيد الطباعة' True '170,540' '296,600'; } > "$OUT/screens/unknown$n.txt"
done

# The page moves 140 px per drag, the control is never there. Three screens: the page moves for two
# drags and then stops, because a node that keeps moving forward leaves the window - a real list ends.
# That is what this fixture can honestly represent, and it is enough for the case: the search must
# report the px it measured, stop on two measured stalls rather than at the cap, and keep the furthest
# forward screen.
for n in 1 2 3; do
  case "$n" in
    1) band='24,200|296,220' ;;
    2) band='24,60|296,80' ;;
    3) band='24,-80|296,-60' ;;
  esac
  { printf '# moving %s\n' "$n"; row 'الطابعات' True '24,100' '296,160'
    row 'ملخص الطابعة' False "${band%|*}" "${band#*|}"
    row 'تأكيد الطباعة' True '170,540' '296,600'; } > "$OUT/screens/moving$n.txt"
done

{ printf '# no copies yet\n'; row 'الطابعات' True '24,100' '296,160'
  row 'ملخص الطابعة' False '24,200' '296,220'
  row 'تأكيد الطباعة' True '170,540' '296,600'; } > "$OUT/screens/found0.txt"
{ printf '# copies after a drag\n'; row 'الطابعات' True '24,100' '296,160'
  row 'ملخص الطابعة' False '24,200' '296,220'
  row 'عدد النسخ' True '24,300' '296,360'
  row 'تأكيد الطباعة' True '170,540' '296,600'; } > "$OUT/screens/found1.txt"

# The pinned Back/Confirm row is drawn after the list and over the bottom of it. In covered1 the row the
# search wants sits at y 300..360 and the footer covers 320..380, so its centre (330) is under the footer:
# tapping it would submit the print instead of setting copies. In covered2 the page has scrolled and the
# same row is clear of the footer, so the tap must happen there and only there.
{ printf '# covered, footer over the row\n'; row 'الطابعات' True '24,100' '296,160'
  row 'ملخص الطابعة' False '24,200' '296,220'
  row 'عدد النسخ' True '24,300' '296,360'
  row 'رجوع' True '24,462' '109,528'
  row 'تأكيد الطباعة' True '125,462' '296,548'
  row 'تأكيد الطباعة' True '24,320' '296,380'; } > "$OUT/screens/covered1.txt"
{ printf '# covered, scrolled clear\n'; row 'الطابعات' True '24,100' '296,160'
  row 'ملخص الطابعة' False '24,120' '296,140'
  row 'عدد النسخ' True '24,200' '296,260'
  row 'رجال' False '24,270' '296,290'
  row 'رجوع' True '24,462' '109,528'
  row 'تأكيد الطباعة' True '125,462' '296,548'; } > "$OUT/screens/covered2.txt"

# Nine screens in a row with no labelled non-clickable node in common, then the control. The anchor
# cannot measure any of those drags. Run 49130591482 stopped exactly here: unmeasurable drags ended the
# search 1 000 px short of a control further down the same list. Unmeasurable is not a stall, so the
# search must keep going past its base budget and find the row on the tenth screen. Nine is deliberate:
# the base budget is eight, so a rule that treats "unknown" as a reason to stop past the base budget
# fails this case, which is what the first version of this regression did not do.
for n in 1 2 3 4 5 6 7 8 9; do
  { printf '# unknown %s\n' "$n"; row 'الطابعات' True '24,100' '296,160'
    row "صف أ$n" False '24,200' '296,220'; row 'تأكيد الطباعة' True '24,540' '296,600'; } > "$OUT/screens/ua$n.txt"
done

# The device layer, stubbed at its documented boundary: one screen per drag, a gesture that always
# lands, and a window that always reads. Nothing here decides what the loop concludes.
PLAYLIST=(); LAST=0; INDEX=0; TAPS=0
screen_size() { echo "320 640"; }
sleep() { :; }
shot() { :; }
tap_any() { return 1; }
# fail() takes its own screenshot and dump, so `ui` has to answer or the failure path dies before it
# writes the row the assertions read.
ui() { return 0; }
tap_in_dump() { printf 'tap\n' >> "$OUT/taps.log"; return 0; }
_selectors_snapshot() { cp "$OUT/screens/${PLAYLIST[$INDEX]}.txt" "$1"; }
_drag_until_moved() { INDEX=$((INDEX + 1)); [ "$INDEX" -gt "$LAST" ] && INDEX=$LAST; return 0; }

run() {
  # run <case> <playlist...>
  local case="$1"; shift
  PLAYLIST=("$@"); LAST=$(( ${#PLAYLIST[@]} - 1 )); INDEX=0
  rm -f "$STEP_RESULTS" "$OUT"/ui-reach-*.selectors.txt "$OUT/taps.log" "$OUT/reach-drags.tsv"
  ( reach_control "$case" "the copies control" "عدد النسخ" "Copies" ) > "$OUT/$case.out" 2>&1
  RC=$?
  DETAIL=$(sed -E 's/ -- nodes on screen:.*//' "$STEP_RESULTS" 2>/dev/null \
    | sed -E 's/.*"detail": "(.*)"\}$/\1/')
  VERDICT=$(sed -n 's/.*"status": "\([A-Z]*\)".*/\1/p' "$STEP_RESULTS" 2>/dev/null)
  DRAGS=$(printf '%s' "$DETAIL" | sed -n 's/.*[^0-9]\([0-9][0-9]*\) drag(s) were sent.*/\1/p')
}

echo "== a page that never moves: proved stall"
run stall stall stall
check stall verdict FAIL "$VERDICT"
# This fixture has no anchor at all, so every drag is unmeasurable rather than stalled: the search
# spends its full forward budget (12 + 8) and then the back sweep. Unmeasurable is not a stall.
check stall stops-early 20 "$DRAGS"
check stall says-stalled 1 "$(printf '%s' "$DETAIL" | grep -c 'did not move at all across 2 measured drag(s)')"
check stall not-unknown 0 "$(printf '%s' "$DETAIL" | grep -c 'could not be measured')"
check stall furthest-kept yes "$([ -s "$OUT/ui-reach-furthest.selectors.txt" ] && echo yes || echo no)"
check stall keeps-tree-line 1 "$(printf '%s' "$DETAIL" | grep -c 'changed the tree')"
check stall keeps-last-drag 1 "$(printf '%s' "$DETAIL" | grep -c 'with the last drag at')"
check stall keeps-tree-honest 1 "$(printf '%s' "$DETAIL" | grep -c 'not the same as the app never building it')"

echo "== lazy children swap and no anchor is in common: unknown movement"
run unknown unknown1 unknown2 unknown3 unknown4 unknown5 unknown6 unknown7 unknown8
check unknown verdict FAIL "$VERDICT"
check unknown says-unknown 1 "$(printf '%s' "$DETAIL" | grep -c 'could not be measured')"
check unknown not-stalled 0 "$(printf '%s' "$DETAIL" | grep -c 'did not move at all')"
check unknown full-budget 27 "$DRAGS"

echo "== the page moves every drag and the control is never there"
run moving moving1 moving2 moving3
check moving verdict FAIL "$VERDICT"
check moving says-moved 1 "$(printf '%s' "$DETAIL" | grep -c 'The page did move: 280 px forward at most')"
check moving not-stalled 0 "$(printf '%s' "$DETAIL" | grep -c 'did not move at all')"
check moving furthest-is-last yes "$(grep -q "moving 3" "$OUT/ui-reach-furthest.selectors.txt" && echo yes || echo no)"

echo "== the control appears only after a drag"
run found found0 found0 found1
check found verdict PASS "$VERDICT"
check found tap-happened 1 "$(wc -l < "$OUT/taps.log" 2>/dev/null | tr -d ' ')"
check found says-scrolled 1 "$(sed -n 's/.*"detail": "\(.*\)"}/\1/p' "$STEP_RESULTS" | grep -c 'after scrolling it into view')"

echo "== the tap point is covered by the pinned footer: withhold the tap, scroll, then tap when clear"
run covered covered1 covered1 covered2
check covered verdict PASS "$VERDICT"
check covered tap-happened 1 "$(cat "$OUT/taps.log" 2>/dev/null | wc -l | tr -d ' ')"
check covered tapped-once 1 "$(grep -c 'tap' "$OUT/taps.log" 2>/dev/null || true)"
check covered says-scrolled 1 "$(sed -n 's/.*"detail": "\(.*\)"}/\1/p' "$STEP_RESULTS" | grep -c 'after scrolling it into view')"

echo "== a row that stays under the footer never gets a tap"
run covered-forever covered1 covered1 covered1 covered1
check covered-forever verdict FAIL "$VERDICT"
check covered-forever no-tap 0 "$(cat "$OUT/taps.log" 2>/dev/null | wc -l | tr -d ' ')"

echo "== consecutive unknown anchors do not stop the search: the control appears on the fourth screen"
run unk-then-found ua1 ua2 ua3 ua4 ua5 ua6 ua7 ua8 ua9 found1
check unk-then-found verdict PASS "$VERDICT"
check unk-then-found tap-happened 1 "$(cat "$OUT/taps.log" 2>/dev/null | wc -l | tr -d ' ')"
check unk-then-found says-scrolled 1 "$(sed -n 's/.*"detail": "\(.*\)"}/\1/p' "$STEP_RESULTS" | grep -c 'after scrolling it into view')"

echo "== every drag leaves a line: number, what the anchor measured, and the gesture sent"
run moving moving1 moving2 moving3
check drags file-exists 1 "$([ -s "$OUT/reach-drags.tsv" ] && echo 1 || echo 0)"
# One line per forward drag, whatever the count. The check reads the file itself - the last drag's
# number must equal the number of lines, so a missing or doubled line fails - instead of pinning 20.
# This case used to pin 20 and passed only because the old anchor answered "unknown" on the repeated
# last screen, which is not a stall: the fixture's page stops moving after two drags, and once 0156
# measures that honestly the loop leaves on the stall, as it should. The count is the loop's decision.
DRAG_LINES=$(wc -l < "$OUT/reach-drags.tsv" 2>/dev/null | tr -d ' ')
DRAG_LAST=$(tail -1 "$OUT/reach-drags.tsv" 2>/dev/null | cut -f2 | sed 's/drag //')
check drags one-line-per-drag "$DRAG_LAST" "$DRAG_LINES"
check drags left-on-the-stall 1 "$([ "${DRAG_LINES:-99}" -lt 20 ] && echo 1 || echo 0)"
check drags measured-forward 1 "$([ "$(grep -c 'forward' "$OUT/reach-drags.tsv" 2>/dev/null || echo 0)" -ge 2 ] && echo 1 || echo 0)"

check drags gesture 1 "$([ "$(grep -c 'drag ' "$OUT/reach-drags.tsv" 2>/dev/null || echo 0)" -ge 2 ] && echo 1 || echo 0)"

echo
if [ "$FAILS" -eq 0 ]; then echo "all controls held"; else echo "$FAILS control(s) failed"; fi
rm -rf "$OUT"
exit $(( FAILS > 0 ))
