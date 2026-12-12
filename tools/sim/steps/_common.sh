#!/usr/bin/env bash
# Shared preflight and flow helpers for the seven scenario steps.
# Sourced by a step file AFTER lib.sh, so record/shot/adb/ui/tap_text/has_text/
# wait_text and ARTIFACTS, PACKAGE, SIM_HOST, SIM_PORT, IPPS_PORT are in scope.
# Never executed on its own.
#
# Two rules shape everything here.
#
# 1. Selectors are text only. Flutter widget keys are not in the Android
#    accessibility tree on this build and the app sets no Semantics(identifier:),
#    so a key is not a handle (ui-selectors.txt, "what the app does not expose").
#    The app ships Arabic by default (tolba_bridge.dart:114 languageCode 'ar'),
#    so every helper tries the Arabic string and then the English one.
#
# 2. A step that cannot run fails, loudly, with the screen it was looking at.
#    There is no skip, no `|| true` around an assertion, and no exit 0 for a step
#    that never happened. `blocked` from lib.sh is not used: BLOCKED reads as "the
#    app was not tested", and a scenario whose steps exist has to produce a
#    verdict about the app, not about the harness.

WAIT="${WAIT:-25}"
# The name the debug seed broadcast creates (SeedPrinterReceiver). It is data the harness hands the
# app, like the PDF it pushes, not a string the app ships - so it lives here once and the claim
# checker skips it, exactly as it skips the pushed fixture names. job.sh passes it to the seed and
# goto_setup taps the card it produced.
SEED_PRINTER_NAME="RunnerPrinter"
PACKAGE="${PACKAGE:-com.mtolba.printerhubpro}"
FRONTEND="${PACKAGE}/.FlutterFrontendActivity"
PDF_REMOTE="/sdcard/Download/tolba-sim.pdf"

# Strings that are only ever true of a terminal job state, kept short on purpose
# because ui.py matches a substring, case-insensitively.
_l10n_assign_prefix JOB_COMPLETED_AR ar liveStatusCompleted 2
_l10n_assign JOB_COMPLETED_EN en liveStatusCompleted
_l10n_assign JOB_FAILED_AR ar liveStatusFailed
_l10n_assign JOB_FAILED_EN en liveStatusFailed
_l10n_assign_prefix JOB_UNREACHABLE_AR ar liveErrUnreachable 3
_l10n_assign_prefix JOB_UNREACHABLE_EN en liveErrUnreachable 5
_l10n_assign_prefix JOB_TIMEOUT_AR ar liveErrTimeout 3
_l10n_assign_prefix JOB_TIMEOUT_EN en liveErrTimeout 3
_l10n_assign_prefix JOB_PAPEROUT_AR ar liveErrPaperOut 3
_l10n_assign_prefix JOB_PAPEROUT_EN en liveErrPaperOut 5
_l10n_assign JOB_CONFIRMED_AR ar liveSourceConfirmed
_l10n_assign JOB_CONFIRMED_EN en liveSourceConfirmed
_l10n_assign JOB_ESTIMATED_AR ar liveSourceEstimated
_l10n_assign JOB_ESTIMATED_EN en liveSourceEstimated
# The Settings row that opens the network scan card (app_en.arb settingsLanDiscovery).
_l10n_assign LAN_DISCOVERY_AR ar settingsLanDiscovery
_l10n_assign LAN_DISCOVERY_EN en settingsLanDiscovery
# A node shorter than this is a sliver of a control, not a control: run 64 measured the Discovery
# row at bounds=[24,554][296,560] on a 320x640 screen - six pixels of header under the tab bar.
TAPPABLE_MIN_HEIGHT="${TAPPABLE_MIN_HEIGHT:-32}"

# A concrete paper size is anything a device could have named. Used to prove an
# absence: if one of these is on the setup screen when the printer reported no
# media, the app invented it.
CONCRETE_PAPER_RE='(^|[^A-Za-z0-9])(A3|A4|A5|A6|B4|B5|Letter|Legal|Executive|Ledger|Tabloid)([^A-Za-z0-9]|$)'

tap_exact() {
  # tap_exact <text>: the node whose text IS this string. Needed wherever one label
  # contains another: the dashboard says both "اكتشف الطابعات" (discover) and
  # "الطابعات" (the printers section), and ui.py matches a substring, so a plain
  # tap on "الطابعات" can open discovery instead.
  _tap_reporting "$1" --exact
}

tap_any() {
  # tap_any <text>: waits for the label to exist - as text or as a content description - then taps it.
  # Nothing here looks once. A screen that has not laid out yet is not a screen without the control,
  # and five runs tonight failed on that confusion. The wait is bounded and the bound is named in the
  # failure the caller writes.
  #
  # One dump per poll, not three. This primitive used to read the tree three times per attempt (exact
  # text, text, description) and ten attempts per failed wait, and run 64's logcat says that is where
  # fourteen of its thirty minutes went. A screen is one dump; the decision is made from that dump.
  local label="$1" i dump="${ARTIFACTS:-$PWD}/ui-tapany.selectors.txt"
  for i in $(seq 1 "${TAP_WAIT_SECONDS:-10}"); do
    if _selectors_snapshot "$dump"; then
      tap_in_dump "$dump" "$label" && return 0
      # Being in the tree is not being on the screen. Run 64 found the Settings Discovery row in the
      # tree at six pixels tall, clipped by the tab bar: every tap landed on the tab bar, and the step
      # went on to call the card collapsed. When the label is there and nothing takes the tap, move
      # the page and try again.
      if desc_present_but_untappable "$label"; then
        _page_swipe
      fi
    fi
    sleep 1
  done
  return 1
}

tap_in_dump() {
  # tap_in_dump <selectors-file> <label>...: tap the node a dump already shows, without reading the
  # tree again. The label may sit in a text or in a content description, which is why both are read
  # from the same line. A node that is clickable and at least TAPPABLE_MIN_HEIGHT tall wins; failing
  # that, a tall enough label inside a clickable ancestor is tapped at the ancestor's centre - the
  # same walk-up ui.py does - and a sliver is never tapped, because a six-pixel row under the tab bar
  # means the tap lands on the tab bar (run 64).
  local dump="$1"; shift
  python3 - "$dump" "$@" <<'PY'
import os, re, subprocess, sys
path, wants = sys.argv[1], sys.argv[2:]
line_re = re.compile(
    r"text=(?:'((?:[^'\\]|\\.)*)'|\"((?:[^\"\\]|\\.)*)\")\s+"
    r"desc=(?:'((?:[^'\\]|\\.)*)'|\"((?:[^\"\\]|\\.)*)\")\s+"
    r"id=(?:'((?:[^'\\]|\\.)*)'|\"((?:[^\"\\]|\\.)*)\")\s+"
    r"clickable=(True|False)\s+bounds=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")
nodes = []
for raw in open(path, encoding='utf-8', errors='replace'):
    m = line_re.search(raw)
    if not m:
        continue
    text = m.group(1) or m.group(2) or ''
    desc = m.group(3) or m.group(4) or ''
    nodes.append((text, desc, m.group(7) == 'True',
                  int(m.group(8)), int(m.group(9)), int(m.group(10)), int(m.group(11))))
if not nodes:
    sys.exit(1)
min_h = int(os.environ.get('TAPPABLE_MIN_HEIGHT', '24'))
def tall(n):
    return (n[6] - n[4]) >= min_h and (n[5] - n[3]) >= 1
def matches(n):
    return any(w in n[0] or w in n[1] for w in wants)
def matches_exact(n):
    # A field label is a whole node in Flutter, but the screen's subtitle is a whole sentence that
    # contains the same words: "Enter an IP or hostname, protocol and port". Run 68 typed the host
    # into "IP or hostname", the substring match found the subtitle first, the tap landed on the
    # line above the first field, nothing was focused, and the typing went nowhere - the row that
    # reported it was true ("not on screen") and the cause was this matcher. So an exact label is
    # tried before any substring, and the substring round only runs when no exact label exists.
    return any(n[0].strip() == w or n[1].strip() == w for w in wants)
def tap(n, why=''):
    x, y = (n[3] + n[5]) // 2, (n[4] + n[6]) // 2
    rc = subprocess.run([os.environ.get('ADB', 'adb'), 'shell', 'input', 'tap', str(x), str(y)]).returncode
    if rc == 0:
        print("tapped %r at %d,%d%s" % ((n[1] or n[0]).split(chr(10))[0], x, y, why))
    return 0 if rc == 0 else 1
def tap_own_box(n):
    # The label of a form field is its own semantics node in Flutter, sitting in the same box as the
    # EditText, and nothing clickable holds it - so the walk-up below finds no holder and the field is
    # never focused. Run 67 typed the host into the Protocol control and the port into Notes because
    # of it. The box is at least TAPPABLE_MIN_HEIGHT tall, so the tap lands on the field; it is placed
    # low in the box, where the input line and its hint are, not on the floating label above it.
    x, y = (n[3] + n[5]) // 2, n[6] - 4
    rc = subprocess.run([os.environ.get('ADB', 'adb'), 'shell', 'input', 'tap', str(x), str(y)]).returncode
    if rc == 0:
        print("tapped %r at %d,%d (its own box: no clickable node holds it)"
              % ((n[1] or n[0]).split(chr(10))[0], x, y))
    return 0 if rc == 0 else 1
for matcher in (matches_exact, matches):
    for n in nodes:
        if n[2] and tall(n) and matcher(n):
            sys.exit(tap(n))
    for n in nodes:
        if tall(n) and matcher(n):
            cx, cy = (n[3] + n[5]) // 2, (n[4] + n[6]) // 2
            holders = [h for h in nodes
                       if h[2] and tall(h) and h[3] <= cx <= h[5] and h[4] <= cy <= h[6]]
            if holders:
                sys.exit(tap(min(holders, key=lambda h: (h[5] - h[3]) * (h[6] - h[4]))))
    for n in nodes:
        if tall(n) and matcher(n):
            sys.exit(tap_own_box(n))
sys.exit(1)
PY
}

_page_swipe() {
  # _page_swipe: one swipe inside the page, never starting from the tab bar. Run 47 swiped from 88%
  # of the height, which on the 320x640 profile is the tab bar, and the page never moved.
  #
  # Never while the keyboard is up. Run 70's seed left the Protocol field focused with the keyboard
  # open, the label it was looking for was on screen but untappable, this function swiped to look for
  # it, and every swipe crossed the keyboard and gesture-typed a word into the field - it ended up
  # holding "by by by by by by by by by by". A scroll is not a gesture on the keyboard.
  hide_keyboard
  local w h x y_from y_to
  read -r w h <<< "$(screen_size)"
  [ -n "${w:-}" ] && [ -n "${h:-}" ] || return 1
  x=$((w / 2))
  y_from=$((h * 72 / 100))
  y_to=$((h * 22 / 100))
  adb shell input swipe "$x" "$y_from" "$x" "$y_to" 300 > /dev/null 2>&1 || true
}

_scroll_back() {
  # _scroll_back: one swipe DOWN inside the page, to bring what is above the fold back into view.
  local w h
  read -r w h <<< "$(screen_size)"
  [ -n "${w:-}" ] && [ -n "${h:-}" ] || return 1
  adb shell input swipe "$((w / 2))" "$((h * 30 / 100))" "$((w / 2))" "$((h * 70 / 100))" 300 \
    > /dev/null 2>&1 || true
}

scroll_to_top() {
  # scroll_to_top: back to the top of a scrolling form before looking for a field. The keyboard goes
  # first - a swipe across it types into the focused field (run 70) - and the list clamps at its end,
  # so three swipes cannot overshoot.
  hide_keyboard
  local i
  for i in 1 2 3; do
    _scroll_back
  done
}

_drag_until_moved() {
  # _drag_until_moved <x> <y_from> <y_to>: one drag upward, and make sure the screen changed.
  #
  # Two things eat this gesture on this app's screens, and both cost a cycle before they were named.
  # A 300ms input swipe arrives as a flick the list never turns into a scroll: on the setup screen
  # eight of them moved the list not at all (gate run 48196752872 - the dump after eight looks was
  # still the top of the screen and Confirm printing was never reached), while the same gesture at
  # 900ms is what took the preview's forward control in run 48188171842. And a drag that starts on a
  # widget owning the gesture never reaches the list at all. So the drag is slow, and a drag that
  # changed nothing is followed by a raw down/move/up with no fling at all.
  local x="$1" y_from="$2" y_to="$3" i
  local dump="$ARTIFACTS/ui-drag.selectors.txt" before after
  _selectors_snapshot "$dump" || true
  before=$(_tree_stamp "$dump")
  adb shell input swipe "$x" "$y_from" "$x" "$y_to" 900 > /dev/null 2>&1 || true
  sleep 1
  _selectors_snapshot "$dump" || true
  after=$(_tree_stamp "$dump")
  [ "$after" = "$before" ] || return 0
  adb shell input motionevent DOWN "$x" "$y_from" > /dev/null 2>&1 || true
  for i in 1 2 3 4 5; do
    adb shell input motionevent MOVE "$x" "$((y_from - (y_from - y_to) * i / 5))" > /dev/null 2>&1 || true
    sleep 0.15
  done
  adb shell input motionevent UP "$x" "$y_to" > /dev/null 2>&1 || true
  sleep 1
  _selectors_snapshot "$dump" || true
  after=$(_tree_stamp "$dump")
  [ "$after" = "$before" ] || return 0
  return 1
}

_drag_start_y() {
  # _drag_start_y <dump> <fallback>: a y inside the scrolling content that no interactive row owns.
  #
  # Run 48202548127 is why. On the print settings screen the drag started at 55% of the height, which
  # is inside the paper-source dropdown row, and eight drags left the accessibility tree
  # byte-identical - while the same harness, in the same run two minutes earlier, moved the preview
  # list from a start point chosen from the dump to be off the page viewer. A row that owns a gesture
  # eats the drag, so the start comes from the dump: the middle of the widest gap between clickable
  # rows, inside the content area and above the tab bar.
  python3 - "$1" "${2:-0}" <<'PY'
import re, sys
path, fallback = sys.argv[1], int(sys.argv[2] or 0)
rows = []
top = bottom = None
for line in open(path, encoding='utf-8', errors='replace'):
    if line.startswith('#'):
        continue
    m = re.search(r"clickable=(True|False) bounds=\[(\d+),(\d+)\]\[(\d+),(\d+)\]", line)
    if not m:
        continue
    clickable = m.group(1) == 'True'
    y1, y2 = int(m.group(3)), int(m.group(5))
    if not clickable and (y2 - y1) > 600:
        top, bottom = (y1, y2) if top is None else (min(top, y1), max(bottom, y2))
    elif clickable:
        rows.append((y1, y2))
if top is None or bottom is None:
    print(fallback)
    raise SystemExit(0)
lo, hi = top, bottom - (bottom - top) // 8
rows = sorted((max(a, lo), min(b, hi)) for a, b in rows if b > lo and a < hi)
merged = []
for a, b in rows:
    if merged and a <= merged[-1][1]:
        merged[-1] = (merged[-1][0], max(merged[-1][1], b))
    else:
        merged.append((a, b))
best = (0, None)
edge = lo
for a, b in merged:
    if a - edge > best[0]:
        best = (a - edge, (edge + a) // 2)
    edge = max(edge, b)
if hi - edge > best[0]:
    best = (hi - edge, (edge + hi) // 2)
print(best[1] if best[1] is not None else fallback)
PY
}

_scroll_content() {
  # _scroll_content [start-percent]: one swipe up inside the page's content area, started where no
  # interactive row can claim the gesture. The percent is only the fallback start for when the dump
  # cannot name a gap - never the start when one exists, because a fixed fraction lands on a row as
  # often as on a gap (run 48202548127: eight drags from 55% left the tree byte-identical).
  local pct="${1:-55}" w h dump y_from
  read -r w h <<< "$(screen_size)"
  [ -n "${w:-}" ] && [ -n "${h:-}" ] || return 1
  dump="${ARTIFACTS:-$PWD}/ui-scrolltap.selectors.txt"
  _selectors_snapshot "$dump" || true
  y_from=$(_drag_start_y "$dump" "$((h * pct / 100))")
  case "$y_from" in ''|*[!0-9]*) y_from=$((h * pct / 100)) ;; esac
  local y_to=$((y_from - h * 30 / 100))
  [ "$y_to" -ge 0 ] || y_to=0
  # A slow drag, and it has to change the screen: see _drag_until_moved for the two runs that cost.
  DRAG_HOW="drag ${y_from}->${y_to} on ${w}x${h}"
  _drag_until_moved "$((w / 2))" "$y_from" "$y_to"
}

_scroll_content_back() {
  # _scroll_content_back [start-percent]: one swipe the other way, toward the start of the list.
  #
  # The app moves the page itself. manual_add_printer_screen.dart calls Scrollable.ensureVisible on
  # the probe verdict card (alignment 0.1) the moment the probe answers, and the card is drawn below
  # the form's buttons - so the app scrolls the Save printer button off the TOP edge. printer-sim 104
  # then asked for Save printer and scrolled to the end of the list eight times, which walks further
  # away from a control that is above the fold, and reported it as absent. A search that only moves
  # one way can never reach a control the app scrolled past, and that is the rig's fault, not the
  # app's: a person would scroll up.
  #
  # Same rules as _scroll_content otherwise: the start comes from a gap in the dump rather than a
  # fixed fraction, the drag is slow, and a drag that changes nothing is followed by a raw motionevent.
  local pct="${1:-45}" w h dump y_from y_to
  read -r w h <<< "$(screen_size)"
  [ -n "${w:-}" ] && [ -n "${h:-}" ] || return 1
  dump="${ARTIFACTS:-$PWD}/ui-scrolltap.selectors.txt"
  _selectors_snapshot "$dump" || true
  y_from=$(_drag_start_y "$dump" "$((h * pct / 100))")
  case "$y_from" in ''|*[!0-9]*) y_from=$((h * pct / 100)) ;; esac
  y_to=$((y_from + h * 30 / 100))
  [ "$y_to" -le "$((h - 1))" ] || y_to=$((h - 1))
  DRAG_HOW="drag ${y_from}->${y_to} on ${w}x${h} (toward the start)"
  _drag_until_moved "$((w / 2))" "$y_from" "$y_to"
}

tap_scrolling() {
  # tap_scrolling <label>...: tap a control that may be below the fold.
  #
  # Preview and setup both put their forward control in the last row of a ListView - the
  # previewChoosePrinter row in preview_screen.dart and the setupConfirmPrint row in
  # print_setup_screen.dart - so on a 320x640 display both are several hundred pixels below the fold
  # and a step that only looks finds nothing. Look, and if the label is not on the screen, swipe the
  # page and look again: one dump per look, and the list clamps at its end, so swiping past the
  # control cannot lose it.
  #
  # Both directions, because the app scrolls too. Run 104 is the case: the probe answered, the app
  # called Scrollable.ensureVisible on the verdict card below the buttons, and Save printer left the
  # top of the screen. Eight drags toward the end could not reach it, and the step reported a button
  # the app draws perfectly well as missing. So the search goes to the end first, and then back past
  # where it started, looking after every drag.
  local dump="${ARTIFACTS:-$PWD}/ui-scrolltap.selectors.txt" i back
  for i in $(seq 1 "${SCROLL_LOOKS:-8}"); do
    if _selectors_snapshot "$dump"; then
      tap_in_dump "$dump" "$@" && return 0
    fi
    _scroll_content
    sleep 1
  done
  if _selectors_snapshot "$dump"; then
    tap_in_dump "$dump" "$@" && return 0
  fi
  back=$(( ${SCROLL_LOOKS:-8} * 2 + 2 ))
  for i in $(seq 1 "$back"); do
    _scroll_content_back
    sleep 1
    if _selectors_snapshot "$dump"; then
      tap_in_dump "$dump" "$@" && return 0
    fi
  done
  return 1
}

tap_label_scrolling() {
  # tap_label_scrolling <step> <ar> <en> <what it is>: waits for the control, scrolling the page when
  # it is below the fold, then taps it.
  local step="$1" ar="$2" en="$3" what="$4" looks="${SCROLL_LOOKS:-8}"
  if [ -n "$en" ]; then
    if tap_scrolling "$ar" "$en"; then pass "$step" "tapped $what"; return 0; fi
  else
    if tap_scrolling "$ar"; then pass "$step" "tapped $what"; return 0; fi
  fi
  fail "$step" "could not tap $what in ${looks} looks with a swipe between them: neither \"$ar\" nor \
\"$en\" is on screen, as text or as a content description; last scroll attempt: ${DRAG_HOW:-none}"
}

_selectors_snapshot() {
  # _selectors_snapshot <file>: a fresh selector list for the screen as it is now. The selector dump
  # carries text, content description, clickable and bounds together, which is what "on screen and
  # tappable" needs; has_text answers only the first of those.
  ui dump --selectors "$1" > /dev/null 2>&1 || return 1
  [ -s "$1" ]
}

desc_present_but_untappable() {
  # desc_present_but_untappable <substring>: 0 when the description is in the tree and no matching
  # node takes a tap. That is the case a scroll fixes and a wait never will.
  local dump="${ARTIFACTS:-$PWD}/ui-inview.selectors.txt" rows
  _selectors_snapshot "$dump" || return 1
  rows="$(grep -F "$1" "$dump" 2>/dev/null | grep -F 'desc=' || true)"
  [ -n "$rows" ] || return 1
  if printf '%s\n' "$rows" | grep -q 'clickable=True'; then
    return 1
  fi
  return 0
}

desc_tappable_in_view() {
  # desc_tappable_in_view <substring> [min-height]: 0 when a node carrying this description is
  # clickable and at least min-height pixels tall. Height is the honest test for "really on screen":
  # a row clipped to a sliver is in the tree, is not tappable, and looks present to every text test.
  local dump="${ARTIFACTS:-$PWD}/ui-inview.selectors.txt"
  _selectors_snapshot "$dump" || return 1
  python3 - "$dump" "$1" "${2:-$TAPPABLE_MIN_HEIGHT}" <<'PY'
import re, sys
path, want, minh = sys.argv[1], sys.argv[2], int(sys.argv[3])
for line in open(path, encoding='utf-8', errors='replace'):
    if 'desc=' not in line or want not in line or 'clickable=True' not in line:
        continue
    m = re.search(r'bounds=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]', line)
    if not m:
        continue
    top, bottom = int(m.group(2)), int(m.group(4))
    if bottom - top >= minh:
        sys.exit(0)
sys.exit(1)
PY
}

scroll_to_desc() {
  # scroll_to_desc <desc>...: swipe the page until one of these descriptions is a tappable node at
  # least TAPPABLE_MIN_HEIGHT tall, and say so. Returns 1 after eight swipes that never got there,
  # leaving the last dump behind for the failure row.
  local i cand
  for i in 1 2 3 4 5 6 7 8; do
    for cand in "$@"; do
      desc_tappable_in_view "$cand" && return 0
    done
    _page_swipe
    sleep 1
  done
  for cand in "$@"; do
    desc_tappable_in_view "$cand" && return 0
  done
  return 1
}

_tap_reporting() {
  # ui.py refuses a tap on a node nothing clickable takes (exit 5) instead of tapping a sentence.
  # That message has to reach the step log at the moment it happens: run 44 tapped a subtitle that
  # happened to contain the words "IP or hostname" and the scenario spent twenty minutes finding out.
  local err rc
  err="$(ui tap-text "$1" ${2:-} 2>&1 >/dev/null)"; rc=$?
  if [ "$rc" -ne 0 ]; then
    case "$err" in
      *"cannot be tapped"*) echo "  ui: $(echo "$err" | tr '\n' ' ')" >&2 ;;
    esac
  fi
  return "$rc"
}

fail() {
  # fail <step> <message>: screenshot, dump, record FAIL, stop.
  local step="$1" message="$2"
  shot "failed-$step" || true
  ui dump --save "$ARTIFACTS/ui-$step.xml" --selectors "$ARTIFACTS/ui-$step.selectors.txt" \
      > "$ARTIFACTS/screen-$step.txt" 2>&1 || true
  # The row itself carries what was on screen. Main's rule, after five harness defects in one night:
  # the next report answers "app or driver" in one look instead of costing another forty-minute run.
  local nodes
  nodes=$(sed -n '2,26p' "$ARTIFACTS/ui-$step.selectors.txt" 2>/dev/null | tr '\n' ' ')
  record "$step" FAIL "$message -- nodes on screen: ${nodes:-unavailable}"
  echo "FAIL [$step]: $message" >&2
  echo "  screen: $ARTIFACTS/screen-$step.txt" >&2
  echo "  selectors on screen: $ARTIFACTS/ui-$step.selectors.txt" >&2
  exit 1
}

pass() { record "$1" PASS "${2:-}"; }

disable_soft_keyboard() {
  # The AVD has a hardware keyboard, so this setting keeps the soft IME from appearing at all: the
  # text still reaches the focused field, and nothing ever covers the fields below it.
  #
  # This exists because dismissing a keyboard costs the whole scenario here. Run 72 lost the add form
  # to BACK, which is a navigation on that route. Run 73 tried ESC instead, and the dump taken at the
  # Port field shows nexuslauncher's app drawer: ESC left the app as well. Neither key is a dismissal
  # in this app, so the keyboard is not dismissed - it is never shown.
  adb shell settings put secure show_ime_with_hard_keyboard 0 > /dev/null 2>&1 || true
}

preflight() {
  # The tree has to be readable at all, or every selector below is a guess.
  #
  # Run 103 failed here with uiautomator's own "ERROR: null root node returned by
  # UiTestAutomationBridge" and the message below told the reader that no accessibility service
  # was enabled on the image. That was a claim nothing had measured: ui.py never got as far as
  # counting nodes, and the image was already the google_apis one the message recommended. Two
  # different faults were being reported as one, with a remedy that was already in place.
  #
  # They are now kept apart, and a read that fails is retried before it is called a fault, because
  # uiautomator cannot get a window root while the window is still coming up and the preflight
  # runs moments after `am start`.
  local attempt rc=0
  for attempt in $(seq 1 "${TREE_ATTEMPTS:-20}"); do
    ui semantics > "$ARTIFACTS/semantics.txt" 2>&1
    rc=$?
    [ "$rc" -eq 0 ] && break
    # The service test only means anything once a tree has been read, so a read failure is
    # retried rather than diagnosed. One second between attempts: the window attach is what
    # this waits for, and it either happens quickly or not at all.
    sleep "${TREE_RETRY_SLEEP:-1}"
  done
  if [ "$rc" -ne 0 ]; then
    _preflight_tree_evidence
    if grep -q "null root node" "$ARTIFACTS/semantics.txt" 2>/dev/null; then
      fail preflight "uiautomator could not read a window root after $attempt attempt(s): \
\"$(head -1 "$ARTIFACTS/semantics.txt")\" - the accessibility service question was never \
reached, so this is a window that was not there, not a semantics gap. Evidence collected: \
ui-preflight-focus.txt, ui-preflight-a11y.txt, ui-preflight-window.txt"
    fi
    if grep -q "semantics off" "$ARTIFACTS/semantics.txt" 2>/dev/null; then
      fail preflight "the tree was read and carries no usable nodes: semantics is off, so the \
image has no accessibility service running and every selector below would miss. Evidence: \
ui-preflight-a11y.txt lists the enabled services. This is the case the google_apis remedy is for."
    fi
    fail preflight "the accessibility tree could not be read after $attempt attempt(s): \
\"$(head -1 "$ARTIFACTS/semantics.txt")\" - neither a window fault nor the semantics-off case \
could be established, so the evidence is in ui-preflight-*.txt rather than in this sentence"
  fi
  local pid
  pid=$(adb shell pidof "$PACKAGE" 2>/dev/null | tr -d '\r\n')
  if [ -z "$pid" ]; then
    fail preflight "the app is not running: pidof $PACKAGE returned nothing"
  fi
  disable_soft_keyboard
  pass preflight "semantics tree readable, $PACKAGE pid $pid"
  dismiss_onboarding
}

_preflight_tree_evidence() {
  # What the device was actually showing and doing when the read failed. Written next to the
  # dump so the next person argues from these files instead of from the preflight's guess.
  local out="${ARTIFACTS:-$PWD}"
  { adb shell dumpsys window 2>/dev/null | grep -E "mCurrentFocus|mFocusedApp" || true; } \
    > "$out/ui-preflight-focus.txt" 2>&1
  { adb shell settings get secure enabled_accessibility_services 2>/dev/null || true
    adb shell settings get secure accessibility_enabled 2>/dev/null || true
    adb shell dumpsys accessibility 2>/dev/null | head -30 || true; } \
    > "$out/ui-preflight-a11y.txt" 2>&1
  { adb shell dumpsys window windows 2>/dev/null | grep -E "Window\{|isOnScreen|mHasSurface" \
      | head -40 || true; } > "$out/ui-preflight-window.txt" 2>&1
}

dismiss_onboarding() {
  # First run shows onboarding between the launcher and every screen below.
  #
  # Skip first, then Next. Run 40 measured why the order matters: the loop used to try Next
  # before Skip, so it spent every one of its six taps paging forward and ended on the first
  # onboarding screen it started on - and the step after it then matched "Printers" as a
  # substring of that screen's "Discover printers" heading and recorded a PASS on a screen the
  # app had never left. Skip is one tap and Next is one page per tap, so Skip goes first, and
  # the loop now ends by checking that onboarding is gone instead of assuming it.
  local i
  for i in 1 2 3 4 5 6 7 8; do
    if has_text "تخطي" > /dev/null 2>&1; then tap_any "تخطي"; sleep 1; continue; fi
    if has_text "Skip" > /dev/null 2>&1; then tap_any "Skip"; sleep 1; continue; fi
    # The last page's only control is the finish button (onbFinish), and it is neither Skip nor
    # Next. Without this the loop reached the last page, found none of its four markers, and
    # returned 0 as if onboarding were gone.
    if has_text "لنبدأ الآن" > /dev/null 2>&1; then tap_any "لنبدأ الآن"; sleep 1; continue; fi
    if has_text "Let's start" > /dev/null 2>&1; then tap_any "Let's start"; sleep 1; continue; fi
    if has_text "التالي" > /dev/null 2>&1; then tap_any "التالي"; sleep 1; continue; fi
    if has_text "Next" > /dev/null 2>&1; then tap_any "Next"; sleep 1; continue; fi
    break
  done
  # "No onboarding control left" is not the same as "the app is where the steps start". The old
  # code returned 0 on the first screen that had none of its markers, so a run that stopped on an
  # unfamiliar screen carried on and every step after it measured the wrong screen - which is how
  # a step reported "could not tap Test connection" when the app was still on its welcome pages.
  # So the only accepted state is a screen that proves it is the home surface.
  if _on_home_surface; then return 0; fi
  if has_text "تخطي" > /dev/null 2>&1 || has_text "Skip" > /dev/null 2>&1 ||
     has_text "التالي" > /dev/null 2>&1 || has_text "Next" > /dev/null 2>&1 ||
     has_text "لنبدأ الآن" > /dev/null 2>&1 || has_text "Let's start" > /dev/null 2>&1; then
    fail preflight "onboarding is still on screen after eight taps; the steps below start from a \
screen the app has not reached, so nothing after this would be measuring the app"
  fi
  dump_screen "preflight-unreached" > /dev/null 2>&1 || true
  fail preflight "the app is neither on its onboarding nor on its home surface: no onboarding \
control and none of Home/Printers/Jobs/Files/Settings is on screen. The selector dump is \
ui-preflight-unreached.selectors.txt. Nothing below this point would be measuring the app"
}

_on_home_surface() {
  # The app's own words for the surfaces behind onboarding, from the arb: navHome, navPrinters,
  # navJobs, navFiles, navSettings, and the empty-state titles the first run shows. Any one of
  # them is proof that onboarding is behind us; their absence is not proof that it is not.
  # Substring, not exact, and that distinction is the whole check. The Flutter frontend publishes
  # this screen through content DESCRIPTIONS, and the nav bar's are "Home\nTab 1 of 6" - an exact
  # match for "Home" finds nothing on the app's own home screen. Run 101 proved it: preflight failed
  # with "neither on its onboarding nor on its home surface" while the dump showed the six-tab bar,
  # the discovery panel and the empty state. ui.py matches text then desc, case-insensitively.
  local marker
  for marker in "$L10N_navHome_ar" "$L10N_navHome_en" \
                "$L10N_navPrinters_ar" "$L10N_navPrinters_en" \
                "$L10N_navJobs_ar" "$L10N_navJobs_en" \
                "$L10N_navFiles_ar" "$L10N_navFiles_en" \
                "$L10N_navSettings_ar" "$L10N_navSettings_en" \
                "Tab 1 of 6" "Tab 2 of 6" \
                "$L10N_dashEmptyPrintersTitle_ar" "$L10N_dashEmptyPrintersTitle_en" \
                "$L10N_savedTitle_ar" "$L10N_savedTitle_en"; do
    if has_text "$marker" > /dev/null 2>&1; then return 0; fi
  done
  return 1
}

require_text() {
  # require_text <step> <ar> <en> <what it is>: waits, and looks at descriptions as well as text -
  # every control that failed tonight carried its label as a content description.
  local step="$1" ar="$2" en="$3" what="$4" i
  for i in $(seq 1 "${WAIT:-15}"); do
    ui dump --selectors "$ARTIFACTS/ui-require.txt" > /dev/null 2>&1 || true
    if grep -qF "$ar" "$ARTIFACTS/ui-require.txt" 2>/dev/null; then return 0; fi
    if [ -n "$en" ] && grep -qF "$en" "$ARTIFACTS/ui-require.txt" 2>/dev/null; then return 0; fi
    sleep 1
  done
  fail "$step" "expected $what and it never appeared within ${WAIT}s (looked for \"$ar\" and \"$en\", \
as text and as content description)"
}

tap_label() {
  # tap_label <step> <ar> <en> <what it is>: brings the control into view, then taps it.
  #
  # The scroll is the point. The Manual add form at 320x640 runs Friendly name, IP, Protocol,
  # Port and Notes before Test connection, so the button sits below the fold, and a step that
  # only looked reported "neither \"اختبار الاتصال\" nor \"Test connection\" is on screen" about a
  # control the app draws perfectly well. Two facts, one message, and the message was the
  # wrong one: a person reading it goes looking for a missing button.
  #
  # The wait comes first and keeps its old bound, so a screen that has not laid out yet still
  # gets its ten seconds. Only then does the page get scrolled, because a scroll on a screen
  # that is still rendering can move a control that was about to appear.
  local step="$1" ar="$2" en="$3" what="$4"
  if tap_any "$ar"; then pass "$step" "tapped $what"; return 0; fi
  if [ -n "$en" ] && tap_any "$en"; then pass "$step" "tapped $what"; return 0; fi
  if tap_scrolling "$ar" "$en"; then
    pass "$step" "tapped $what after scrolling it into view (it was below the fold)"
    return 0
  fi
  fail "$step" "could not bring $what into view: neither \"$ar\" nor \"$en\" was on screen as \
text or as a content description within ${TAP_WAIT_SECONDS:-10}s, and the page was then scrolled \
to its end ${SCROLL_LOOKS:-8} times and back toward its start as many again, looking after every \
drag. This is not the same as the control being absent: it is either inside a list this scroll \
cannot move, or the app does not draw it. \
The screen's own nodes are in ${ARTIFACTS:-$PWD}/ui-scrolltap.selectors.txt"
}

open_printers() {
  tap_label open-printers "الطابعات" "Printers" "the Printers section"
  sleep 1
  # A tap that matched a word on the wrong screen is not a tap that opened the section. Run 40 hit
  # exactly that: "Printers" matched the onboarding screen's "Discover printers" heading, the tap
  # did nothing, and the step recorded a PASS. Onboarding is the one screen that can say so, and it
  # has to be gone by now - preflight dismissed it and failed if it could not.
  if has_text "تخطي" > /dev/null 2>&1 || has_text "Skip" > /dev/null 2>&1; then
    fail open-printers "the app is still on onboarding after tapping the Printers section: the tap \
matched a word on the onboarding screen rather than a destination, so nothing below it started from \
the Printers screen"
  fi
}

open_manual_add() {
  # The Manual add destination is a secondary one: it is not drawn on the Printers screen at all.
  # app_destinations.dart puts it in group 'secondary', and app_shell.dart draws that group only in
  # the sheet the compact bar's "More" tab opens, under the l10n title sectionsSheetTitle ("All
  # sections"). Two runs were spent learning that shape, one defect each time:
  #
  #   run 41 looked for the row on the Printers screen and then behind a sheet called "Advanced
  #   sections" - a label nothing in the app draws, so it could never have matched;
  #   run 42 opened the sheet and still failed, because the sheet is a ListView that shows six of
  #   its fourteen rows on this screen: Manual add is the eleventh, one swipe below the fold.
  #
  # So: open the sheet, prove it opened, then scroll until the row is really on screen, and only
  # then tap it. A tap that matched a word somewhere else is what run 40 was.
  # Already on the screen: its own field label says so, and tapping again would only match the
  # back-bar title, which takes no tap.
  # One dump decides which screen this is, and one tap acts on it. This used to call tap_any three
  # times per swipe, and tap_any read the tree three times per attempt for ten attempts, so a screen
  # that did not have the row cost a minute before the swipe that would have found it. Main, 16:18:
  # one dump per screen reached is enough.
  local dump="${ARTIFACTS:-$PWD}/ui-manual-add.selectors.txt" i
  if _selectors_snapshot "$dump" \
     && { grep -qF "IP أو Hostname" "$dump" || grep -qF "IP or hostname" "$dump"; }; then
    return 0
  fi
  if tap_in_dump "$dump" "إضافة يدويًا" "Manual add"; then
    sleep 1; return 0
  fi
  if ! tap_in_dump "$dump" "المزيد" "More"; then
    fail open-manual-add "neither the More tab nor an All sections sheet could be opened, so the \
secondary destinations are unreachable from the screen the walk is on"
  fi
  sleep 1
  _selectors_snapshot "$dump" || true
  if ! grep -qF "كل الأقسام" "$dump" 2>/dev/null && ! grep -qF "All sections" "$dump" 2>/dev/null; then
    fail open-manual-add "tapped the More tab but the All sections sheet did not open, so Manual add \
has no row to tap"
  fi
  for i in 1 2 3 4 5 6 7 8; do
    if tap_in_dump "$dump" "إضافة يدويًا" "Manual add"; then
      sleep 1; return 0
    fi
    if ! swipe_up_in_sheet 1; then
      fail open-manual-add "the All sections sheet is open but the device did not report a screen \
size, so the list could not be scrolled to Manual add"
    fi
    # One dump after the swipe, because the screen changed. That is the whole cost of a swipe now.
    _selectors_snapshot "$dump" || true
  done
  fail open-manual-add "the All sections sheet opened and was scrolled eight times, and Manual add \
was never on screen: the row exists in the sheet's list, so either it sits below what the sheet can \
scroll to or its label changed"
}

hide_keyboard() {
  # No key is pressed here. Both keys that dismiss a keyboard are navigations in this app: BACK closed
  # the Manual add form in run 72, and ESC - the safer-looking of the two - left the app for the
  # launcher in run 73, where the dump at the Port field shows the launcher's app drawer instead of
  # the form. A wrong dismissal costs the whole scenario, so preflight stops the IME from appearing
  # instead (disable_soft_keyboard), and this helper only says what it sees.
  #
  # If a keyboard is up anyway, a field below it is something fill_field's downward search handles;
  # that is a viewport problem, and it stays a viewport problem rather than becoming a lost route.
  _ime_up() {
    adb shell dumpsys input_method 2>/dev/null | grep -qE 'mInputShown=true|mIsInputViewShown=true'
  }
  if _ime_up; then
    echo "note: the input method is up after typing; no key will be pressed to dismiss it"
  fi
}

fill_field() {
  # fill_field <step> <ar label> <en label> <value> [editable index]
  #
  # The label first, and only then the field's own node. Run 44 measured why the second route has to
  # exist: the manual-add form's five fields are in the accessibility tree as EditText nodes with
  # empty text and empty content-desc, so no text selector can reach them, and the words "IP or
  # hostname" that the step was looking for exist only inside the screen's subtitle - a node that
  # takes no taps, so the tap landed on nothing and the typing went nowhere. The step now prefers a
  # clickable match (ui.py), and when no label matches it uses the nth editable node and says so in
  # its own detail, because a field label missing from the tree is a defect that must not disappear
  # inside a green step.
  local step="$1" ar="$2" en="$3" value="$4" index="${5:-0}"
  local how="by its label" looked=0
  if tap_any "$ar" || tap_any "$en"; then
    looked=1
  fi
  if [ "$looked" = 0 ]; then
    # The form scrolls: the probe result card is drawn under the buttons, so a label that the app
    # publishes can be off-screen and absent from the tree at the moment this step looks. Run 71 fell
    # back to editable node 0 there and typed the printer's name into Notes; Save then refused for a
    # missing name, and the row said "the printer was not added" - three steps away from the cause.
    # Look again from the top of the form before giving up on the label.
    scroll_to_top
    if tap_scrolling "$ar" "$en"; then
      looked=1
    fi
  fi
  if [ "$looked" = 0 ]; then
    if ! tap_class "android.widget.EditText" "$index"; then
      # The window size and the number of editable nodes it could see, in the row itself: run 47's
      # failure read as a missing field when the truth was a viewport shrunk by the keyboard, and
      # those two numbers would have said so at a glance.
      local win edits
      win=$(screen_size 2>/dev/null | tr ' ' 'x')
      ui dump --save "$ARTIFACTS/ui-editable-$step.xml" \
          --selectors "$ARTIFACTS/ui-editable-$step.selectors.txt" \
          > "$ARTIFACTS/screen-editable-$step.txt" 2>&1 || true
      edits=$(grep -o 'class="android.widget.EditText"' "$ARTIFACTS/ui-editable-$step.xml" 2>/dev/null \
          | wc -l | tr -d ' ')
      fail "$step" "could not focus the field \"$ar\" / \"$en\": its label is not in the \
accessibility tree and there is no editable node at index $index either. The window is \
${win:-unknown} and the tree held ${edits:-0} editable nodes, so a viewport that lost the field and a \
field the app never published look different in this row"
    fi
    how="by field order (editable node $index), because no tappable node carries its label"
    # A defect reported, never a pass earned. sim_runner fails a scenario that has any FAIL row,
    # so the walk continues to the printer and the job still goes red naming the field: a screen
    # reader on this screen says "edit box" and nothing else. Run 67 showed the wording matters:
    # it claimed the app published no label at all while the dump held "IP or hostname" as its own
    # node, and the truth was that the harness refused to tap a label nothing clickable held.
    record "$step-field-label" FAIL "no node the step can tap carries the label \"$ar\" / \"$en\" \
for this field (it is absent from the tree, or present as a sliver under ${TAPPABLE_MIN_HEIGHT:-24}px), \
so the step focused it by field order (editable node $index)"
  fi
  sleep 1
  # A space in the value is the one thing `adb shell input text` cannot carry: the shell splits it into
  # two arguments and the field receives the first word only. Run 50 typed "Runner printer" into the
  # printer's name and the field held neither word, so the step reported a focus problem that was really
  # a quoting problem. %s is the input command's own escape for a space.
  adb shell input text "${value// /%s}" > /dev/null 2>&1 || true
  sleep 1
  if ! has_text "$value" > /dev/null 2>&1; then
    fail "$step" "typed \"$value\" into the field labelled \"$ar\" / \"$en\" ($how) but it is \
not on screen, so the field did not take it (wrong focus target, or the field rejects that input)"
  fi
  # Main's rule (05:36): a name that exists only while the field is empty is worse than no name,
  # because the first dump looks fine. So the name is checked again now that the field holds text,
  # and the check asks for the exact label, so the screen's subtitle ("Enter an IP or hostname...")
  # cannot answer for the field.
  if has_text_exact "$ar" > /dev/null 2>&1 || has_text_exact "$en" > /dev/null 2>&1; then
    record "$step-label-after-typing" PASS "the field's own name is in the tree while the field holds text"
  else
    record "$step-label-after-typing" FAIL "the field's own name is not in the tree once it holds \
text: a screen reader announces an unnamed edit box after the first keystroke, even though the empty \
field may have looked named"
  fi
  hide_keyboard
  pass "$step" "$ar = $value, focused $how"
}

set_protocol() {
  # set_protocol <step> <protocol> [editable index]: the field may be free text or a menu.
  local step="$1" proto="$2" index="${3:-2}"
  if ! tap_any "البروتوكول" && ! tap_any "Protocol"; then
    # Same reason as fill_field, and the same rule: the walk goes on, the defect is recorded.
    tap_class "android.widget.EditText" "$index" || \
      local pwin pedits
      pwin=$(screen_size 2>/dev/null | tr ' ' 'x')
      ui dump --save "$ARTIFACTS/ui-protocol-$step.xml" \
          --selectors "$ARTIFACTS/ui-protocol-$step.selectors.txt" \
          > "$ARTIFACTS/screen-protocol-$step.txt" 2>&1 || true
      pedits=$(grep -o 'class="android.widget.EditText"' "$ARTIFACTS/ui-protocol-$step.xml" 2>/dev/null \
          | wc -l | tr -d ' ')
      fail "$step" "could not focus the protocol field: no label and no editable node at index \
$index. The window is ${pwin:-unknown} and the tree held ${pedits:-0} editable nodes"
    record "$step-field-label" FAIL "the app publishes no accessibility label for the protocol \
field: its node is an EditText with empty text and empty content-desc, so the step had to focus it \
by field order (editable node $index)"
  fi
  sleep 1
  hide_keyboard
  # The field's own text, exactly, and typed rather than matched on screen. Run 70 recorded
  # "protocol = IPP" while the field held "by by by by by by by by by by": the hint under the field
  # reads "Protocol must be AUTO, IPP, RAW, LPD or empty", so a substring check for "IPP" is
  # satisfied by a screen where the field is empty. The step never typed anything, the tap it took
  # instead landed on the hint, and the probe that followed had no valid protocol to run with. A pass
  # the field's own hint can satisfy is not a pass.
  adb shell input text "$proto" > /dev/null 2>&1 || true
  sleep 1
  if ! has_text_exact "$proto" > /dev/null 2>&1; then
    fail "$step" "the protocol field does not hold \"$proto\" exactly after typing it (a substring \
match is not enough: the field's hint names every keyword this step can choose)"
  fi
  pass "$step" "protocol = $proto, and the field holds it exactly"
}

assert_labeltext_is_exposed() {
  # assert_labeltext_is_exposed <step>
  #
  # One question, measured instead of argued: does InputDecoration.labelText reach the
  # accessibility tree on its own? The Network scan card on Settings is the clean case - four fields
  # (scan_settings_card.dart, deco()), each named only by labelText, with no Semantics wrapper
  # anywhere near them. If "Subnet" is in the dump, every unwrapped field in the app is named and
  # the question is closed with evidence. If it is not, that is a larger defect than the five
  # wrappers on the Manual add screen and the row says so.
  local step="$1"
  tap_label "$step" "الإعدادات" "Settings" "the Settings tab"
  sleep 1
  # Two things were wrong here and run 64 measured both. The old loop stopped as soon as the words
  # "Network scan" were anywhere in the tree - and they were, in the section header at
  # bounds=[24,554][296,560], six pixels tall and clipped by the tab bar - so it never scrolled, the
  # tap landed on the tab bar, and the step called a card it had never opened "still collapsed".
  # The row that opens the card is the clickable node whose description is the whole tile, and the
  # only honest test for it is a fresh dump: clickable, and tall enough to be a control.
  if ! scroll_to_desc "$LAN_DISCOVERY_AR" "$LAN_DISCOVERY_EN"; then
    record "$step-labeltext" FAIL "could not reach the Network scan row on Settings: eight swipes \
inside the page and the row never became a tappable node at least ${TAPPABLE_MIN_HEIGHT} px tall, so \
this step cannot say whether labelText reaches the tree. This is a failure to measure, not a measured \
defect ($ARTIFACTS/ui-inview.selectors.txt)"
    tap_label "$step" "الطابعات" "Printers" "back to the Printers tab"
    sleep 1
    return
  fi
  # The card is behind a collapsed section: run 52's dump showed "Discovery / Network scan" as one
  # collapsed tile with no fields under it at all, and the step below went on to call Subnet missing.
  # Open it first, and take the card's own Apply control as proof the fields are really rendered.
  # Run 55: the tile's own accessible label is the WHOLE row ("Discovery\nNetwork scan"), so the
  # substring tap was refused and the card stayed shut. Try the row's labels in order - the full
  # label first, then the halves - and stop as soon as the card's Apply control proves it opened.
  local cand
  # The row that opens the section is the clickable one and its label is a CONTENT DESCRIPTION:
  # "Local network discovery / Scan the network range and verify devices directly", bounds
  # [41,387][279,494] on the 320x640 profile. The header above it reads "Discovery / Network scan" and
  # cannot be tapped. Runs 55-60 all tapped text, and none of these nodes has any text at all.
  local opened=1
  for cand in "$LAN_DISCOVERY_AR" "$LAN_DISCOVERY_EN"; do
    ui tap-desc "$cand" > /dev/null 2>&1 || continue
    for _ in 1 2 3 4 5; do
      sleep 1
      # Apply may be a text or a content description - the controls on this screen are descriptions -
      # so read the selector list, which carries both, rather than has_text, which carries one.
      ui dump --selectors "$ARTIFACTS/ui-scan-open.txt" > /dev/null 2>&1 || true
      if grep -q "تطبيق" "$ARTIFACTS/ui-scan-open.txt" 2>/dev/null \
          || grep -q "Apply" "$ARTIFACTS/ui-scan-open.txt" 2>/dev/null; then
        opened=0
        break
      fi
    done
    if [ "$opened" -eq 0 ]; then
      break
    fi
  done
  ui dump --save "$ARTIFACTS/ui-labeltext.xml" \
      --selectors "$ARTIFACTS/ui-labeltext.selectors.txt" \
      > "$ARTIFACTS/screen-labeltext.txt" 2>&1 || true
  if ! has_text "تطبيق" > /dev/null 2>&1 && ! has_text "Apply" > /dev/null 2>&1; then
    # No Apply control means the card's fields were never drawn, so nothing here can be called
    # unnamed. The previous wording asserted a defect from a screen the step had not opened.
    record "$step-labeltext" FAIL "could not measure whether labelText reaches the tree: the Network \
scan card is still collapsed - no Apply control and no fields on the screen - so this is a failure to \
measure, not a measured defect ($ARTIFACTS/screen-labeltext.txt)"
    tap_label "$step" "الطابعات" "Printers" "back to the Printers tab"
    sleep 1
    return
  fi
  if has_text "الشبكة الفرعية" > /dev/null 2>&1 || has_text "Subnet" > /dev/null 2>&1; then
    pass "$step" "labelText reaches the accessibility tree: the Network scan card's Subnet field \
is named in the tree"
  elif ! has_text "فحص الشبكة" > /dev/null 2>&1 && ! has_text "Network scan" > /dev/null 2>&1; then
    # A step that never reached the thing it measures says so. The previous wording asserted a
    # defect this dump cannot show, and a wrong accusation costs more than a missing one.
    record "$step-labeltext" FAIL "could not reach the Network scan card on Settings: eight swipes \
inside the page and its own title never appeared, so this step cannot say whether labelText reaches \
the tree. This is a failure to measure, not a measured defect ($ARTIFACTS/screen-labeltext.txt)"
  else
    record "$step-labeltext" FAIL "InputDecoration.labelText does not reach the accessibility tree: \
the Network scan card is on screen and the Subnet label is not in the dump \
($ARTIFACTS/screen-labeltext.txt). Every field in the app that relies on labelText alone is unnamed \
to a screen reader"
  fi
  tap_label "$step" "الطابعات" "Printers" "back to the Printers tab"
  sleep 1
}

require_manual_add_screen() {
  # The screen is proved by its own form, not by its title. Run 46 dumped it with all five fields
  # named - "Friendly name", "IP or hostname", "Protocol", "Port", "Notes (optional)" - and the
  # title only inside a merged description, and the step failed to see the screen it was standing
  # on. A field label is the stronger proof anyway: it is the thing the walk is about to type into.
  local step="$1"
  if has_text_exact "IP أو Hostname" > /dev/null 2>&1 \
     || has_text_exact "IP or hostname" > /dev/null 2>&1; then
    return 0
  fi
  if wait_text "إضافة طابعة يدويًا" "$WAIT" > /dev/null 2>&1 \
     || wait_text "Add a printer manually" "$WAIT" > /dev/null 2>&1; then
    return 0
  fi
  if has_text_exact "IP أو Hostname" > /dev/null 2>&1 \
     || has_text_exact "IP or hostname" > /dev/null 2>&1; then
    return 0
  fi
  fail "$step" "expected the Manual add screen and it never appeared: neither its title nor any of \
its field labels (\"IP أو Hostname\" / \"IP or hostname\") is in the tree"
}


use_phone_window() {
  # A window a person would actually use, instead of the AVD's 320x640. Main, 20:01: at 320x640 the
  # add form slides out of the tree as soon as the probe card is drawn, and half of tonight's seed
  # failures stop existing on a normal phone. Two other scenarios already resize this way
  # (modern-ipps-print, arabic-mixed-capture), so the mechanism is not new.
  adb shell wm size 1080x1920 > /dev/null 2>&1 || true
  adb shell wm density 420 > /dev/null 2>&1 || true
  sleep 1
}

seed_printer_without_the_form() {
  # seed_printer_without_the_form <step> <host> <port> <protocol> <name>
  #
  # Main, 20:01: the job scenario has to prove the job reaching the device, not that a person can
  # type into the add form. This creates the printer through the app's own repository call - the
  # same PrinterRepository.saveDiscoveredPrinter and adoptDefaultIfNone the form's Save makes - from
  # a debug-only entry point (SeedPrinterReceiver), so the printer exists exactly as if it had been
  # typed in. The add form keeps its own row in the journey scenario; this scenario stops claiming
  # that row rather than losing it.
  #
  # An explicit component, not an implicit broadcast. Gate run 48139591635 sent `am broadcast -a ...`
  # with no component: since Android 8 a manifest-declared receiver does not receive an implicit
  # broadcast, on API 34 the drop is silent, logcat held no record of the action, and the step failed
  # with the Printers screen still saying "No printers found yet". The component also makes this
  # independent of the intent-filter.
  #
  # The broadcast's own answer is recorded either way, because swallowing it is what hid that defect
  # for a whole cycle: `> /dev/null 2>&1 || true` threw away the one line that said it did not go.
  local step="$1" host="$2" port="$3" proto="$4" name="$5" i out seedlog
  out=$(adb shell am broadcast -n com.mtolba.printerhubpro/.dev.SeedPrinterReceiver \
      -a com.mtolba.printerhubpro.SEED_PRINTER \
      --es host "$host" --ei port "$port" --es protocol "$proto" --es name "$name" 2>&1 || true)
  printf '%s\n' "am broadcast: $(printf '%s' "$out" | tr '\n' ' ')" > "$ARTIFACTS/seed-broadcast.txt"
  case "$out" in
    *"Broadcast completed"*) ;;
    *)
      fail "$step" "the debug seed broadcast did not complete: am broadcast said \"$(printf '%s' "$out" | tr '\n' ' ')\""
      return 1
      ;;
  esac
  sleep 3
  seedlog=$(adb logcat -d -s SeedPrinter:V 2>/dev/null | tail -5 | tr -d '\r')
  printf '%s\n' "SeedPrinter logcat:" >> "$ARTIFACTS/seed-broadcast.txt"
  printf '%s\n' "$seedlog" >> "$ARTIFACTS/seed-broadcast.txt"
  # The receiver's own line is asserted here, before the Printers screen is looked at. Main, 21:46: a
  # broadcast that never arrives has to fail at the broadcast, not at the screen three steps later
  # where it reads as "the app does not show the printer" - which is what the last run said about an
  # app that was working the whole time.
  case "$seedlog" in
    *"seed printer: saved"*) ;;
    *"seed printer"*)
      fail "$step" "the seed receiver ran and refused: $(printf '%s' "$seedlog" | tail -1 | cut -c1-300)"
      return 1
      ;;
    *)
      fail "$step" "the broadcast completed but the receiver logged nothing: logcat has no SeedPrinter \
line, so the app never handled the broadcast. am broadcast said: $(printf '%s' "$out" | tr '\n' ' ')"
      return 1
      ;;
  esac
  # The card is below the fold: on the phone window the Printers screen opens on the discovery
  # header and the filter chips, and the saved printer sits under them (gate run 48148936995's
  # screenshot). So the page is scrolled before it is believed, and the name is what is looked for -
  # the card is not guaranteed to print the host at all.
  open_printers
  for i in $(seq 1 6); do
    _selectors_snapshot "$ARTIFACTS/ui-seed.selectors.txt" || true
    if grep -qF "$name" "$ARTIFACTS/ui-seed.selectors.txt" 2>/dev/null ||
       grep -qF "$host" "$ARTIFACTS/ui-seed.selectors.txt" 2>/dev/null; then
      pass "$step" "the printer $name ($host) was created through the app's own repository call and is \
on the Printers screen; no form was typed into. The receiver logged: $(printf '%s' "$seedlog" | tail -1 | cut -c1-200)"
      return 0
    fi
    _scroll_content 60
    sleep 1
  done
  fail "$step" "the printer $name ($host) was saved by the receiver but never appeared on the Printers \
screen, scrolled six times. am broadcast said: $(printf '%s' "$out" | tr '\n' ' '). The receiver logged: \
$(printf '%s' "$seedlog" | tr '\n' ' ' | cut -c1-300)"
}

confirm_network_without_the_form() {
  # confirm_network_without_the_form <step>
  #
  # Spec 42.3: a direct print to a private printer on a network the user has not confirmed is refused,
  # and the engine's decision for the emulator's network is ASK_USER. Gate run 48227347229 reached the
  # wire and was refused there (NETWORK_NOT_CONFIRMED), so the scenario needs the answer a person gives
  # on the settings screen. This gives it through the app's own repository call - the same
  # PrinterRepository.confirmTrustedNetwork the settings confirm action makes, with the id the app
  # itself reports for the network it is on - from a debug-only receiver. The settings screen's confirm
  # button keeps its own row; nothing here proves it.
  #
  # An explicit component, like the printer seed: an implicit broadcast is dropped silently on API 34.
  # The receiver's own line is asserted here, so a confirmation that never landed fails here rather
  # than at the send, where it would read as an app defect.
  local step="$1" out log
  out=$(adb shell am broadcast -n com.mtolba.printerhubpro/.dev.ConfirmNetworkReceiver \
      -a com.mtolba.printerhubpro.CONFIRM_NETWORK 2>&1 || true)
  printf '%s\n' "am broadcast: $(printf '%s' "$out" | tr '\n' ' ')" > "$ARTIFACTS/network-broadcast.txt"
  case "$out" in
    *"Broadcast completed"*) ;;
    *)
      fail "$step" "the network-confirmation broadcast did not complete: am broadcast said \"$(printf '%s' "$out" | tr '\n' ' ')\""
      return 1
      ;;
  esac
  sleep 3
  log=$(adb logcat -d -s ConfirmNetwork:V 2>/dev/null | tail -5 | tr -d '\r')
  printf '%s\n' "ConfirmNetwork logcat:" >> "$ARTIFACTS/network-broadcast.txt"
  printf '%s\n' "$log" >> "$ARTIFACTS/network-broadcast.txt"
  case "$log" in
    *"confirm network: confirmed"*)
      pass "$step" "the network the phone is on was confirmed through the app's own repository call \
(the settings confirm action makes the same call); no screen was tapped. The receiver logged: \
$(printf '%s' "$log" | tail -1 | cut -c1-200)"
      return 0
      ;;
    *"confirm network"*)
      fail "$step" "the receiver ran and could not confirm the network: $(printf '%s' "$log" | tail -1 | cut -c1-300)"
      return 1
      ;;
    *)
      fail "$step" "the broadcast completed but the receiver logged nothing: logcat has no ConfirmNetwork \
line, so the app never handled the broadcast. am broadcast said: $(printf '%s' "$out" | tr '\n' ' ')"
      return 1
      ;;
  esac
}

allow_plaintext_without_the_form() {
  # allow_plaintext_without_the_form <step>
  #
  # Spec 22.1: a document is not sent to a printer over plain ipp:// unless the user has allowed that
  # printer. Gate run 48233528967 cleared the 42.3 network question (the receiver logged
  # "confirm network: confirmed ...") and was then refused by this rule - PLAINTEXT_DOCUMENT_BLOCKED,
  # "the document would travel unencrypted and the job was not sent" - because the stub device answers
  # on plain ipp:// and this printer had never been allowed. The scenario needs the answer a person
  # gives by turning the switch on, so it makes the same call the switch makes
  # (PrinterRepository.setPrinterPlaintextAllowance) from a debug-only receiver, for the printer the app
  # itself holds as default. The printer-details switch keeps its own row; nothing here proves it, and
  # the run records this as a seed.
  #
  # An explicit component, like the printer seed and the network confirm: an implicit broadcast is
  # dropped silently on API 34. The receiver's own line is asserted here, so an allowance that never
  # landed fails here rather than at the send, where it would read as an app defect.
  local step="$1" out log
  out=$(adb shell am broadcast -n com.mtolba.printerhubpro/.dev.AllowPlaintextReceiver \
      -a com.mtolba.printerhubpro.ALLOW_PLAINTEXT 2>&1 || true)
  printf '%s\n' "am broadcast: $(printf '%s' "$out" | tr '\n' ' ')" > "$ARTIFACTS/plaintext-broadcast.txt"
  case "$out" in
    *"Broadcast completed"*) ;;
    *)
      fail "$step" "the plaintext-allowance broadcast did not complete: am broadcast said \"$(printf '%s' "$out" | tr '\n' ' ')\""
      return 1
      ;;
  esac
  sleep 3
  log=$(adb logcat -d -s AllowPlaintext:V 2>/dev/null | tail -5 | tr -d '\r')
  printf '%s\n' "AllowPlaintext logcat:" >> "$ARTIFACTS/plaintext-broadcast.txt"
  printf '%s\n' "$log" >> "$ARTIFACTS/plaintext-broadcast.txt"
  case "$log" in
    *"allow plaintext: allowed"*)
      pass "$step" "unencrypted sending was allowed for the default printer through the app's own \
repository call (the printer-details switch makes the same call); no screen was tapped. The receiver \
logged: $(printf '%s' "$log" | tail -1 | cut -c1-200)"
      return 0
      ;;
    *"allow plaintext"*)
      fail "$step" "the receiver ran and could not allow the printer: $(printf '%s' "$log" | tail -1 | cut -c1-300)"
      return 1
      ;;
    *)
      fail "$step" "the broadcast completed but the receiver logged nothing: logcat has no AllowPlaintext \
line, so the app never handled the broadcast. am broadcast said: $(printf '%s' "$out" | tr '\n' ' ')"
      return 1
      ;;
  esac
}

add_printer() {
  # add_printer <step> <host> <port> <protocol> [probe]
  #
  # The fifth argument is "probe": press Test connection while the name is still empty, before
  # typing it. Main, 16:18: the unnamed probe lives inside the add form now - that product change is
  # what makes one visit possible - so this opens the form once, probes, then names and saves. Run 64
  # opened the same form twice, once for the probe and once to add, and the second trip through the
  # All sections sheet cost minutes it did not have.
  local step="$1" host="$2" port="$3" proto="$4" probe="${5:-}" verdict
  open_printers
  open_manual_add
  require_manual_add_screen "$step"
  fill_field "$step" "$L10N_hostLabel_ar" "$L10N_hostLabel_en" "$host" 1
  fill_field "$step" "$L10N_portLabel_ar" "$L10N_portLabel_en" "$port" 3
  set_protocol "$step" "$proto" 2
  if [ "$probe" = "probe" ]; then
    hide_keyboard
    test_connection "$step"
    verdict=$?
    pass "$step" "the probe ran on a form with no printer name at all and the screen answered \
(verdict $verdict: 0 responds, 1 does not)"
  fi
  # The form's own validator refuses to probe an unnamed printer: run 48 tapped Test connection with
  # the host, port and protocol filled and got "Please enter a printer name" instead of a verdict, so
  # the walk stopped there. A person filling this form types a name before saving it; so does the
  # harness.
  fill_field "$step" "$L10N_friendlyNameLabel_ar" "$L10N_friendlyNameLabel_en" "${PRINTER_NAME:-Runner printer}" 0
  adb shell input keyevent 111 > /dev/null 2>&1 || true   # ESC: close the keyboard
  sleep 1
}

test_connection() {
  # test_connection <step>: runs the probe and returns once a verdict is on screen.
  # 0 responds, 1 does not respond, 2 probe unavailable on this build.
  local step="$1" i f
  tap_label "$step" "$L10N_testConnection_ar" "$L10N_testConnection_en" "Test connection"
  for i in $(seq 1 30); do
    f=$(dump_screen probe-check)
    if grep -qE "يستجيب|responds" "$f" 2>/dev/null; then
      pass "$step" "probe reported the device responds"; return 0
    fi
    if grep -qE "لم يستجب|did not respond" "$f" 2>/dev/null; then
      pass "$step" "probe reported the device did not respond"; return 1
    fi
    if grep -qE "الفحص اليدوي غير متاح|Manual connection testing is not available" "$f" 2>/dev/null; then
      pass "$step" "probe unavailable on this build"; return 2
    fi
    # A form that refuses before it sends is an answer, and it names its reason in the field's own
    # error slot. Run 70's dump held "Protocol must be AUTO, IPP, RAW, LPD or empty" and this loop
    # reported thirty seconds of nothing, which read as the app doing nothing when it had in fact
    # refused - and sent the report chasing an app defect that was not there. The refusal is a
    # failure of the probe step (the form was supposed to be valid by now) and the reason goes in
    # the row, so nobody has to guess which side refused.
    local refusal
    refusal=$(grep -oE "Protocol must be [^']*|Hostname must be [^']*|Port must be [^']*|Host( ?name)? is required|Port is required" "$f" 2>/dev/null | head -1)
    if [ -n "${refusal:-}" ]; then
      fail "$step" "the form refused to probe before sending anything, and says why: \"$refusal\""
    fi
    # The verdict card is drawn below the form, so a probe that answered can still be out of view.
    # Run 52 tapped Test connection, the probe answered, and this loop called it absent because the
    # card was below the fold. Scroll the page once, twice, before believing the screen.
    if [ "$i" = "8" ] || [ "$i" = "16" ]; then
      local sw sh sx
      read -r sw sh <<< "$(screen_size)"
      if [ -n "${sw:-}" ] && [ -n "${sh:-}" ]; then
        sx=$((sw / 2))
        adb shell input swipe "$sx" $((sh * 72 / 100)) "$sx" $((sh * 22 / 100)) 300 > /dev/null 2>&1 || true
      fi
    fi
    sleep 1
  done
  fail "$step" "the Test connection button produced no verdict within 30s: the probe \
neither answered nor failed on screen"
}

saved_check() {
  # True only if the app actually took the printer. The host string is not enough on
  # its own: after a refused save the Manual add screen still shows it in the field
  # the step typed it into, so the Manual add screen has to be gone first.
  local f
  f=$(dump_screen save-check)
  if grep -qF "تم حفظ الطابعة" "$f" 2>/dev/null || grep -qF "Printer saved" "$f" 2>/dev/null; then
    return 0
  fi
  if grep -qF "إضافة طابعة يدويًا" "$f" 2>/dev/null || grep -qF "Add a printer manually" "$f" 2>/dev/null; then
    return 1
  fi
  grep -qF "$SIM_HOST" "$f" 2>/dev/null
}

try_save_printer() {
  # try_save_printer <step>: tap save and wait for a verdict. Sets SAVED=yes|no and
  # returns 0 when saved. Deliberately not a command substitution: fail() must be
  # able to stop the whole step, which a subshell would swallow.
  local step="$1" i
  SAVED=no
  tap_label "$step" "$L10N_manualAddSave_ar" "$L10N_manualAddSave_en" "Save printer"
  for i in $(seq 1 15); do
    if saved_check; then SAVED=yes; return 0; fi
    sleep 1
  done
  return 1
}

save_printer() {
  # save_printer <step>: the strict form, for scenarios where the printer must be kept.
  local step="$1"
  if ! try_save_printer "$step"; then
    fail "$step" "Save printer produced neither the saved confirmation nor the printer \
list with $SIM_HOST: the printer was not added, so the rest of this scenario cannot run"
  fi
  pass "$step" "the app saved the printer"
}

share_asset() {
  # share_asset <step> <local file> <remote path> <mime>: hand the app a document
  # through the intake the manifest declares (ACTION_SEND, */*, on
  # .FlutterFrontendActivity). The host's document picker is never driven.
  local step="$1" local_file="$2" remote="$3" mime="$4"
  if [ ! -f "$local_file" ]; then
    fail "$step" "fixture missing at $local_file"
  fi
  adb push "$local_file" "$remote" > "$ARTIFACTS/push-$(basename "$remote").log" 2>&1 \
    || fail "$step" "could not push $local_file to $remote"
  # Register the file in MediaStore, because the app has to be handed a URI it can actually open.
  # The MEDIA_SCANNER_SCAN_FILE broadcast this used to send has been a no-op since API 29, so every
  # share so far fell back to file:// - and under scoped storage the app cannot read that path.
  # Run 44 is what that costs: a valid one-page PDF arrived and the card said "This file's page
  # count could not be read." Every print path in every scenario depends on this being a content://
  # URI, so this is not a harness detail, it is the difference between testing the app and testing
  # a permission denial.
  # Run 45 measured that this insert never produced a row: _data is not settable from the shell on
  # API 29+, so the query found nothing and every scenario silently fell back to file:// - a URI the
  # app cannot open, which is the permission denial this whole fix exists to remove. The row is now
  # created with relative_path and display_name, the bytes are written through the provider, and the
  # URI is only used when the bytes read back. A fallback to file:// is recorded as a FAIL, not a
  # PASS: a scenario whose file the app cannot open is not a measurement of the app.
  local uri ins bytes uri_form=""
  ins=$(adb shell content insert --uri content://media/external/file \
      --bind relative_path:s:Download/ \
      --bind _display_name:s:"$(basename "$remote")" \
      --bind mime_type:s:"$mime" 2>&1)
  printf '%s\n' "$ins" > "$ARTIFACTS/media-insert.log"
  uri=$(printf '%s' "$ins" | sed -n 's/.*\(content:\/\/media[^ ]*\).*/\1/p' | head -1 | tr -d '\r')
  if [ -n "$uri" ]; then
    adb shell content write --uri "$uri" < "$local_file" > "$ARTIFACTS/media-write.log" 2>&1 || true
    sleep 1
    bytes=$(adb shell content read --uri "$uri" 2>/dev/null | wc -c | tr -d ' \r')
    if [ "${bytes:-0}" -gt 100 ]; then
      uri_form="mediastore"
      pass "$step" "shared $remote as $uri (MediaStore row, $bytes bytes read back through it)"
    else
      uri=""
    fi
  fi
  # Run 53: the content insert printed nothing on this image, the harness fell back to file://, the
  # app was handed a URI it cannot open, and the resulting "the app shows nothing" read as an app
  # defect for the second time. A file:// fallback is gone. When MediaStore will not make a row, the
  # share carries the app's OWN FileProvider URI (external-files-path "exports/", declared in
  # file_paths.xml) - the same content:// form ColdStartShareIntakeTest proves the app opens.
  if [ -z "$uri" ]; then
    # Run 57: adb push leaves the file owned by the shell user, and the app's own FileProvider then
    # answered EACCES (Permission denied) on it - the preview could not be prepared and the cause was
    # invisible until the exception was logged. So the fixture is copied into place BY THE APP
    # (run-as), which makes it app-owned and readable, and it is written to both directories the
    # provider serves as "exports" (cache-path and external-files-path) because which one the URI
    # resolves to is not something this harness should be guessing at.
    local tmp="/data/local/tmp/sim-share-$(basename "$remote")"
    if adb push "$local_file" "$tmp" > "$ARTIFACTS/fileprovider-push.log" 2>&1; then
      adb shell run-as "$PACKAGE" mkdir -p cache/exports > /dev/null 2>&1 || true
      adb shell run-as "$PACKAGE" cp "$tmp" "cache/exports/$(basename "$remote")" \
          >> "$ARTIFACTS/fileprovider-push.log" 2>&1 || true
      # file_paths.xml gives the cache directory a name of its own: cache-path "exports/" is served
      # as "cache_exports", and the plain name "exports" is the EXTERNAL files directory. Run 58 used
      # the plain name, the provider resolved it to files/exports, and the app got ENOENT because that
      # is not where the file was. The name in the URI is the name in the XML.
      uri="content://$PACKAGE.fileprovider/cache_exports/$(basename "$remote")"
      uri_form="fileprovider"
      record "$step-media" PASS "no MediaStore row could be created on this image (see \
media-insert.log), so the share carries the app's own FileProvider URI instead: $uri (the file is \
copied into place by the app itself, so the app can open it)"
    fi
  fi
  # Seam route (debug builds only): only when no content:// URI could be produced at all. It is not
  # the share, and the row says so, so a scenario that takes it is still red on the share.
  local seam_path=""
  if [ -z "$uri" ]; then
    local seam_dir="/sdcard/Android/data/$PACKAGE/files"
    adb shell mkdir -p "$seam_dir" > /dev/null 2>&1 || true
    if adb push "$local_file" "$seam_dir/$(basename "$remote")" > "$ARTIFACTS/seam-push.log" 2>&1; then
      seam_path="$seam_dir/$(basename "$remote")"
      record "$step-seam" FAIL "no content:// URI could be produced (see media-insert.log and \
fileprovider-push.log), so the app is handed $seam_path through the debug-only test seam \
(tolba.test.file_path); this is not the share and the content:// intake is unproven here"
    else
      record "$step-seam" FAIL "the seam push to $seam_dir failed too (see seam-push.log), so the \
app gets no document at all and the rest of this scenario is void"
    fi
  fi
  adb shell am force-stop "$PACKAGE" > /dev/null 2>&1 || true
  sleep 1
  if [ -n "$seam_path" ]; then
    adb shell am start -a android.intent.action.SEND -t "$mime" \
        --es tolba.test.file_path "$seam_path" -n "$FRONTEND" \
        > "$ARTIFACTS/share-intent.log" 2>&1 \
      || fail "$step" "the SEND intent for $mime was refused; see $ARTIFACTS/share-intent.log"
  else
    # --grant-read-uri-permission, and the form is recorded: run 53 cost an hour because the intent
    # carried a path with no URI and no grant, and the red read as the app's.
    adb shell am start -a android.intent.action.SEND -t "$mime" \
        --eu android.intent.extra.STREAM "$uri" --grant-read-uri-permission -n "$FRONTEND" \
        > "$ARTIFACTS/share-intent.log" 2>&1 \
      || fail "$step" "the SEND intent for $mime was refused; see $ARTIFACTS/share-intent.log"
    pass "$step-uri" "the share intent carried a $uri_form URI ($uri) with the read grant"
  fi
  sleep 2
}

share_pdf() {
  # share_pdf <step>: the PDF fixture through the same intake.
  share_asset "$1" "$FIXTURE_PDF" "$PDF_REMOTE" "application/pdf"
}

enter_print_flow() {
  # enter_print_flow <step>: after the SEND intent, get to the preview screen.
  #
  # The share does not land on the preview. It lands on the share confirm card, whose Edit control is
  # the shipped route into it (share_confirm_screen._edit opens the file and then sets the preview
  # section). Run 42 measured that for the file-preview step - 25 seconds waiting for "Document
  # preview" while the card sat on the screen - and this function carried the same premise, so every
  # scenario would have stopped here one step after the walk stopped there.
  local step="$1"
  local name="${PDF_REMOTE##*/}"
  # Assigned here, not only inside _scroll_preview. Run 68 died on this name: the message
  # below mentions it whenever the forward control is tapped on the first look, and on that
  # path no scroll has run, so under set -u the variable did not exist and the scenario
  # exited at the line that was trying to report success. A diagnostic must never be able
  # to end the run it is describing.
  PREVIEW_SCROLL_HOW="no scroll needed"
  if wait_text "معاينة المستند" 20 > /dev/null 2>&1 || wait_text "Document preview" 20 > /dev/null 2>&1; then
    pass "$step" "the shared PDF landed on the preview screen"
  elif wait_text "$name" 60 > /dev/null 2>&1; then
    # The file's own name is on the preview screen as well as on the card, so matching it is not proof
    # of which screen this is. Run 56 matched the name on the PREVIEW screen, then failed looking for an
    # Edit control that had never been there - and reported a missing control instead of the route it
    # actually took. Ask which screen is up before naming it.
    # "Document preview" is a header the share card carries too, so it cannot tell the two screens
    # apart. The step indicator is built in code ("Step 2 of 5: Preview") and is not an l10n string,
    # so the claim checker rejects it. The card's own Edit control is the honest discriminator: the
    # preview screen has no Edit, and the card has nothing else to be.
    if ! has_text "تعديل" > /dev/null 2>&1 && ! has_text "Edit" > /dev/null 2>&1; then
      pass "$step" "the shared PDF is on the preview screen: there is no card Edit control, so the card has already been taken"
    else
      pass "$step" "the shared PDF reached the share confirm card"
      tap_label "$step" "تعديل" "Edit" "the card's Edit control"
      require_text "$step" "$L10N_previewTitle_ar" "$L10N_previewTitle_en" "the preview screen after Edit"
      pass "$step" "the card's Edit opened the document preview"
    fi
  elif wait_text "$L10N_sourceTitle_ar" 15 > /dev/null 2>&1 || wait_text "$L10N_sourceTitle_en" 15 > /dev/null 2>&1; then
    pass "$step" "the shared PDF landed on the print-source screen"
    if ! has_text "المستند المحدد" > /dev/null 2>&1 && ! has_text "Selected document" > /dev/null 2>&1; then
      fail "$step" "the print-source screen shows no selected document, so the shared \
PDF was not picked up: the SEND intent was accepted and then dropped"
    fi
    tap_label "$step" "$L10N_sourceContinuePreview_ar" "$L10N_sourceContinuePreview_en" "Continue to preview"
    require_text "$step" "$L10N_previewTitle_ar" "$L10N_previewTitle_en" "the preview screen"
  else
    fail "$step" "the SEND intent started the app but neither the share card, the preview \
nor the print-source screen appeared: the app accepts the share and shows nothing"
  fi
  # The preview's way forward is published as a CONTENT DESCRIPTION, not as text: the dump carries
  # desc='Choose a printer now' with an empty text, which is why every text matcher missed it and the
  # step spent two runs blaming the fold. Same for "Continue to print" in the unavailable state.
  # The control is laid out only once the page image has settled - run 60 had it, run 61 dumped the
  # same screen a moment earlier and it was not there yet. So this waits for it instead of looking once.
  local label tapped=1 i swipes=0
  for i in 1 2 3 4 5 6 7 8 9 10; do
    for label in "اختيار الطابعة الآن" "Choose a printer now" \
        "$L10N_previewContinueToPrint_ar" "$L10N_previewContinueToPrint_en"; do
      if ui tap-desc "$label" > /dev/null 2>&1; then
        tapped=0
        pass "$step" "took the preview's way forward ($label). Scroll: ${PREVIEW_SCROLL_HOW}"
        break 2
      fi
    done
    # Run 66's dump ends the page card at y=560 on a 320x640 screen, exactly where the tab bar
    # starts, and neither label is anywhere in the tree - so the control is either below the fold
    # or not drawn at this height. Swipe and look again before saying it does not exist.
    # The forward control is the last row of the preview's ListView (preview_screen.dart: the Row
    # holding previewChoosePrinter), below the page viewer and the page gallery, so at 320x640 it is
    # several hundred pixels below the fold. One swipe per look, from the second look on: the list
    # clamps at its end, so swiping past the button cannot lose it.
    if [ "$i" -ge 2 ]; then
      if _scroll_preview; then
        swipes=$((swipes + 1))
      fi
    fi
    sleep 2
  done
  if [ "$tapped" -ne 0 ]; then
    fail "$step" "the preview screen has no way forward: neither the printer button nor Continue to \
print is on screen by text or by description after ${swipes} scrolls inside the page, so either the \
control sits below the fold on this $(screen_size | tr ' ' 'x') screen or the app does not draw it at this height. Scroll attempts: ${PREVIEW_SCROLL_HOW}"
  fi
}

_scroll_preview() {
  # Scroll the preview's own ListView, and prove the list moved.
  #
  # The old body was _scroll_content 55, and nine of those moved the list not at all: gate run
  # 48173072327's dump afterwards was still the top of the screen. Two things were wrong, and both
  # are fixed here. The percentages were computed against the panel's 320x640 while the window is
  # 1080x1920 (screen_size now reads the override), and the start point could land inside the page
  # viewer, whose pinch/pan gesture claims the drag. So the start comes from the dump - 35px above
  # the page viewer's own top edge - the drag is slow, and movement is judged by the whole tree
  # changing, because once the viewer scrolls out of the tree a position comparison cannot see that
  # the list moved. A drag that changed nothing is not counted as a scroll, and the second attempt
  # sends raw down/move/up motion events instead of `input swipe`.
  local dump="$ARTIFACTS/ui-preview-scroll.selectors.txt" w h x y_from y_to y_page before after i
  PREVIEW_SCROLL_HOW="no scroll attempted"
  read -r w h <<< "$(screen_size)"
  [ -n "${w:-}" ] && [ -n "${h:-}" ] || return 1
  x=$((w / 2))
  _selectors_snapshot "$dump" || true
  before=$(_tree_stamp "$dump")
  y_page=$(_preview_page_y "$dump")
  if [ -n "${y_page:-}" ] && [ "$y_page" -gt $((h * 20 / 100)) ] 2>/dev/null; then
    y_from=$((y_page - 35))
  else
    y_from=$((h * 55 / 100))
  fi
  y_to=$((y_from - h * 35 / 100))
  [ "$y_to" -ge 0 ] || y_to=0
  adb shell input swipe "$x" "$y_from" "$x" "$y_to" 900 > /dev/null 2>&1 || true
  sleep 1
  _selectors_snapshot "$dump" || true
  after=$(_tree_stamp "$dump")
  if [ "$after" != "$before" ]; then
    PREVIEW_SCROLL_HOW="input swipe ${y_from}->${y_to} on ${w}x${h} moved the list"
    return 0
  fi
  # A slow swipe moved nothing. Send the drag as raw motion events: no fling, no velocity, just a
  # finger held down and walked up the screen.
  adb shell input motionevent DOWN "$x" "$y_from" > /dev/null 2>&1 || true
  for i in 1 2 3 4 5; do
    adb shell input motionevent MOVE "$x" "$((y_from - (y_from - y_to) * i / 5))" > /dev/null 2>&1 || true
    sleep 0.15
  done
  adb shell input motionevent UP "$x" "$y_to" > /dev/null 2>&1 || true
  sleep 1
  _selectors_snapshot "$dump" || true
  after=$(_tree_stamp "$dump")
  if [ "$after" != "$before" ]; then
    PREVIEW_SCROLL_HOW="a raw down/move/up ${y_from}->${y_to} on ${w}x${h} moved the list"
    return 0
  fi
  PREVIEW_SCROLL_HOW="neither input swipe nor a raw down/move/up from y=${y_from} to y=${y_to} on \
${w}x${h} changed anything on screen (page viewer top at y=${y_page:-not found}); the dumps are $dump"
  return 1
}

_tree_stamp() {
  # A fingerprint of the whole visible tree, comments aside: any real scroll changes it.
  grep -v '^#' "$1" 2>/dev/null | cksum
}

_preview_page_y() {
  # The page viewer card's top edge, from the dump's own bounds: the first node whose description
  # starts "Page N of M" - the node that owns the pinch/pan gesture.
  sed -n "s/.*desc='Page [0-9][0-9]* of [0-9][0-9]*\\\\n.*bounds=\\[[0-9]*,\\([0-9]*\\)\\].*/\\1/p" \
    "$1" 2>/dev/null | head -1
}

_preview_page_y() {
  # The page viewer card's top edge, from the dump's own bounds: the first node whose description
  # starts "Page N of M" - the node that owns the pinch/pan gesture.
  sed -n "s/.*desc='Page [0-9][0-9]* of [0-9][0-9]*\\\\n.*bounds=\\[[0-9]*,\\([0-9]*\\)\\].*/\\1/p" \
    "$1" 2>/dev/null | head -1
}

_preview_moved() {
  # True when the page viewer's top edge moved by at least 40px, i.e. the list really scrolled.
  local before="${1:-}" after="${2:-}" d
  [ -n "$before" ] && [ -n "$after" ] || return 1
  d=$((before - after))
  [ "$d" -ge 40 ] || [ "$d" -le -40 ]
}

goto_setup() {
  # goto_setup <step>: preview -> printer selection -> setup. Load failure is a verdict, not a crash.
  #
  # Gate run 48188171842: the preview held the shared PDF with its forward button enabled, and the
  # printer-selection screen one tap later said "Please pick a file to print first so you can
  # continue" - the app had lost the document. With no source its printer card opens printer details
  # instead of print settings, so a person who shares a PDF, previews it and chooses a printer has no
  # route to printing. This step walks that whole journey and fails on the app's own sentence, which
  # is the evidence, rather than timing out and blaming the printer.
  local step="$1" i tapped
  local dump="$ARTIFACTS/ui-setup.selectors.txt"
  for i in $(seq 1 "$WAIT"); do
    if has_text "إعدادات الطباعة" > /dev/null 2>&1 || has_text "Print settings" > /dev/null 2>&1; then
      pass "$step" "the print settings screen opened"; return 0
    fi
    if has_text "تعذر تحميل إعدادات الطباعة" > /dev/null 2>&1 \
       || has_text "Couldn't load print settings" > /dev/null 2>&1; then
      pass "$step" "the app reported it could not load print settings from this printer"
      return 1
    fi
    if has_text "Printer discovery" > /dev/null 2>&1 \
       || has_text "اكتشاف الطابعات" > /dev/null 2>&1; then
      break
    fi
    sleep 1
  done
  # Keep the app's own print-source trace at the moment the section changed, whether or not this step
  # passes: the loss of the shared document is intermittent (it happened on c2b69403 and not on the
  # next two heads), so the readings have to be in every run, not only in a failing one.
  adb logcat -d -s TolbaPreviewDiag:I > "$ARTIFACTS/preview-source-diag.txt" 2>/dev/null || true
  # The document has to survive the trip. The app says it did not, in its own words.
  if has_text "Please pick a file to print first so you can continue." > /dev/null 2>&1 \
     || has_text "يرجى اختيار ملف للطباعة أولاً لتتمكن من المتابعة." > /dev/null 2>&1; then
    _selectors_snapshot "$dump" || true
    fail "$step" "the app lost the shared document on the way from the preview to printer selection: \
the printer screen says \"Please pick a file to print first so you can continue\" although the preview \
one tap earlier held the document and its Choose a printer now was enabled. With no source, a printer \
card opens printer details instead of print settings, so this journey has no route to printing. \
Screen: $dump"
    return 1
  fi
  # The saved printer is the way on. It can sit below the discovery header, so look, scroll, look.
  tapped=1
  for i in 1 2 3; do
    if tap_any "$SEED_PRINTER_NAME" > /dev/null 2>&1; then tapped=0; break; fi
    _scroll_content
    sleep 1
  done
  if [ "$tapped" -ne 0 ]; then
    _selectors_snapshot "$dump" || true
    fail "$step" "the saved printer $SEED_PRINTER_NAME is not on the printer-selection screen after \
three looks, so the journey cannot continue past choosing a printer. Screen: $dump"
    return 1
  fi
  for i in $(seq 1 "$WAIT"); do
    if has_text "إعدادات الطباعة" > /dev/null 2>&1 || has_text "Print settings" > /dev/null 2>&1; then
      pass "$step" "tapping the saved printer opened the print settings screen"; return 0
    fi
    if has_text "تعذر تحميل إعدادات الطباعة" > /dev/null 2>&1 \
       || has_text "Couldn't load print settings" > /dev/null 2>&1; then
      pass "$step" "the app reported it could not load print settings from this printer"
      return 1
    fi
    sleep 1
  done
  _selectors_snapshot "$dump" || true
  fail "$step" "tapping the saved printer opened neither the print settings screen nor a load-failure \
message. Screen: $dump"
  return 1
}

_short_texts() {
  # _short_texts <label>: the first labels a selector dump carried, for a failure line.
  grep -oE "(text|desc)='[^']+'" "$ARTIFACTS/ui-$1.selectors.txt" 2>/dev/null \
    | sed -e "s/^[a-z]*='//" -e "s/'$//" | head -6 | paste -sd'|' - | sed -e 's/|/ | /g'
}

confirm_and_start() {
  # confirm_and_start <step>: setup -> confirm -> submit.
  local step="$1"
  # The confirm row is pinned above the tab bar (print_setup_screen.dart's _setupActionBar), so it is
  # on screen without a scroll; the scroll stays for a layout that puts it back in the list.
  tap_label_scrolling "$step" "$L10N_setupConfirmPrint_ar" "$L10N_setupConfirmPrint_en" "Confirm printing"
  # A refusal is a SnackBar: on screen for a few seconds and then gone. Run 48209415241 tapped a
  # visible, clickable Confirm printing, the screen did not change, and the artifacts could not say
  # why because the step only waited. Read the screen one second after the tap and carry what it said
  # into the failure line.
  sleep 1
  dump_screen "after-confirm" > /dev/null 2>&1 || true
  require_text "$step" "$CONFIRM_STEP_AR" "$CONFIRM_STEP_EN" "the confirmation screen (one second after the tap the \
screen said: $(_short_texts after-confirm); dump: artifacts/ui-after-confirm.selectors.txt)"
  pass "$step" "the confirmation screen opened"
  if has_text "جارٍ التواصل مع الطابعة" > /dev/null 2>&1 \
     || has_text "Talking to the printer" > /dev/null 2>&1; then
    pass "$step" "the app said it was talking to the printer rather than claiming a send"
  fi
  tap_label_scrolling "$step" "$L10N_confirmStartPrint_ar" "$L10N_confirmStartPrint_en" "Start printing"
}

wait_job_outcome() {
  # wait_job_outcome <step> <seconds>: poll for a terminal line, echo which one.
  local step="$1" seconds="${2:-90}" i f
  for i in $(seq 1 "$seconds"); do
    f=$(dump_screen job-probe)
    if grep -qE "اكتملت الطباعة|Printing completed successfully" "$f" 2>/dev/null; then
      echo completed; return 0
    fi
    if grep -qE "تعذر إكمال المهمة|finish the job" "$f" 2>/dev/null; then
      echo failed; return 0
    fi
    if grep -qE "لا يمكن الوصول للطابعة|printer can.t be reached" "$f" 2>/dev/null; then
      echo unreachable; return 0
    fi
    if grep -qE "انتهت مهلة الاتصال|Connection timed out" "$f" 2>/dev/null; then
      echo timeout; return 0
    fi
    if grep -qE "المزيد من الورق|asking for more paper" "$f" 2>/dev/null; then
      echo paper-out; return 0
    fi
    sleep 1
  done
  echo none
}

assert_no_text() {
  # assert_no_text <step> <text> <why it must not be there> [marker that proves the screen...]
  #
  # Main's rule, 07:22: an absence is never reported from a screen the step did not reach. "Could
  # not measure" and "measured, and it is missing" are different results, and only the second is a
  # defect claim. Run 47 is why - a step recorded "labelText does not reach the accessibility tree"
  # about a card that had never been on screen, because it dumped the top of a page that never
  # scrolled.
  #
  # Two guards. The tree must carry at least three nodes with a text, description or id, which no
  # blank screen, dialog or other app does; and when the caller passes markers, one of them must be
  # on the screen, because that is the caller naming the screen the absence is about.
  local step="$1" text="$2" why="$3" f count m ok proof=""
  shift 3
  f=$(dump_screen "absent-$step")
  count=$(sed -n '1s/.*, \([0-9][0-9]*\) with a text.*/\1/p' "$ARTIFACTS/screen-absent-$step.txt" 2>/dev/null)
  count="${count:-0}"
  if [ "$count" -lt 3 ]; then
    fail "$step" "could not measure whether \"$text\" is absent: the accessibility tree read here \
carried $count nodes with a text, description or id, so no real screen was on it. Absence is never \
reported from a screen the step did not reach"
  fi
  if [ "$#" -gt 0 ]; then
    ok=0
    for m in "$@"; do
      if grep -qF -- "$m" "$f" 2>/dev/null; then ok=1; proof="$m"; break; fi
    done
    if [ "$ok" -ne 1 ]; then
      fail "$step" "could not measure whether \"$text\" is absent: none of the markers that prove \
the screen this check is about is on it ($*). Absence is never reported from a screen the step did \
not reach"
    fi
  fi
  if grep -qF -- "$text" "$f" 2>/dev/null; then
    fail "$step" "$why (found \"$text\" on screen)"
  fi
  # Main, 07:22: the markers for the checks that have none come from the run's own dumps, not from
  # the code. So a check without markers prints the first four texts it read, which is a by-product
  # of the dump it had to take anyway, and the next commit sets those markers from what this printed.
  local texts=""
  if [ -z "$proof" ]; then
    texts=$(grep -oE "(text|desc)='[^']+'" "$ARTIFACTS/screen-absent-$step.txt" 2>/dev/null \
        | sed -e "s/^[a-z]*='//" -e "s/'$//" | head -4 | paste -sd'|' - | sed -e 's/|/ | /g')
  fi
  if [ -n "$proof" ]; then
    pass "$step" "no \"$text\" on screen, in a tree of $count nodes with a text, description or id, on the screen proved by \"$proof\""
  else
    pass "$step" "no \"$text\" on screen, in a tree of $count nodes with a text, description or id. This check names no marker yet, so here is what the screen it read actually said: $texts"
  fi
}

text_counts() {
  # text_counts <selectors file>: "<count>\t<text>" per distinct text on the screen.
  sed -n "s/^text='\(.*\)' desc=.*/\1/p" "$1" 2>/dev/null | sort | uniq -c \
    | awk '{c=$1; $1=""; sub(/^ /, ""); print c "\t" $0}'
}

new_texts() {
  # new_texts <before file> <after file>: texts that appear more often after a tap.
  # Counts, not sets: a dropdown shows its single entry in the field and again in the
  # open menu, so the entry's text appears twice and a set difference would see
  # nothing at all.
  awk -F'\t' 'NR==FNR { before[$2]=$1; next } { if ($1 > before[$2]+0) print $2 }' \
      <(text_counts "$1") <(text_counts "$2")
}

dump_screen() {
  # dump_screen <label>: ONE accessibility read, selector file path on stdout.
  # Every check below goes through this. Reading the tree is the expensive part on a
  # device (a uiautomator dump is hundreds of ms), so a loop asking "is any of these
  # ten strings on screen" must not do ten dumps per iteration.
  local label="$1"
  local f="$ARTIFACTS/ui-$label.selectors.txt"
  ui dump --selectors "$f" > "$ARTIFACTS/screen-$label.txt" 2>&1 || true
  printf '%s' "$f"
}

screen_selectors() {
  # screen_selectors <label>: dump the screen and echo the complete selector file.
  local label="$1"
  local out="$ARTIFACTS/ui-$label.selectors.txt"
  ui dump --save "$ARTIFACTS/ui-$label.xml" --selectors "$out" \
      > "$ARTIFACTS/screen-$label.txt" 2>&1 || true
  printf '%s' "$out"
}

assert_no_concrete_paper() {
  # assert_no_concrete_paper <step> <label>: no size a device could have named.
  local step="$1" label="$2" f hit
  f=$(screen_selectors "$label")
  if [ ! -s "$f" ]; then
    fail "$step" "could not read the screen to check for paper sizes (empty dump)"
  fi
  hit=$(grep -oE "$CONCRETE_PAPER_RE" "$f" | tr -d '\n' | head -c 120)
  if [ -n "$hit" ]; then
    fail "$step" "the screen offers a concrete paper size ($hit) that this printer \
never reported; a device that lists no media cannot justify one"
  fi
  pass "$step" "no concrete paper size on the $label screen"
}

assert_single_printer_default_entry() {
  # assert_single_printer_default_entry <step> <ar label> <en label> <key>
  #
  # What the app does at 7489efe when a printer reports no sizes or no trays
  # (PrintFlowModels.kt:469-470): the list is never empty, it holds exactly one
  # sentinel entry (PaperSize.UNKNOWN / PaperSource.AUTO), the field stays enabled,
  # and the entry's own label is the whole explanation the user gets. So this checks
  # the shape, not any string:
  #   1. the control is on the screen and responds to a tap (a disabled field would
  #      tell the user they cannot choose, which is the failure mode being ruled out);
  #   2. opening it adds exactly one entry;
  #   3. that entry is not a concrete paper size;
  #   4. its text is recorded, so the first run on a device names the label verbatim.
  local step="$1" ar="$2" en="$3" key="$4" before after new count
  require_text "$step" "$ar" "$en" "the $key control"
  before=$(dump_screen "$key-closed")
  if ! tap_any "$ar" && ! tap_any "$en"; then
    fail "$step" "$key is on the screen but the label could not be tapped, so it is \
not reachable"
  fi
  sleep 1
  after=$(dump_screen "$key-open")
  new=$(new_texts "$before" "$after")
  count=$(printf '%s' "$new" | grep -c . || true)
  if [ "$count" -eq 0 ]; then
    fail "$step" "$key did not open when tapped: nothing new appeared. An enabled \
dropdown opens its menu here, so this is a disabled field, which tells the user they \
cannot choose. The two dumps are in $ARTIFACTS/screen-$key-closed.txt and \
$ARTIFACTS/screen-$key-open.txt"
  fi
  if [ "$count" -gt 1 ]; then
    fail "$step" "$key opened a menu with $count entries (\"$(printf '%s' "$new" | tr '\n' ' ')\"). \
A printer that reported no options can justify exactly one entry, the printer-decide one"
  fi
  if printf '%s' "$new" | grep -qE "$CONCRETE_PAPER_RE"; then
    fail "$step" "$key offers a concrete paper value (\"$new\") that this printer never \
reported"
  fi
  pass "$step" "$key is enabled and offers exactly one entry, which reads: \"$new\""
  adb shell input keyevent 4 > /dev/null 2>&1 || true
  sleep 1
}

count_text() {
  # count_text <text>: how many nodes on the current screen contain this text.
  local text="$1" f
  f=$(dump_screen "count")
  grep -F -- "$text" "$f" 2>/dev/null | wc -l | tr -d ' '
}

open_jobs() {
  tap_label open-jobs "الوظائف" "Jobs" "the Jobs section"
  sleep 1
}

open_settings() {
  # Settings sits on the bottom bar or behind the Advanced sections sheet.
  if tap_any "الإعدادات" || tap_any "Settings"; then sleep 1; return 0; fi
  if tap_any "أقسام متقدمة" || tap_any "Advanced sections"; then
    sleep 1
    if tap_any "الإعدادات" || tap_any "Settings"; then sleep 1; return 0; fi
  fi
  fail open-settings "neither the Settings entry nor the Advanced sections sheet could \
be opened"
}

open_capabilities() {
  # open_capabilities <step>: printers list -> this printer -> Capabilities tab.
  local step="$1"
  open_printers
  if ! tap_any "$SIM_HOST"; then
    fail "$step" "the saved printer $SIM_HOST is not on the Printers screen, so its \
capability panel cannot be read"
  fi
  sleep 1
  tap_label "$step" "$L10N_detailsTabCapabilities_ar" "$L10N_detailsTabCapabilities_en" "the Capabilities tab"
  sleep 1
}

assert_percentages_in_range() {
  # assert_percentages_in_range <step> <label>: every "NN%" on screen is 0..100.
  local step="$1" label="$2" f bad
  f=$(screen_selectors "$label")
  if [ ! -s "$f" ]; then
    fail "$step" "could not read the screen to check supply percentages (empty dump)"
  fi
  bad=$(grep -oE '\-?[0-9]+%' "$f" | tr -d '%' | awk '$1<0 || $1>100' | sort -u | head -5 | tr '\n' ' ')
  if [ -n "$bad" ]; then
    fail "$step" "the screen shows a percentage outside 0..100 ($bad): a level above \
capacity or a negative level was printed as a number instead of being clamped or shown \
as unknown"
  fi
  pass "$step" "every percentage on the $label screen is within 0..100"
}

vendor_picture_evidence() {
  # vendor_picture_evidence <step> <key>: keep the device's own record of every image it served.
  #
  # Main, 19:50: the device logs every image request, and that log is the only mechanical answer to
  # "where did the picture on screen come from". /icon.png is the picture the device advertises in
  # printer-icons; /product.png is the larger drawing on the device's own web page. A picture on
  # screen while the device served neither came from the app's assets or the catalogue, which is a
  # different claim from "the device said this about itself" - and it is only catchable if this log
  # survives the run, so nothing here cleans it up.
  #
  # What it records and what it does not: every request line the device logged goes to
  # artifacts/vendor-<key>-image-requests.txt and both counts are printed. A zero for /icon.png is
  # recorded, not judged - the host-side fetch is not in this tree yet, so a zero says the app has
  # not asked the device for its picture, and the capture reader decides what that means. This never
  # claims anything about a picture it cannot see.
  local step="$1" key="$2" out="$ARTIFACTS/vendor-$2-image-requests.txt"
  local icons_n product_n files_n=0
  : > "$out"
  for f in "$ARTIFACTS"/wire/*.jsonl; do
    [ -f "$f" ] || continue
    files_n=$((files_n + 1))
    grep -o '"message": "[^"]*"' "$f" 2>/dev/null | sed 's/^"message": "//; s/"$//' >> "$out" || true
  done
  if [ "$files_n" -eq 0 ]; then
    fail "$step" "the device kept no wire log under $ARTIFACTS/wire, so there is no record of what \
it served and a picture on screen could not be traced to a source"
  fi
  icons_n=$(grep -c 'GET /icon.png' "$out" 2>/dev/null); icons_n=${icons_n:-0}
  product_n=$(grep -c 'GET /product.png' "$out" 2>/dev/null); product_n=${product_n:-0}
  pass "$step" "the device logged $icons_n request(s) for /icon.png (the picture printer-icons \
advertises) and $product_n for /product.png (its own page's drawing), across $files_n wire log \
file(s); every line is in artifacts/vendor-$2-image-requests.txt. A zero is recorded, not judged: \
the host-side fetch is not in this tree, so it says the app has not asked, and nothing here claims \
what the screen shows"
}
