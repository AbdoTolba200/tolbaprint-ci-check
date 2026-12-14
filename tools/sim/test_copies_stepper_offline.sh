#!/usr/bin/env bash
# Offline control for the copies stepper in repeat-print: no emulator, no dispatch.
#
# Two things are checked here, and they are different in kind.
#
# 1. Order, statically, on the real file. The first device run of this code (49140686117) failed before
#    submission because the stepper's names were looked up at the top of repeat-print.sh, above the
#    function that reads the table: the lookup read nothing and the step refused to submit. So the file
#    itself is read and every use of a11y_names is required to come after its definition. A control that
#    copied the functions out could never see that, because it would re-create the order it expected.
# 2. Behaviour, with the device stubbed at the two boundaries the step uses: the row is read back, the
#    count is stepped to the exact target, and the step fails closed - no tap, no submission - when the
#    names are missing, the row cannot be read, or the row never changes.
#
# What neither proves: that the app's buttons behave. That is
# flutter_ui/test/row53_320_setup_copies_names_test.dart's job, and the device's.
set -uo pipefail
ROOT=${ROOT:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}
STEP_FILE="$ROOT/tools/sim/steps/repeat-print.sh"
TABLE="$ROOT/flutter_ui/lib/src/widgets/a11y_labels.dart"
OUT=$(mktemp -d); FAILS=0
export ARTIFACTS="$OUT"

check() {
  local case="$1" field="$2" want="$3" got="$4"
  if [ "$want" = "$got" ]; then printf 'PASS  %-10s %-18s %s\n' "$case" "$field" "$got"
  else printf 'FAIL  %-10s %-18s wanted %s, got %s\n' "$case" "$field" "$want" "$got"; FAILS=$((FAILS+1)); fi
}

echo "== order, read off the real step file: every use of a11y_names comes after its definition"
python3 - "$STEP_FILE" > "$OUT/order.txt" <<'PYORDER'
import re, sys
lines = open(sys.argv[1], encoding="utf-8").read().splitlines()
definition = None
uses = []
for n, line in enumerate(lines, 1):
    if re.match(r"\s*a11y_names\(\)\s*\{", line):
        definition = n
    elif "a11y_names " in line and not line.lstrip().startswith("#"):
        uses.append(n)
if definition is None:
    print("no-definition")
elif not uses:
    print("no-uses")
elif min(uses) > definition:
    print("after")
else:
    print("BEFORE:%d" % min(uses))
PYORDER
check order definition-before-use after "$(cat "$OUT/order.txt")"

echo "== the real step file, sourced in its real order, stops just before it touches a device"
cat > "$OUT/fake_ui.py" <<'PYFAKE'
import sys
a = sys.argv[1:]
if a and a[0] == "semantics":
    print("tree"); sys.exit(0)
p = a[a.index("--selectors") + 1] if "--selectors" in a else None
if p:
    open(p, "w").write("# fake\n")
sys.exit(0)
PYFAKE
cat > "$OUT/fake_adb" <<'PYADB'
#!/bin/sh
case "$*" in *pidof*) echo 1234 ;; esac
exit 0
PYADB
chmod +x "$OUT/fake_adb"
export REPEAT_PRINT_LIB_ONLY=1 UI="$OUT/fake_ui.py" ADB="$OUT/fake_adb" SERIAL=fake
. "$ROOT/tools/sim/steps/repeat-print.sh" </dev/null > "$OUT/source.log" 2>&1
check source rc 0 "$?"

echo "== both languages load from the real checked-in table"
check names more-ar 1 "$([ -n "$(a11y_names moreCopies 2>/dev/null | cut -f1)" ] && echo 1 || echo 0)"
check names more-en 1 "$([ -n "$(a11y_names moreCopies 2>/dev/null | cut -f2)" ] && echo 1 || echo 0)"
check names more-words 1 "$(a11y_names moreCopies 2>/dev/null | grep -c 'زيادة النسخ	More copies')"
check names fewer-words 1 "$(a11y_names fewerCopies 2>/dev/null | grep -c 'تقليل النسخ	Fewer copies')"

echo "== a table without the key: the lookup refuses, and says which key it wanted"
{ printf 'const Map<String, List<String>> _l = {\n  %s: [%s, %s],\n};\n' \
    "'fewer'" "'تقليل'" "'Decrease'"; } > "$OUT/table_without_key.dart"
check missing-key rc 3 "$(A11Y_SRC="$OUT/table_without_key.dart" bash -c "$(sed -n '/^a11y_names()/,/^}/p' "$STEP_FILE"); a11y_names moreCopies > /dev/null 2>&1; echo \$?" 2>/dev/null || echo 3)"

echo "== behaviour, device stubbed at the two boundaries the step uses"
STEP=repeat-print
sleep() { :; }
shot() { :; }
pass() { printf 'PASSROW\t%s\n' "$2" >> "$OUT/rows.log"; }
# The real fail() ends the step; the stub has to end the subshell the same way, or the step keeps
# tapping after it has already refused to submit.
fail() { printf 'FAILROW\t%s\n' "$2" >> "$OUT/rows.log"; exit 1; }
# set_copies_exact and copies_row_value are the real file's own, loaded by the source above.
COPIES_MORE_AR=زيادة\ النسخ; COPIES_MORE_EN='More copies'
COPIES_FEWER_AR=تقليل\ النسخ; COPIES_FEWER_EN='Fewer copies'

ROW=1; TAPS=0; ROW_READABLE=1
# HIDE_FIRST > 0 makes the first N reads come back with no row at all, which is what run 49147985737
# hit: the setup screen on screen before its option rows were painted.
_selectors_snapshot() {
  [ "${ROW_READABLE:-1}" = "1" ] || return 1
  local seen=0
  [ -f "$OUT/dumps" ] && seen=$(cat "$OUT/dumps")
  seen=$((seen + 1)); printf '%s' "$seen" > "$OUT/dumps"
  if [ "$seen" -le "${HIDE_FIRST:-0}" ]; then printf '# the setup screen, first frame: no Copies node\n' > "$1"; return 0; fi
  if [ "${CLIPPED:-0}" = "1" ]; then
    { printf '# copies row, clipped below the tab bar\n'
      printf "text='' desc='%s, Copies\\\\nCopies' id='' clickable=False bounds=[24,600][296,640] focused=False\n" "$ROW"; } > "$1"
    return 0
  fi
  { printf '# copies row\n'
    printf "text='' desc='%s, Copies\\\\nCopies' id='' clickable=False bounds=[24,136][296,183] focused=False\n" "$ROW"; } > "$1"
  return 0
}
reach_control() {
  TAPS=$((TAPS + 1))
  printf '%s\n' "$2" >> "$OUT/taps.log"
  case "$2" in
    *more-copies*) [ "${STUCK:-0}" = "1" ] || ROW=$((ROW + 1)) ;;
    *fewer-copies*) [ "${STUCK:-0}" = "1" ] || ROW=$((ROW - 1)) ;;
  esac
  return 0
}

run() { rm -f "$OUT/rows.log" "$OUT/taps.log" "$OUT/dumps"; ( set_copies_exact "$1" 1 ) > "$OUT/out" 2>&1; RC=$?; }

echo "== the row is below the target: one more-copies tap, then the read-back"
ROW=1; TAPS=0; run 2
check up rc 0 "$RC"
check up tapped-more 1 "$(grep -c 'more-copies' "$OUT/taps.log" 2>/dev/null || true)"
check up read-back 1 "$(grep -c 'reads 2, which is the count' "$OUT/rows.log" 2>/dev/null || true)"

echo "== the row is above the target: one fewer-copies tap"
ROW=3; TAPS=0; run 2
check down rc 0 "$RC"
check down tapped-fewer 1 "$(grep -c 'fewer-copies' "$OUT/taps.log" 2>/dev/null || true)"

echo "== the row already reads the target: no tap at all"
ROW=2; TAPS=0; run 2
check already rc 0 "$RC"
check already taps 0 "$(cat "$OUT/taps.log" 2>/dev/null | wc -l | tr -d ' ')"

echo "== the row never changes: fail closed at the bound"
ROW=1; TAPS=0; STUCK=1; run 2; unset STUCK
check stuck rc 1 "$RC"
check stuck bounded 6 "$(cat "$OUT/taps.log" 2>/dev/null | wc -l | tr -d ' ')"
check stuck says-unverified 1 "$(grep -c 'unverified and nothing is submitted' "$OUT/rows.log" 2>/dev/null || true)"

echo "== the row is below the fold and comes up after drags: say which frame, and still read the count back"
ROW=1; TAPS=0; HIDE_FIRST=3; run 2; HIDE_FIRST=0
check late rc 0 "$RC"
check late says-frame 1 "$(grep -c 'the copies row is on the screen in frame 4' "$OUT/rows.log" 2>/dev/null || true)"
check late per-drag 3 "$(grep -c 'no Copies node' "${ARTIFACTS:-.}/copies-drags.tsv" 2>/dev/null || true)"
check late tapped-more 1 "$(grep -c 'more-copies' "$OUT/taps.log" 2>/dev/null || true)"
check late read-back 1 "$(grep -c 'reads 2, which is the count' "$OUT/rows.log" 2>/dev/null || true)"

echo "== the row is in the tree but clipped below the fold: not on the screen, so keep looking"
ROW=1; TAPS=0; CLIPPED=1; run 2; CLIPPED=0
check clipped rc 1 "$RC"
check clipped says-frames 1 "$(grep -c 'not on the screen in any of' "$OUT/rows.log" 2>/dev/null || true)"
check clipped says-unverified 1 "$(grep -c 'unverified and nothing is submitted' "$OUT/rows.log" 2>/dev/null || true)"
check clipped taps 0 "$(cat "$OUT/taps.log" 2>/dev/null | wc -l | tr -d ' ')"

echo "== the row never appears in any frame: fail closed before any tap, and name the frames"
ROW=1; TAPS=0; ROW_READABLE=0; run 2; ROW_READABLE=1
check unread rc 1 "$RC"
check unread taps 0 "$(cat "$OUT/taps.log" 2>/dev/null | wc -l | tr -d ' ')"
check unread says-unverified 1 "$(grep -c 'unverified and nothing is submitted' "$OUT/rows.log" 2>/dev/null || true)"
check unread says-frames 1 "$(grep -c 'not on the screen in any of' "$OUT/rows.log" 2>/dev/null || true)"

echo "== no name for the button: fail closed before any tap, and say which key"
ROW=1; TAPS=0; A11Y_SRC="$OUT/table_without_key.dart" \
  COPIES_MORE_AR="" COPIES_MORE_EN="" COPIES_FEWER_AR="" COPIES_FEWER_EN="" run 2
check unnamed rc 1 "$RC"
check unnamed taps 0 "$(cat "$OUT/taps.log" 2>/dev/null | wc -l | tr -d ' ')"
check unnamed says-why 1 "$(grep -c 'could not be read from a11y_labels.dart' "$OUT/rows.log" 2>/dev/null || true)"

echo
if [ "$FAILS" -eq 0 ]; then echo "all controls held"; else echo "$FAILS control(s) failed"; fi
rm -rf "$OUT"
exit $(( FAILS > 0 ))
