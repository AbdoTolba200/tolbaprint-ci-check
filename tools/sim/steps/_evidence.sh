# _evidence.sh - the helpers the row steps share, built only on functions I have read in
# tools/sim/lib.sh and tools/sim/steps/_common.sh.
#
# Read from lib.sh:      shot <label>            screenshot to $ARTIFACTS/<label>.png, bounded by
#                                                ADB_TIMEOUT, and it swallows a failure ("|| true")
#                        has_text_exact <text>   ui has-text --exact; exit 0 matched, 3 nothing
#                                                matched, 4 the tree could not be read at all
#                        has_text <text>         substring form
# Read from _common.sh:  record <name> <STATUS> <detail>, fail <step> <why>, pass <step> <why>,
#                        dump_screen <label>, new_texts <before> <after>, assert_no_text,
#                        tap_scrolling, open_jobs, add_printer, test_connection, save_printer
#
# Two mistakes worth keeping in mind, both mine: has_text_exact looked absent when I grepped
# _common.sh because it lives in lib.sh, and shot looked absent for the same reason. The functions
# were there; the search was in the wrong file. Read both files before concluding a helper is
# missing.
#
# Two rules from the gate ruling are enforced here:
#   a step that cannot reach its target says it could not reach it, not that the target is absent;
#   a capture that cannot prove which screen it is gets no screen name.

_evidence_needs() {
  local fn missing=""
  for fn in record fail pass shot has_text_exact dump_screen new_texts; do
    declare -F "$fn" > /dev/null 2>&1 || missing="$missing $fn"
  done
  if [ -n "$missing" ]; then
    echo "FATAL: this steps file needs$missing and they are not defined." >&2
    echo "       Nothing was driven. Fix the rig rather than the step." >&2
    exit 9
  fi
}
_evidence_needs

# screen_check <marker>... : 0 when one marker is on screen, 3 when none is, 4 when the screen
# could not be read. The three are kept apart because they mean different things: 3 is a finding
# about the app, 4 is a fault in the rig, and only 0 is evidence.
screen_check() {
  local marker rc=3
  for marker in "$@"; do
    [ -n "$marker" ] || continue
    has_text_exact "$marker" > /dev/null 2>&1
    case $? in
      0) return 0 ;;
      4) rc=4 ;;
      *) : ;;
    esac
  done
  return "$rc"
}

# shot_ok <name> : lib.sh's shot, then proof that a real PNG came back. shot swallows its own
# failure, so "the file exists" is not the check; the file's first four bytes are.
shot_ok() {
  local name="$1" out="$ARTIFACTS/$name.png" sig
  rm -f "$out"
  shot "$name"
  [ -s "$out" ] || { rm -f "$out"; return 1; }
  sig=$(head -c 4 "$out" | od -An -tx1 | tr -d ' \n')
  [ "$sig" = "89504e47" ] || { rm -f "$out"; return 1; }
}

# shot_verified <name> <marker>... : photograph, and name the file for a screen only when a marker
# proves it is that screen. No marker, no screen name: the picture is kept as unverified-<name>.png
# with a BLOCKED record, so it cannot later be offered as evidence for the row. A screen that could
# not be read at all is BLOCKED with that reason instead, which is a different sentence.
shot_verified() {
  local name="$1"; shift
  screen_check "$@"
  local rc=$?
  if [ "$rc" -eq 0 ]; then
    if shot_ok "$name"; then
      record "shot-$name" PASS "the screen carries one of: $*"
      echo "  shot: $name.png (proved by its own markers)"
    else
      record "shot-$name" BLOCKED "the screen carried a marker for this screen but the screenshot \
did not come back as a picture, so there is nothing to offer"
      echo "  shot: FAILED to capture $name.png"
    fi
    return 0
  fi
  if [ "$rc" -eq 4 ]; then
    shot_ok "unverified-$name" || true
    record "shot-$name" BLOCKED "the screen could not be read at all (ui has-text exited 4), so \
neither the screen nor its absence is claimed. Picture kept as unverified-$name.png"
    echo "  shot: unverified-$name.png (the screen could not be read)"
    return 0
  fi
  shot_ok "unverified-$name" || true
  record "shot-$name" BLOCKED "none of the markers for this screen was on it, so the picture is \
unverified-$name.png and carries no screen name. Markers tried: $*"
  echo "  shot: unverified-$name.png (no marker matched)"
}

# record_new_texts <step> <label> <before dump> <after dump> <why> : what appeared on screen when
# something changed, recorded as the app's own words. Used where the app's wording has never been
# read: the step records the texts and a person reads the wording, instead of matching a string
# this file would have had to invent.
record_new_texts() {
  local step="$1" label="$2" before="$3" after="$4" why="$5"
  local fresh
  fresh=$(new_texts "$before" "$after" 2>/dev/null | tr '\n' '|' | cut -c1-400)
  if [ -z "$fresh" ]; then
    record "$step-$label" BLOCKED "the screen did not change when $why, so there is no new wording \
to read and this is not a pass"
  else
    record "$step-$label" PASS "after $why the screen added: $fresh"
  fi
}
