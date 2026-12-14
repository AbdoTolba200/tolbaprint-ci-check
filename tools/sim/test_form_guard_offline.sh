#!/usr/bin/env bash
# Offline control for the two additions that came out of 49100629266: the add-form guard in front of
# the Test connection reach, and the anchor-shift measure that replaces "the tree changed" as proof
# that a list moved. No emulator, no dispatch: the screens are canned selector dumps.
set -uo pipefail
ROOT=${ROOT:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}
OUT=$(mktemp -d); FAILS=0
export ARTIFACTS="$OUT"
export STEP_RESULTS="$OUT/steps.jsonl"

check() {
  local case="$1" field="$2" want="$3" got="$4"
  if [ "$want" = "$got" ]; then printf 'PASS  %-16s %-22s %s\n' "$case" "$field" "$got"
  else printf 'FAIL  %-16s %-22s wanted %s, got %s\n' "$case" "$field" "$want" "$got"; FAILS=$((FAILS+1)); fi
}

. "$ROOT/tools/sim/lib.sh" 2>/dev/null
. "$ROOT/tools/sim/steps/_common.sh"
sleep() { :; }
shot() { :; }
SCREEN=""
ui() {
  local path=""
  while [ $# -gt 0 ]; do
    case "$1" in --selectors) path="$2"; shift 2 ;; --save) shift 2 ;; *) shift ;; esac
  done
  [ -n "$path" ] && cp "$SCREEN" "$path"
  return 0
}

# The form, as the app draws it: the field label the guard looks for.
{ printf '# selectors visible in this screen, in tree order\n'
  printf "text='' desc='الاسم الودي' id='' clickable=True bounds=[20,108][300,160] focused=True\n"
  printf "text='' desc='IP أو Hostname' id='' clickable=True bounds=[20,180][300,232] focused=False\n"
  printf "text='' desc='المنفذ' id='' clickable=True bounds=[20,260][300,312] focused=False\n"
  printf "text='' desc='اختبار الاتصال' id='' clickable=True bounds=[20,900][154,960] focused=False\n"
} > "$OUT/form.txt"
# The All sections sheet, which is what ui-manual-add.selectors.txt holds at the end of a run.
{ printf '# selectors visible in this screen, in tree order\n'
  printf "text='' desc='كل الأقسام' id='' clickable=True bounds=[24,400][296,460] focused=False\n"
  printf "text='' desc='إضافة يدويًا' id='' clickable=True bounds=[24,520][296,580] focused=False\n"
  printf "text='' desc='المزيد' id='' clickable=True bounds=[250,600][320,640] focused=False\n"
} > "$OUT/sheet.txt"
# Two dumps of the same list, one drag apart. The anchor is a plain label, not a button: the anchor
# rule only accepts a non-clickable node, because a pinned footer button does not move when the page
# does. Left clickable, these two dumps measured as "unknown" on the tree this file ships with.
{ printf '# a\n'
  printf "text='' desc='ملخص الطابعة' id='' clickable=False bounds=[24,260][296,320] focused=False\n"
  printf "text='' desc='رجوع' id='' clickable=True bounds=[24,540][150,600] focused=False\n"
} > "$OUT/before.txt"
{ printf '# b\n'
  printf "text='' desc='ملخص الطابعة' id='' clickable=False bounds=[24,140][296,200] focused=False\n"
  printf "text='' desc='رجوع' id='' clickable=True bounds=[24,420][150,480] focused=False\n"
} > "$OUT/after.txt"
cp "$OUT/before.txt" "$OUT/same.txt"

echo "== the guard in front of Test connection"
SCREEN="$OUT/form.txt"; rm -f "$STEP_RESULTS"
( _require_add_form guard-form ) > "$OUT/g1.out" 2>&1
check guard-form rc 0 "$?"
check guard-form no-row 0 "$(grep -c 'not on the Manual add form' "$OUT/g1.out" 2>/dev/null || true)"

SCREEN="$OUT/sheet.txt"; rm -f "$STEP_RESULTS"
( _require_add_form guard-sheet ) > "$OUT/g2.out" 2>&1
check guard-sheet rc 1 "$?"
check guard-sheet names-screen 1 "$(grep -c 'not on the Manual add form' "$OUT/g2.out" || true)"
check guard-sheet shows-nodes 1 "$(grep -c 'كل الأقسام' "$OUT/g2.out" || true)"

rm -f "$STEP_RESULTS"
( test_connection conn-on-sheet ) > "$OUT/g3.out" 2>&1
check conn-on-sheet fails-on-screen 1 "$(grep -c 'not on the Manual add form' "$OUT/g3.out" || true)"
check conn-on-sheet not-the-button 0 "$(grep -c 'could not bring Test connection' "$OUT/g3.out" || true)"

echo "== the anchor shift"
# The expected text carries the tree own format, which names how many outer candidates it found.
check anchor moved "-120 px (anchor 'ملخص الطابعة', 1 outer candidate(s))" "$(_scroll_anchor_shift "$OUT/before.txt" "$OUT/after.txt")"
check anchor still "+0 px (anchor 'ملخص الطابعة', 1 outer candidate(s))" "$(_scroll_anchor_shift "$OUT/before.txt" "$OUT/same.txt")"
check anchor unknown "unknown (no node is in both dumps)" "$(_scroll_anchor_shift "$OUT/before.txt" "$OUT/sheet.txt")"
check anchor missing "unknown (one of the two dumps is missing)" "$(_scroll_anchor_shift "$OUT/before.txt" "$OUT/nope.txt")"

echo
if [ "$FAILS" -eq 0 ]; then echo "all controls held"; else echo "$FAILS control(s) failed"; fi
rm -rf "$OUT"
exit $(( FAILS > 0 ))
