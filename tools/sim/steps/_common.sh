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

# How the last reach went. A failure that says "not on screen" without saying whether the page moved
# sends the reader to the app for a harness fault: printer-sim 49089857247 failed the copies step
# with no drag attempted at all, and its healthy step failed after 24 drags with nothing in the log
# saying whether any of them had moved the page. Counted per reach, reset where the reach starts.
DRAG_TOTAL=0
DRAG_MOVED=0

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
  # _drag_start_y <dump> <fallback> [height]: a y inside the app's scrolling band that no clickable
  # row owns, with the reason it was chosen.
  #
  # Three failures shaped this, each a way to start a drag on something that is not the list:
  #   * run 48202548127 - a fixed 55% landed on the paper-source dropdown and eight drags left the
  #     tree byte-identical, so the start comes from the dump;
  #   * 49100629266 healthy - the gap search required a node taller than 600 px, the app's content on
  #     a 320x640 rig is 560, so the search never ran and 55% (y=352) landed on the Protocol dropdown
  #     at [20,336][300,405];
  #   * the first fix for that - treating the widest non-clickable node as the band - picked the
  #     window decor, because android:id/content is 0,0 to 320,640 and the widest gap then sits above
  #     the first field, inside the status bar and action bar (y=42).
  # So the band is computed explicitly: chrome above, bottom bar below, and gaps searched only
  # between them.
  python3 - "$1" "${2:-0}" "${3:-0}" <<'PY'
import re, sys
path, fallback, height = sys.argv[1], int(sys.argv[2] or 0), int(sys.argv[3] or 0)
rows, chrome, width, tall, bar_top = [], 0, 0, 0, None
NODE = re.compile(r"text='((?:[^'\\]|\\.)*)' desc='((?:[^'\\]|\\.)*)' id='((?:[^'\\]|\\.)*)'"
                  r" clickable=(True|False) bounds=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")
TAB = re.compile(r"tab \d+ of \d+", re.I)
CHROME = ("statusbar", "status_bar", "action_bar", "actionbar", "navigation_bar")
nodes = []
for line in open(path, encoding="utf-8", errors="replace"):
    if line.startswith("#"):
        continue
    m = NODE.search(line)
    if not m:
        continue
    nodes.append((m.group(1), m.group(2), m.group(3), m.group(4) == "True",
                  int(m.group(5)), int(m.group(6)), int(m.group(7)), int(m.group(8))))
# Two passes on purpose: the window size has to be known before a node can be judged a bottom
# bar. A single pass compared each row against the tallest node seen so far, so the first
# clickable row of a full-screen list looked like the tab bar and the band came out empty.
width = max([n[6] for n in nodes] or [0])
tall = max([n[7] for n in nodes] or [0])
for text, desc, ident, clickable, x1, y1, x2, y2 in nodes:
    label = ("%s %s %s" % (text, desc, ident)).lower()
    if any(word in label for word in CHROME):
        chrome = max(chrome, y2)
        continue
    if TAB.search(desc) or (clickable and tall and y2 >= tall - 8 and y1 >= tall // 2
                            and (x2 - x1) * 2 > max(width, 1)):
        bar_top = y1 if bar_top is None else min(bar_top, y1)
        continue
    if clickable:
        rows.append((y1, y2))
def _pad_x():
    # The page's own padding column, for the fallback line only. Nodes are (text, desc, id, clickable,
    # x1, y1, x2, y2): the first three fields are STRINGS, so indexing n[1] and n[2] here compared a
    # description against a width and raised "'>' not supported between instances of 'str' and
    # 'int'" - run 49208258003 threw that three times (04:19:08, 04:23:24, 04:23:39) inside the
    # manual-add form, and every one of those drags silently fell back to the centre of the page.
    lefts = [n[4] for n in nodes if n[4] > 0 and (n[6] - n[4]) > width // 3 and n[5] < height * 0.4]
    if not lefts:
        return max(2, width // 12)
    return max(2, min(lefts) - 6)

height = height or tall
top = chrome
bottom = bar_top if bar_top is not None else height
if bottom - top < 80:
    print("%d %d fallback(band %d..%d is too short)" % (_pad_x(), fallback, top, bottom))
    raise SystemExit(0)
rows = sorted((max(a, top), min(b, bottom)) for a, b in rows if b > top and a < bottom)
merged = []
for a, b in rows:
    if merged and a <= merged[-1][1]:
        merged[-1] = (merged[-1][0], max(merged[-1][1], b))
    else:
        merged.append((a, b))
best = (0, None, None)
edge = top
for a, b in merged:
    if a - edge > best[0]:
        best = (a - edge, (edge + a) // 2, (edge, a))
    edge = max(edge, b)
if bottom - edge > best[0]:
    best = (bottom - edge, (edge + bottom) // 2, (edge, bottom))
if best[1] is None or best[0] < 48:
    print("%d %d fallback(no gap of 48 px inside the band %d..%d)" % (_pad_x(), fallback, top, bottom))
    raise SystemExit(0)
# Name the container the chosen y sits in. A card that is not clickable can still be its own
# scrollable - unverified for the presets card, so it is not assumed either way - and a start point
# inside one is the first thing a reader needs when a drag moves nothing.
inside, inside_area = "", None
for line in open(path, encoding="utf-8", errors="replace"):
    if line.startswith("#"):
        continue
    m = NODE.search(line)
    if not m or m.group(4) == "True":
        continue
    x1, y1, x2, y2 = int(m.group(5)), int(m.group(6)), int(m.group(7)), int(m.group(8))
    if not (y1 < best[1] < y2):
        continue
    area = (x2 - x1) * (y2 - y1)
    if inside_area is None or area < inside_area:
        label = (m.group(1) or m.group(2) or m.group(3)).strip().split("\n")[0][:40]
        if label:
            inside, inside_area = label, area
# Where to start horizontally. A y can sit in a gap between rows and still be inside a card that is
# its own scrollable: the setup screen's Quick presets card spans 136..450 and the widest gap there
# (297..358) is inside it. The page's own padding is outside every card, so the drag starts there
# whenever the card does not span the window.
pad_x = width // 2
for line in open(path, encoding="utf-8", errors="replace"):
    if line.startswith("#"):
        continue
    m = NODE.search(line)
    if not m or m.group(4) == "True":
        continue
    x1, y1, x2, y2 = int(m.group(5)), int(m.group(6)), int(m.group(7)), int(m.group(8))
    if y1 < best[1] < y2 and x1 >= 16 and x1 * 2 < width:
        pad_x = x1 // 2
        break
# The column the drag will actually start in. The page padding is where no card can claim the
# gesture, but on this rig it sits at x=18, inside Android's back-gesture edge (about 20 dp): a
# vertical swipe that starts there is taken as "back" as soon as the page under it does not scroll.
# Run 49208258003 round 2 is that shape - its search walked the confirmation screen, the plan card
# resolved and the page stopped scrolling, and the next drag put the app back on the print setup
# screen, where the remaining looks searched for a control on the wrong screen. So the padding
# column is used only when it is already clear of both edges; otherwise the drag starts at the
# horizontal centre, which no edge gesture claims.
def _neutral_x(gap):
    edge = max(8, width // 5)
    if gap and edge <= gap <= width - edge:
        return gap
    return width // 2
start_x = _neutral_x(pad_x)
print("%d %d gap(%d px in %d..%d, band %d..%d%s%s)"
      % (start_x, best[1], best[0], best[2][0], best[2][1], top, bottom,
         (", inside %r" % inside) if inside else "",
         (", x in the page padding") if start_x == pad_x else
         (", x moved from the padding column %d to the centre: the padding is inside the back-gesture edge" % pad_x)))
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
  # The dump decides where the drag starts and whether it can be measured, so an empty one is not a
  # reason to fall back to the middle of the page: it is a reason to read again. Run 49140686117's
  # forward swipes were all "160 352" - the centre-of-page fallback - while the picker returns 18 382 on
  # the same screen's own dump, so the dumps were empty at drag time; the same empty dumps are why six
  # drags could not be measured at all.
  local attempt
  for attempt in 1 2 3; do
    _selectors_snapshot "$dump" && break
    [ "$attempt" -lt 3 ] && sleep 1
  done
  local y_raw x_from y_from
  y_raw=$(_drag_start_y "$dump" "$((h * pct / 100))" "$h")
  # The picker answers "x y gap(...)", and the explanation is not a number. Reading the first two
  # fields and dropping the rest is the whole point: ${y_raw#* } carried the sentence with the y, so
  # the numeric test below rejected it and every drag fell back to the centre of the page (160 352)
  # while the measured gap was printed beside it. That is why the per-drag records of runs 49153067046
  # and 49159332120 read "still" on drags nobody had started where the picker said.
  read -r x_from y_from _ <<< "$y_raw"
  case "$x_from" in ''|*[!0-9]*) x_from=$((w / 2)) ;; esac
  case "$y_from" in ''|*[!0-9]*) y_from=$((h * pct / 100)); x_from=$((w / 2)) ;; esac
  # The step is smaller than the viewport on purpose. A 900 ms swipe of 192 px still flings: measured on
  # the setup screen at 320x640, the same gesture moves the list 411 px when it starts in the page
  # padding and 205 px when it starts inside the summary card. 411 px is larger than the 404 px list
  # viewport, so two consecutive dumps can straddle the control and never see it - which is a target gap,
  # not a short budget. At 20% the travel is about 230 px, comfortably inside the viewport, so every
  # 128 px of page is looked at.
  local y_to=$((y_from - h * 20 / 100))
  [ "$y_to" -ge 0 ] || y_to=0
  # A slow drag, and it has to change the screen: see _drag_until_moved for the two runs that cost.
  DRAG_HOW="drag (${x_from},${y_from})->(${x_from},${y_to}) on ${w}x${h} [${y_raw}]"
  DRAG_Y="$y_from"
  DRAG_TOTAL=$((DRAG_TOTAL + 1))
  _drag_until_moved "$x_from" "$y_from" "$y_to" && DRAG_MOVED=$((DRAG_MOVED + 1))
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
  local y_raw x_from y_from
  y_raw=$(_drag_start_y "$dump" "$((h * pct / 100))" "$h")
  read -r x_from y_from _ <<< "$y_raw"
  case "$x_from" in ''|*[!0-9]*) x_from=$((w / 2)) ;; esac
  case "$y_from" in ''|*[!0-9]*) y_from=$((h * pct / 100)); x_from=$((w / 2)) ;; esac
  y_to=$((y_from + h * 30 / 100))
  [ "$y_to" -le "$((h - 1))" ] || y_to=$((h - 1))
  DRAG_HOW="drag (${x_from},${y_from})->(${x_from},${y_to}) on ${w}x${h} (toward the start) [${y_raw}]"
  DRAG_Y="$y_from"
  DRAG_TOTAL=$((DRAG_TOTAL + 1))
  _drag_until_moved "$x_from" "$y_from" "$y_to" && DRAG_MOVED=$((DRAG_MOVED + 1))
}

_screen_title() {
  # _screen_title <dump>: the app's own screen title as this dump shows it, or nothing.
  #
  # Every screen this harness drives draws its title in the row after "Back to Home" in tree order
  # ("Print setup", "Print confirmation"). Recorded per look so a search can say which screen it was
  # looking at while it was looking: run 49208258003's round 2 walked twelve frames, and only the
  # artifact kept at the end could show that the last of them was the print SETUP screen - the failure
  # line had no way to say the search had been left on another screen. A diagnostic, never a verdict:
  # an empty answer means the dump had no title row, not that the screen is wrong.
  local dump="$1"
  awk '/Back to Home/{getline; print; exit}' "$dump" 2>/dev/null \
    | sed -n "s/.*desc='\([^']*\)'.*/\1/p"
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
  # One record per round. TAP_RECORD_SUFFIX is set by a scenario that runs several rounds, so a later
  # round cannot erase the record of the one that found the control: run 49208258003's round 1 found
  # Start printing and its per-look record was overwritten by round 2's, which left the report unable
  # to say which frame the control had appeared in.
  local record="${ARTIFACTS:-$PWD}/tap-drags${TAP_RECORD_SUFFIX:-}.tsv" prev="${ARTIFACTS:-$PWD}/ui-tapsearch-prev.selectors.txt"
  local ar="${1:-}" en="${2:-}" frames=0 line move stalled=0 moved=0 max_looks="${TAP_LOOKS_MAX:-24}"
  local title start_title=""
  DRAG_TOTAL=0; DRAG_MOVED=0; TAP_FRAMES=0; TAP_MOVE=unknown; TAP_STOPPED_ON=unknown
  TAP_LEFT_SCREEN=""; TAP_RECORD="$record"
  : > "$record"
  # Every look is recorded, and every drag is measured, because "not on screen" from a frame nobody
  # proved had moved is the sentence that cost two runs: 49153067046 could not tap Start printing on a
  # confirmation screen whose plan card was cut off by the tab bar, and the failure line could not say
  # whether the page had scrolled at all. Same treatment as the copies read.
  # The budget follows the page. Eight flat looks were two short of the confirmation screen's submit
  # control: measured in the app's own widget tree at 320x640, the control needs nine 128 px drags and
  # the page has 1 250 px of scroll extent, and two of the run's seven measured drags read "still"
  # because the plan card builds lazily, so eight drags travelled less than 1 024 px. The walk now
  # keeps dragging while a drag measurably moves the page, leaves on two measured stalls in a row, and
  # stops at a hard cap of 24 forward looks. An unmeasurable drag is not a stall.
  for i in $(seq 1 "$max_looks"); do
    if _selectors_snapshot "$dump"; then
      frames=$((frames + 1))
      title=$(_screen_title "$dump")
      [ -n "$start_title" ] || start_title="$title"
      line=$(grep -m1 -F "${ar:-}" "$dump" 2>/dev/null || true)
      [ -n "$line" ] || line=$(grep -m1 -F "${en:-}" "$dump" 2>/dev/null || true)
      printf 'fwd\t%s\t%s\t%s\t%s\t%s\t%s\n' "$frames" "${line:-<label absent>}" "$DRAG_TOTAL" "${TAP_MOVE}" "$(grep -c . "$dump" 2>/dev/null || echo 0)" "${title:-<no title>}" >> "$record"
      tap_in_dump "$dump" "$@" && { TAP_FRAMES=$frames; TAP_STOPPED_ON=found; return 0; }
      # The screen changed under the search: a drag was taken as a navigation rather than a scroll.
      # That is run 49208258003 round 2 - the confirmation screen became the print setup screen and
      # every look after it went to the wrong screen, reported as an absent control. Stop here, name
      # both screens, and keep the frame it happened on.
      if [ -n "$start_title" ] && [ -n "$title" ] && [ "$title" != "$start_title" ]; then
        TAP_LEFT_SCREEN="${start_title} -> ${title} at frame ${frames}"
        TAP_STOPPED_ON="left the screen"
        TAP_FRAMES=$frames
        cp "$dump" "${ARTIFACTS:-$PWD}/ui-tapfail.selectors.txt" 2>/dev/null || true
        return 1
      fi
      cp "$dump" "$prev" 2>/dev/null || true
    else
      frames=$((frames + 1))
      printf 'fwd\t%s\t<no tree>\t%s\t%s\t0\t<no title>\n' "$frames" "$DRAG_TOTAL" "$TAP_MOVE" >> "$record"
    fi
    # Two stills in a row end the walk only while the page has never moved: a page that has not moved
    # at all is one screenful, and there is nothing below it to find. Once the page has moved, the
    # walk follows it to the cap, because two stills are also what a lazily built list looks like
    # between two cards - run 49170363246 left at frame 4 on exactly that, while the previous run's
    # record shows the same page moving again on the next four drags. A stable node count cannot
    # prove the same content, so nothing here depends on one.
    if [ "$stalled" -ge 2 ] && [ "$moved" -eq 0 ]; then TAP_STOPPED_ON=two-stalls; break; fi
    _scroll_content
    sleep 1
    if _selectors_snapshot "$dump" 2>/dev/null; then
      TAP_MOVE=$(_anchor_move "$prev" "$dump" "${DRAG_Y:-}" "$ar" "$en")
      # The furthest forward frame is kept: the back sweep ends at the top, and a failure whose only
      # dump is the top of the page cannot say how deep the walk got. Run 49159332120 measured forward
      # movement on five of its seven forward drags and left the page still moving at the eighth.
      case "$TAP_MOVE" in
        forward*) cp "$dump" "${ARTIFACTS:-$PWD}/ui-tapfurthest.selectors.txt" 2>/dev/null || true
                  stalled=0; moved=1 ;;
        still*|backward*) stalled=$((stalled + 1)) ;;
      esac
    fi
  done
  [ "$TAP_STOPPED_ON" = "unknown" ] && TAP_STOPPED_ON="cap ($max_looks looks)"
  case "$TAP_MOVE" in forward*) TAP_LEFT_MOVING=1 ;; *) TAP_LEFT_MOVING=0 ;; esac
  back=$(( ${SCROLL_LOOKS:-8} * 2 + 2 ))
  for i in $(seq 1 "$back"); do
    _scroll_content_back
    sleep 1
    if _selectors_snapshot "$dump"; then
      frames=$((frames + 1))
      # Measured here too: the back sweep moves the page as well, and a line that repeats the last
      # forward measurement is a number about a different drag.
      TAP_MOVE=$(_anchor_move "$prev" "$dump" "${DRAG_Y:-}" "$ar" "$en")
      line=$(grep -m1 -F "${ar:-}" "$dump" 2>/dev/null || true)
      [ -n "$line" ] || line=$(grep -m1 -F "${en:-}" "$dump" 2>/dev/null || true)
      printf 'back\t%s\t%s\t%s\t%s\t%s\t%s\n' "$frames" "${line:-<label absent>}" "$DRAG_TOTAL" "$TAP_MOVE" "$(grep -c . "$dump" 2>/dev/null || echo 0)" "$(_screen_title "$dump" || true)" >> "$record"
      tap_in_dump "$dump" "$@" && { TAP_FRAMES=$frames; return 0; }
      cp "$dump" "$prev" 2>/dev/null || true
    fi
  done
  TAP_FRAMES=$frames
  # The dump the search gave up on, kept under its own name: the next step overwrites ui-scrolltap,
  # and a failure whose frame is gone cannot be read afterwards.
  cp "$dump" "${ARTIFACTS:-$PWD}/ui-tapfail.selectors.txt" 2>/dev/null || true
  return 1
}

tap_label_scrolling() {
  # tap_label_scrolling <step> <ar> <en> <what it is>: waits for the control, scrolling the page when
  # it is below the fold, then taps it.
  local step="$1" ar="$2" en="$3" what="$4" looks="${SCROLL_LOOKS:-8}"
  # The frame and the travel are part of the PASS line, not only of the record: a report that says
  # "tapped Start printing" without a frame cannot be compared with the next run's, and round 1 of
  # 49208258003 found the control at a depth its own record no longer carried.
  if [ -n "$en" ]; then
    if tap_scrolling "$ar" "$en"; then pass "$step" "tapped $what in frame ${TAP_FRAMES:-?} after ${DRAG_TOTAL:-?} drag(s) (${DRAG_MOVED:-?} proved movement, last measured ${TAP_MOVE:-unknown}); per-look record: $(basename "${TAP_RECORD:-tap-drags.tsv}")"; return 0; fi
  else
    if tap_scrolling "$ar"; then pass "$step" "tapped $what in frame ${TAP_FRAMES:-?} after ${DRAG_TOTAL:-?} drag(s) (${DRAG_MOVED:-?} proved movement, last measured ${TAP_MOVE:-unknown}); per-look record: $(basename "${TAP_RECORD:-tap-drags.tsv}")"; return 0; fi
  fi
  local left="the forward walk stopped on ${TAP_STOPPED_ON:-unknown}, with the page measured still, so this is not a reach limit"
  [ "${TAP_LEFT_MOVING:-0}" = "1" ] && left="the forward walk stopped on ${TAP_STOPPED_ON:-unknown} while the page was still moving, so the control may be deeper than the ${TAP_LOOKS_MAX:-24}-look cap"
  [ -n "${TAP_LEFT_SCREEN:-}" ] && left="the screen changed under the search (${TAP_LEFT_SCREEN}), so a drag was taken as a navigation rather than a scroll; the walk stopped there instead of searching a screen it did not start on"
  fail "$step" "could not tap $what in ${TAP_FRAMES:-$looks} frame(s) with a measured swipe between them: neither \"$ar\" nor \
\"$en\" is on screen, as text or as a content description; ${DRAG_TOTAL} drag(s) were sent, the last one at ${DRAG_HOW:-none}, and the last measured movement was ${TAP_MOVE:-unknown} - $left. The per-drag record is ${TAP_RECORD:-${ARTIFACTS:-$PWD}/tap-drags.tsv}, the furthest forward frame is ${ARTIFACTS:-$PWD}/ui-tapfurthest.selectors.txt and the frame the search gave up on is ${ARTIFACTS:-$PWD}/ui-tapfail.selectors.txt"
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
  local before="${ARTIFACTS:-$PWD}/ui-reach-before.selectors.txt"
  _selectors_snapshot "$before" || true
  if tap_scrolling "$ar" "$en"; then
    pass "$step" "tapped $what after scrolling it into view (it was below the fold)"
    return 0
  fi
  fail "$step" "could not bring $what into view: neither \"$ar\" nor \"$en\" was on screen as \
text or as a content description within ${TAP_WAIT_SECONDS:-10}s, and the page was then scrolled \
to its end ${SCROLL_LOOKS:-8} times and back toward its start as many again, looking after every \
drag; ${DRAG_TOTAL} drag(s) were sent and ${DRAG_MOVED} of them changed the tree, and the content \
moved $(_scroll_anchor_shift "$before" "${ARTIFACTS:-$PWD}/ui-scrolltap.selectors.txt" "${DRAG_Y:-}"), and the last \
drag was ${DRAG_HOW:-none}. This is not the \
same as the control being absent: it is either inside a list this scroll cannot move, or the app \
does not draw it. \
The screen's own nodes are in ${ARTIFACTS:-$PWD}/ui-scrolltap.selectors.txt"
}

ime_shown() {
  # true | false | empty: is the soft input method on screen right now, from the device's own report.
  # The rig disables the soft IME in preflight (disable_soft_keyboard), so the expected answer here is
  # false and the ESC below has nothing to dismiss. Reading it beats assuming it either way.
  adb shell dumpsys input_method 2>/dev/null | grep -o 'mInputShown=[a-z]*' | head -1 | cut -d= -f2
}


focused_rows() {
  # The nodes the dump says hold focus, as text and description. "The field still has focus" was a
  # guess in every report that said it; the tree carries the fact (ui.py now keeps focused=True|False
  # in the selectors line) and this prints it for the log.
  local dump="${ARTIFACTS:-$PWD}/ui-focus.selectors.txt"
  _selectors_snapshot "$dump" || return 1
  grep -F 'focused=True' "$dump" 2>/dev/null | head -5
}

reach_state() {
  # reach_state <ar> <en>: which of the three states the last dump shows for a label, in words a
  # reader can act on. One word, "missing", has cost two cycles already: it sent the report after
  # 49089857247 to the app for a control the harness never scrolled to.
  reach_state_in "${ARTIFACTS:-$PWD}/ui-scrolltap.selectors.txt" "${1:-}" "${2:-}"
}

reach_state_in() {
  # reach_state_in <dump> <ar> [en]: reach_state on a dump the caller names. Run 49130591482 needed
  # this: the failure line described the last screen, which is the page back at the top after the
  # back sweep, and said "absent" about a copies row that was on the furthest forward screen. The
  # two screens are different evidence and both belong in the sentence.
  local dump="$1" w h
  read -r w h <<< "$(screen_size)"
  [ -s "$dump" ] || { echo "no dump was readable, so its state is unknown"; return 0; }
  python3 - "$dump" "${2:-}" "${3:-}" "${h:-0}" <<'PY'
import re, sys
path, ar, en, height = sys.argv[1], sys.argv[2], sys.argv[3], int(sys.argv[4] or 0)
wants = [w.lower() for w in (ar, en) if w]
rows = []
for line in open(path, encoding="utf-8", errors="replace"):
    if line.startswith("#"):
        continue
    m = re.search(r"text='((?:[^'\\]|\\.)*)' desc='((?:[^'\\]|\\.)*)'", line)
    if not m:
        continue
    label = (m.group(1) + " " + m.group(2)).lower()
    if not any(w in label for w in wants):
        continue
    b = re.search(r"clickable=(True|False) bounds=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", line)
    rows.append((m.group(1), m.group(2), b))
if not rows:
    print("it is absent from the accessibility tree, as text and as a content description")
    raise SystemExit(0)
clickable = [r for r in rows if r[2] and r[2].group(1) == "True"]
if not clickable:
    print("it is in the tree but nothing clickable takes the tap (%d node(s) carry the label)" % len(rows))
    raise SystemExit(0)
b = clickable[0][2]
y1, y2 = int(b.group(3)), int(b.group(5))
if not height:
    # An unread window size is not an inside position. Saying "inside" here would let a tap at a
    # coordinate nobody checked be recorded as a tap that landed on the control.
    print("it is in the tree and clickable, but the window size could not be read, so its position is unknown (bounds y=%d..%d)" % (y1, y2))
elif y2 <= 0 or y1 >= height:
    print("it is in the tree and clickable but outside the %d-pixel window (bounds y=%d..%d)" % (height, y1, y2))
else:
    print("it is in the tree, clickable and inside the window (bounds y=%d..%d of %d)" % (y1, y2, height))
PY
}

reach_control() {
  # reach_control <step> <what> <ar> [en]: tap a control, and scroll to it when the tree does not
  # show it on the first screenful.
  #
  # The defect this closes in one line: tap_any scrolls only when the label is IN the tree and
  # nothing takes the tap. A list child below the fold is not in the tree at all - Flutter publishes
  # semantics for the children the sliver laid out - so tap_any can never scroll to it, and a step
  # built on tap_any alone asks once and fails. That is printer-sim 49089857247's repeat-print: the
  # copies card is an unconditional child of the setup list (print_setup_screen.dart:1130, its label
  # at 1173), and repeat-print.sh:350 was two bare tap_any calls.
  #
  # The scroll is the path every other control already uses (tap_scrolling): up to eight drags toward
  # the end with a fresh dump after each, then up to eighteen back toward the start. The user path and
  # the verdict do not change; a control that cannot be reached still fails the step, and now says
  # which of the three states it was in and whether the page moved at all.
  #
  # Measured progress (49116599255). The search used to count a drag as progress when the dump
  # changed, and to report one net anchor shift at the end. Both are wrong on the setup screen: the
  # walk drags eight times forward and eighteen back, so the net is about zero on a page that moved a
  # long way in between, and a ripple changes the dump without moving anything. So every forward drag
  # is measured on its own against the page's own anchor, and the three outcomes stay apart:
  #   * forward N px - the page moved; the furthest forward screen is kept for the failure line;
  #   * still or backward - measured and not forward: two in a row stop the search, because a page
  #     that is not moving will not start on the ninth drag;
  #   * unknown - no labelled node was in two consecutive dumps, which is what a lazily built list
  #     does when every child swaps out. Unmeasurable is neither a stall nor progress, and it is
  #     reported as its own finding instead of being counted either way.
  # The base budget stays SCROLL_LOOKS drags; up to SCROLL_EXTRA more run only while the last drag
  # measured forward movement. The tap path, the assertions and the wire evidence are untouched.
  local step="$1" what="$2" ar="$3" en="${4:-}" dump i back before
  local cur prev furthest final base extra budget forward stalled unknown move
  dump="${ARTIFACTS:-$PWD}/ui-scrolltap.selectors.txt"
  before="${ARTIFACTS:-$PWD}/ui-reach-before.selectors.txt"
  prev="${ARTIFACTS:-$PWD}/ui-reach-prev.selectors.txt"
  cur="${ARTIFACTS:-$PWD}/ui-reach-after.selectors.txt"
  furthest="${ARTIFACTS:-$PWD}/ui-reach-furthest.selectors.txt"
  final="${ARTIFACTS:-$PWD}/ui-reach-final.selectors.txt"
  DRAG_TOTAL=0; DRAG_MOVED=0; forward=0; stalled=0; unknown=0; REACH_MOVE=""
  # The plain attempt first, but only on a node the dump places inside the window: ui.py taps a
  # matched node's own centre without checking it against the window, so a match whose bounds sit
  # below the screen would be "tapped" at a coordinate that lands on nothing and the step would pass.
  _selectors_snapshot "$dump" || true
  cp "$dump" "$before" 2>/dev/null || true
  cp "$dump" "$prev" 2>/dev/null || true
  cp "$dump" "$furthest" 2>/dev/null || true
  case "$(reach_state "$ar" "$en")" in
    # "nothing clickable" belongs here too: tap_any on a label that no clickable node carries reports a
    # tap that landed on a label and did nothing, which is a false pass. The scroll path is tried
    # instead, and a node that is still only a label after scrolling fails with the honest sentence.
    *"outside the"*|*"absent from"*|*"position is unknown"*|*"nothing clickable"*) : ;;
    *)
      if tap_any "$ar"; then pass "$step" "tapped $what"; return 0; fi
      if [ -n "$en" ] && tap_any "$en"; then pass "$step" "tapped $what"; return 0; fi ;;
  esac
  # The budget has to cover the page, not a guess. Interface measured the device's setup list at about
  # 2 022 px to the paper-size row in a 326 px viewport; at the 128 px step this reach sends, a
  # zero-waste walk needs 16 drags. Base 12 with up to 8 more while the page keeps moving covers that
  # with room, and the search still leaves after two measured stalls or the cap.
  base="${SCROLL_LOOKS:-12}"; extra="${SCROLL_EXTRA:-8}"; budget=$(( base + extra ))
  for i in $(seq 1 "$budget"); do
    if _tap_when_inside "$dump" "$ar" "$en"; then
      pass "$step" "tapped $what after scrolling it into view (it was not on the first screenful)"
      return 0
    fi
    [ "$stalled" -ge 2 ] && break
    # Past the base budget the search continues while the last drag measured forward OR could not be
    # measured at all: an unreadable anchor is not evidence that the page stopped, and 49130591482
    # stopped 1 000 px short of the paper control because three unmeasurable drags in a row ended it.
    if [ "$i" -gt "$base" ]; then
      case "${REACH_MOVE%% *}" in still|backward) break ;; esac
    fi
    _scroll_content
    sleep 1
    if _selectors_snapshot "$cur"; then
      move=$(_anchor_move "$prev" "$cur" "${DRAG_Y:-}" "$ar" "$en")
      REACH_MOVE="$move"
      # One line per drag, kept in the artifacts: drag number, what the anchor measured, and the
      # gesture that was sent. Run 49140686117 needed this and did not have it - the summary said
      # 565 px across the search, and whether that is a swallowed gesture or a short page could only be
      # guessed at, because nothing recorded the individual steps.
      printf '%s\tdrag %s\t%s\t%s\n' "$step" "$i" "$move" "${DRAG_HOW:-none}" \
        >> "${ARTIFACTS:-$PWD}/reach-drags.tsv" 2>/dev/null || true
      case "$move" in
        forward*) forward=$(( forward + ${move#forward } )); stalled=0
                  cp "$cur" "$furthest" 2>/dev/null || true ;;
        still*|backward*) stalled=$(( stalled + 1 )) ;;
        *) unknown=$(( unknown + 1 )) ;;
      esac
      cp "$cur" "$prev" 2>/dev/null || true
      cp "$cur" "$dump" 2>/dev/null || true
    else
      unknown=$(( unknown + 1 ))
    fi
  done
  if _tap_when_inside "$dump" "$ar" "$en"; then
    pass "$step" "tapped $what after scrolling it into view (it was not on the first screenful)"
    return 0
  fi
  back=$(( ${SCROLL_LOOKS:-8} * 2 + 2 ))
  for i in $(seq 1 "$back"); do
    _scroll_content_back
    sleep 1
    if _tap_when_inside "$dump" "$ar" "$en"; then
      pass "$step" "tapped $what after scrolling back toward the start"
      return 0
    fi
  done
  cp "$dump" "$final" 2>/dev/null || true
  # No net-shift figure here: this dump is the one after the back sweep, so a page that moved a long
  # way forward and came back nets to +0 px and the sentence contradicted the search's own numbers.
  # The per-drag movement below is the measurement; this line only says where the search ended.
  fail "$step" "could not reach $what: at the furthest forward screen, $(reach_state_in "$furthest" "$ar" "$en"); at the last screen, $(reach_state_in "$final" "$ar" "$en"); ${DRAG_TOTAL} drag(s) were sent and ${DRAG_MOVED} of them changed the tree, with the last drag at ${DRAG_HOW:-none}. $(_reach_movement_sentence "$forward" "$stalled" "$unknown" "$furthest") The tree reports only what is in it: a node that is not there was not built at any offset the search reached, which is not the same as the app never building it - a lazily built list builds what it shows, and the furthest forward screen kept above is the evidence to read. The screen's own nodes are in $dump"
}

_anchor_move() {
  # _anchor_move <before> <after> [start-y] [target-ar] [target-en]: "forward <n>", "still",
  # "backward <n>" or "unknown", from the page's own anchor. An unmeasurable page is never reported
  # as progress or as a stall.
  local out num
  out=$(_scroll_anchor_shift "$1" "$2" "${3:-}" "${4:-}" "${5:-}")
  case "$out" in
    unknown*) printf 'unknown'; return 0 ;;
    -*) num=${out%% *}; num=${num#-}
        [ "$num" -gt 0 ] && printf 'forward %s' "$num" || printf 'still' ;;
    +*) num=${out%% *}; num=${num#+}
        [ "$num" -gt 0 ] && printf 'backward %s' "$num" || printf 'still' ;;
    *) printf 'unknown' ;;
  esac
}

_reach_movement_sentence() {
  # _reach_movement_sentence <forward-px> <stalls> <unmeasured> <furthest-dump>: what the forward
  # search measured. Three different findings, said differently.
  local forward="$1" stalled="$2" unknown="$3" furthest="$4"
  if [ "$forward" -gt 0 ]; then
    printf 'The page did move: %s px forward at most across the search, with %s drag(s) that moved it not at all and %s that could not be measured; the furthest forward screen is kept at %s.' \
      "$forward" "$stalled" "$unknown" "$furthest"
  elif [ "$unknown" -gt 0 ]; then
    printf 'The movement of the page could not be measured: %s drag(s) had no labelled node in both consecutive dumps, and %s measured drag(s) moved it not at all; the last screen is kept at %s.' \
      "$unknown" "$stalled" "$furthest"
  else
    printf 'The page did not move at all across %s measured drag(s), so the search never brought the control into the window; the screen is kept at %s.' \
      "$stalled" "$furthest"
  fi
}

_tap_when_inside() {
  # _tap_when_inside <dump> <ar> [en]: tap the label only when this dump puts it inside the window and
  # nothing is drawn over it, so a match below the screen - or under the pinned footer - can never be
  # recorded as a tap that happened.
  #
  # The footer is why the window is not enough. The setup screen pins Back and Confirm printing over the
  # bottom of the list (print_setup_screen.dart), and ui.py taps a matched node's own centre without
  # asking what is on top of it. A settings row scrolled under that row is inside the window, is
  # clickable, passes reach_state, and a tap at its centre lands on Confirm printing instead: a print
  # submitted by a harness that meant to set copies. So the tap point has to be uncovered as well as
  # inside, and a covered match is not a tap - the search scrolls on until the row clears the footer.
  local dump="$1" ar="$2" en="${3:-}" state cover
  _selectors_snapshot "$dump" || return 1
  state=$(reach_state "$ar" "$en")
  case "$state" in
    *"in the tree, clickable and inside the window"*) : ;;
    *) return 1 ;;
  esac
  cover=$(_tap_point_cover "$dump" "$ar" "$en")
  case "$cover" in
    # Withheld is not success: the caller must scroll on. Returning 0 here would record a tap that
    # never happened and pass a step on a print it did not make.
    covered*) DRAG_HOW="${DRAG_HOW:-none} [tap withheld: $cover]"; return 1 ;;
    *) if [ -n "$en" ]; then tap_in_dump "$dump" "$ar" "$en"; else tap_in_dump "$dump" "$ar"; fi ;;
  esac
}

_tap_point_cover() {
  # _tap_point_cover <dump> <ar> [en]: "uncovered", "covered by <desc>" or "no-match", for the node the
  # tap would land on. A node drawn later in the dump is drawn on top of an earlier one, so a later
  # clickable node whose bounds hold the match's centre is what the finger would actually hit.
  python3 - "$1" "${2:-}" "${3:-}" <<'PYCOVER'
import re, sys
path, ar, en = sys.argv[1], sys.argv[2], sys.argv[3] if len(sys.argv) > 3 else ""
NODE = re.compile(r"text='((?:[^'\\]|\\.)*)' desc='((?:[^'\\]|\\.)*)' id='((?:[^'\\]|\\.)*)'"
                  r" clickable=(True|False) bounds=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")
nodes = []
try:
    for line in open(path, encoding="utf-8", errors="replace"):
        if line.startswith("#"):
            continue
        m = NODE.search(line)
        if m:
            nodes.append({"text": m.group(1), "desc": m.group(2), "clickable": m.group(4) == "True",
                          "l": int(m.group(5)), "t": int(m.group(6)),
                          "r": int(m.group(7)), "b": int(m.group(8))})
except OSError:
    print("no-match"); sys.exit(0)
def label(n):
    return (n["desc"] or n["text"]).replace("\\n", " ")
target = None
for i, n in enumerate(nodes):
    if not n["clickable"]:
        continue
    if (ar and ar in n["desc"]) or (ar and ar in n["text"]) or (en and en in n["desc"]) or (en and en in n["text"]):
        target = i
        break
if target is None:
    print("no-match"); sys.exit(0)
t = nodes[target]
cx, cy = (t["l"] + t["r"]) // 2, (t["t"] + t["b"]) // 2
for n in nodes[target + 1:]:
    if not n["clickable"]:
        continue
    if n["l"] <= cx <= n["r"] and n["t"] <= cy <= n["b"]:
        print("covered by " + (label(n)[:40] or "<unlabelled>"))
        sys.exit(0)
print("uncovered")
PYCOVER
}

_scroll_anchor_shift() {
  # _scroll_anchor_shift <dump-before> <dump-after> [start-y] [target-ar] [target-en]: how far the
  # page's own content moved, in pixels, named by a node both dumps carry - the row being looked for
  # when it is in both, otherwise the content node that moved most.
  #
  # "The tree changed" is not "the list moved": a ripple, a snackbar, a tab highlight or a focused
  # field all change the dump while the content stays where it was, which is what 49100629266's
  # repeat-print reported as "7 of them changed the tree".
  #
  # What may be an anchor is the narrow part, and it took three corrections:
  #   * navigation chrome never is - "Back to Home" and the tab labels sit outside the scrolling
  #     content and do not move when it does, so measuring them reports 0 px on a page that scrolled;
  #   * a node inside whatever the drag started in never is - on the setup screen the Quick presets
  #     card spans 136..450, and a row inside it moves with the card's own list, not with the page;
  #   * so the anchor is a shared, labelled node outside both, and when none is left the answer is
  #     "unknown" rather than a number from the wrong node.
  local before="$1" after="$2" start_y="${3:-}" tgt_ar="${4:-}" tgt_en="${5:-}"
  if [ ! -s "$before" ] || [ ! -s "$after" ]; then
    printf 'unknown (one of the two dumps is missing)'
    return 0
  fi
  python3 - "$before" "$after" "$start_y" "$tgt_ar" "$tgt_en" <<'ANCHOR'
import re, sys

TAB = re.compile(r"tab \d+ of \d+", re.I)
# "Back to home" is the header row; a bare "Back" on these screens is a content button, so it is not
# in this list - putting it here made the header band reach 538 px and swallowed the whole page.
NAV = ("back to home", "dismiss", "scrim")


def rows(path):
    """label -> (y1, y2, clickable), first occurrence wins."""
    seen = {}
    for line in open(path, encoding="utf-8", errors="replace"):
        if line.startswith("#"):
            continue
        m = re.search(r"text='((?:[^'\\]|\\.)*)' desc='((?:[^'\\]|\\.)*)'"
                      r".*clickable=(True|False) bounds=\[(-?\d+),(-?\d+)\]\[-?\d+,(-?\d+)\]", line)
        if not m:
            continue
        label = (m.group(1) or m.group(2)).strip()
        if not label or label in seen:
            continue
        # groups: 1 text, 2 desc, 3 clickable, 4 x1, 5 y1, 6 y2 - the band is 5..6
        seen[label] = (int(m.group(5)), int(m.group(6)), m.group(3) == "True")
    return seen


a, b = rows(sys.argv[1]), rows(sys.argv[2])
start_y = int(sys.argv[3]) if len(sys.argv) > 3 and sys.argv[3].isdigit() else None

container = None
if start_y is not None:
    area = None
    for y1, y2, clickable in a.values():
        if clickable or not (y1 <= start_y <= y2):
            continue
        if area is None or (y2 - y1) < area:
            area, container = (y2 - y1), (y1, y2)


def excluded(entry):
    y1, y2, _ = entry
    if y1 in NAV:
        return True
    if container and container[0] <= y1 and y2 <= container[1]:
        return True
    return False


# The header band is chrome too: the back row and the screen title sit below the action bar and
# above the first content, and they do not move with the page. Everything at or above the lowest
# navigation row's bottom edge is out.
chrome_bottom = max([y2 for k, (y1, y2, _) in a.items() if k.strip().lower() in NAV] or [0])

shared = [k for k in a if k in b]
if not shared:
    print("unknown (no node is in both dumps)")
    raise SystemExit(0)
# An anchor is a labelled node that kept its own height between the two dumps. Flutter clamps a
# semantics node's rect to the visible clip, so a card taller than the viewport reports a rect pinned
# to the screen edge: its top does not move when the content does, and its height changes between two
# offsets. That is why 49140686117 read +0 px on every pair - every candidate it had was a clamped
# card, the fixed header, or the summary strip, and none of them can show movement. A node whose own
# height is the same in both dumps moved by exactly its dy.
usable = []
for k in shared:
    y1, y2, _ = a[k]
    if k.strip().lower() in NAV or TAB.search(k):
        continue
    # A pinned footer button sits outside the scrolling list too: on print setup "Back" and "Confirm
    # printing" stay put while the page moves, so counting them reports 0 px on a page that scrolled.
    if a[k][2]:
        continue
    if (y2 - y1) != (b[k][1] - b[k][0]):
        continue
    usable.append((k, b[k][0] - a[k][0]))
if not usable:
    print("unknown (no node kept its height across the two dumps: %d shared node(s), all chrome, "
          "pinned, or clamped by the viewport edge)" % len(shared))
    raise SystemExit(0)
best = max(usable, key=lambda kv: abs(kv[1]))
others = [k for k, d in usable if k != best[0]]
print("%+d px (anchor %r, %d outer candidate(s)%s)"
      % (best[1], best[0][:40], len(usable),
         (", also " + ", ".join(repr(k[:24]) for k in others[:2])) if others else ""))
ANCHOR
}

preflight_drag_and_stop() {
  # preflight_drag_and_stop <name> <target-ar> <target-en> <screen-ar> <screen-en>
  #
  # The one-drag diagnostic, run from inside the real scenario at a gated cut point: the walk has
  # navigated to the screen the failing reach needs, and this sends exactly one drag from the point
  # the picker chooses, records what moved, and stops the run. It never taps, never prints, never
  # sends anything: one `adb shell input swipe` and dumps.
  #
  # Why a cut point in the real scenario and not a mini-walk of its own: the navigation to Manual add
  # and to print setup IS the thing that failed, and a copy of it drifts. 49107592930 ran a separate
  # script, stood on the home screen, and measured nothing while both jobs reported success.
  local name="$1" target_ar="$2" target_en="$3" screen_ar="$4" screen_en="$5"
  local dump="${ARTIFACTS:-$PWD}/preflight-before.selectors.txt" chosen x y y_to before after shift state
  _selectors_snapshot "$dump" || { echo "preflight: the tree could not be read"; exit 6; }
  if grep -qF "$screen_ar" "$dump" 2>/dev/null || grep -qiF "$screen_en" "$dump" 2>/dev/null; then
    state="expected ($screen_en)"
  else
    state="not the expected screen"
    echo "preflight: NOT on the expected screen - neither \"$screen_ar\" nor \"$screen_en\" is in the tree"
    printf 'scenario: %s\nscreen: %s\nswipes: 0\nanchor: none\ntarget: unknown\n' \
      "${SIM_SCENARIO:-?}" "$state" > "${ARTIFACTS:-$PWD}/preflight-report.txt"
    exit 3
  fi
  chosen=$(_drag_start_y "$dump" 0 0)
  x=$(printf '%s' "$chosen" | awk '{print $1}'); y=$(printf '%s' "$chosen" | awk '{print $2}')
  case "$x$y" in
    *[!0-9]*) echo "preflight: the picker gave no numeric point: $chosen"; exit 4 ;;
  esac
  echo "preflight[$name]: screen=$state start=x$x y$y picker=$chosen"
  before="$dump"; after="${ARTIFACTS:-$PWD}/preflight-after.selectors.txt"
  y_to=$((y - 192)); [ "$y_to" -ge 8 ] || y_to=8
  echo "preflight[$name]: one drag x=$x y=$y -> $y_to"
  adb shell input swipe "$x" "$y" "$x" "$y_to" 900 > /dev/null 2>&1 || true
  sleep 1
  _selectors_snapshot "$after" || true
  shift=$(_scroll_anchor_shift "$before" "$after" "$y")
  if grep -qF "$target_ar" "$after" 2>/dev/null || grep -qiF "$target_en" "$after" 2>/dev/null; then
    tstate="in the tree after one drag"
  else
    tstate="absent after one drag"
  fi
  echo "preflight[$name]: outer anchor moved $shift; target $tstate"
  printf 'scenario: %s\nscreen: %s\nstart: x=%s y=%s\nswipes: 1\nanchor: %s\ntarget: %s\n' \
    "${SIM_SCENARIO:-?}" "$state" "$x" "$y" "$shift" "$tstate" > "${ARTIFACTS:-$PWD}/preflight-report.txt"
  echo "preflight[$name]: report written; stopping before the reach"
  exit 0
}

_require_add_form() {
  # _require_add_form <step>: say whether the walk is standing on the Manual add form, and when it is
  # not, fail naming the screen it is on instead of reporting a button that is "not on screen".
  #
  # 49100629266 spent eight rows on "could not bring Test connection into view" while its own last
  # screenshot was the add form, and telling "the button is below the fold" from "the walk is on
  # another screen" meant reading dumps by hand. Three reads, because a dump taken during a
  # transition is not a screen.
  local step="$1" dump="${ARTIFACTS:-$PWD}/ui-addform.selectors.txt" i nodes
  for i in 1 2 3; do
    _selectors_snapshot "$dump" || true
    if grep -qF "IP أو Hostname" "$dump" 2>/dev/null || grep -qF "IP or hostname" "$dump" 2>/dev/null; then
      return 0
    fi
    sleep 1
  done
  nodes=$(sed -n '2,12p' "$dump" 2>/dev/null | tr '\n' ' ')
  fail "$step" "not on the Manual add form: none of its field labels (\"IP أو Hostname\" / \
\"IP or hostname\") is in the tree after three reads, so a Test connection that cannot be found here is \
a missing screen rather than a control below the fold. The screen's own nodes are in \
$dump -- ${nodes:-unavailable}"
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
      NETWORK_CONFIRMED=1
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
      PLAINTEXT_ALLOWED=1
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
  # No dismissal key is pressed here, and none is needed.
  #
  # This used to send ESC unconditionally to close the keyboard. hide_keyboard already refuses to
  # press a key for the same reason: BACK closed this form in run 72 and ESC left the app for the
  # launcher in run 73. The gate that replaced it was worse than the key - on printer-sim 49096949293
  # both scenarios stopped at this line, because `dumpsys activity activities` carries no
  # mResumedActivity on that image and the gate read "unreadable" as "the app is gone" and blocked a
  # walk that was standing on the form the whole time. A harness must not trade a missing observation
  # for a stopped scenario.
  #
  # So: say what the device reports, press nothing, and let the walk continue into the screen
  # confirmation it already had. If the IME is up and covers the next control, that is a reachability
  # fact for fill_field and the reach helpers to report as itself, not something a key should paper
  # over. No telemetry is consulted to decide whether to proceed - it is logged, and nothing else.
  local ime focus
  ime=$(ime_shown)
  focus=$(focused_rows | tr '\n' ' ')
  echo "  ime at the name step: ${ime:-unreadable}; focused node(s): ${focus:-none}; no dismissal key is sent" >&2
  sleep 1
}

test_connection() {
  # test_connection <step>: runs the probe and returns once a verdict is on screen.
  # 0 responds, 1 does not respond, 2 probe unavailable on this build.
  local step="$1" i f
  # The screen is proved before the button is looked for, so a walk standing somewhere else says so
  # instead of reporting a missing control. What the probe asserts is untouched below.
  _require_add_form "$step"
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
  #
  # Diagnostic mode must never reach a print. If the cut point did not fire before this point, the run
  # is misconfigured - a token that does not match this scenario, or a mode set with no token - and the
  # honest outcome is to stop here rather than submit a job the diagnostic never asked for.
  if [ "${PREFLIGHT_MODE:-}" = "1" ]; then
    echo "preflight: diagnostic mode reached the print flow with PREFLIGHT_STOP='${PREFLIGHT_STOP:-}' - refusing to submit"
    exit 8
  fi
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
  # Two gates stand between this tap and the wire, and both are questions a person answers on a
  # screen: 42.3 asks whether this network is trusted, 22.1 asks whether a document may travel to this
  # printer unencrypted. A scenario that never answers them reaches the tap and is refused by the app -
  # run 49199915041 tapped Start printing and got "IPP Print-Job failed: This network is not confirmed
  # as trusted ... [code=NETWORK_NOT_CONFIRMED]", with zero Print-Job at the printer. The answers are
  # given here, once, through the app's own repository calls, so every scenario that submits meets the
  # same two questions a person meets. A scenario that already answered them (job.sh, at its seed) is
  # not asked twice.
  if [ "${NETWORK_CONFIRMED:-0}" != "1" ]; then
    confirm_network_without_the_form "$step" || return 1
  fi
  if [ "${PLAINTEXT_ALLOWED:-0}" != "1" ]; then
    allow_plaintext_without_the_form "$step" || return 1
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
