#!/usr/bin/env bash
# Offline control for the reach's scroll anchor. No emulator, no dispatch.
#
# What it proves: on a pair of dumps taken one 128 px drag apart on the real print setup screen, the
# anchor reports exactly the distance the content moved, and a page that did not move reads "still".
# The pair is a real dump pair from that screen (fixtures/reach-anchor-*.txt), written in the same
# selectors format ui.py writes, one drag apart.
#
# Why the rule changed: Flutter clamps a semantics node's rect to the visible clip, so a card taller
# than the viewport reports a rect pinned to the screen edge. Its top does not move when the content
# does, and its height changes between two offsets. Run 49140686117 read +0 px on every pair for that
# reason - every candidate it had was a clamped card, the fixed header or the summary strip. An
# anchor is now a labelled node that kept its own height across the two dumps.
set -uo pipefail
cd "$(dirname "$0")"
# shellcheck source=steps/_common.sh
source steps/_common.sh 2>/dev/null

before=fixtures/reach-anchor-before.txt
after=fixtures/reach-anchor-after.txt
fails=0

check() { # check <label> <expected-prefix> <actual>
  case "$3" in
    "$2"*) printf 'PASS %s: %s\n' "$1" "$3" ;;
    *)     printf 'FAIL %s: expected "%s", got "%s"\n' "$1" "$2" "$3"; fails=$((fails + 1)) ;;
  esac
}

moved=$(_scroll_anchor_shift "$before" "$after" 0)
check "one 128 px drag reads as 128 px of movement" "-128 px" "$moved"

still=$(_scroll_anchor_shift "$before" "$before" 0)
check "a page that did not move reads as still" "+0 px" "$still"

# A clamped card is not an anchor: hand it the two dumps reversed and the sign has to flip, which a
# fixed or clamped node could not do.
back=$(_scroll_anchor_shift "$after" "$before" 0)
check "the same pair the other way reads as the opposite movement" "+128 px" "$back"

if [ "$fails" -eq 0 ]; then
  printf 'all reach-anchor controls passed\n'
  exit 0
fi
printf '%d reach-anchor control(s) failed\n' "$fails"
exit 1
