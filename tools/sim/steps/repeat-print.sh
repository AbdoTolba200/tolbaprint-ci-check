#!/usr/bin/env bash
# repeat-print - the same file, the same settings, a copy count, sent three times in a row.
#
# The owner's instruction, 14:15 Dec 11: send a file with a copy count and settings repeatedly -
# once, twice, three times. This is the repeated-send half of that, written to be run on the
# FINISHED build only.
#
# Scope, stated because the app owns copies differently per transport: this scenario is IPP ONLY,
# against a fixture that ADVERTISES copies support 1..99 (printer_model.py:430 emits
# copies-supported as a range). The app sends one Print-Job carrying copies=N when the printer
# reports support for N, and splits into per-copy single-copy jobs only when a reported range
# EXCLUDES the request (TransportOwnership.kt:424-450, ippCopiesDecision). So with this fixture
# "exactly one Print-Job per round, carrying copies=2" is the expected shape - and a per-copy split
# here is recorded as BLOCKED for a human read, never as a pass and never as a FAIL, because the
# same split is correct against a printer that reports no support. RAW 9100, USB and Bluetooth
# repeat the framed payload with @PJL SET COPIES=1, and LPD sends one job per copy; none of those
# transports is driven here and none of their shapes may be judged by this file.
#
# What is asserted, and against what:
#   * the printer's own Print-Job count goes up by exactly one per submission - the device's count,
#     not the app's opinion that it sent;
#   * the printer's own sheet and impression counters are read after each submission and recorded
#     verbatim, and the three jobs are asserted equal to each other because the same settings were
#     sent three times. The absolute sheets per job depends on how the app expresses a copy count on
#     the wire (one sheet with copies=2, or two sheets), which is the app's business and not
#     something this file may invent: unreadable counters record BLOCKED, never a pass;
#   * the app's own history is recorded beside the device's count, and a disagreement between them
#     is the finding.
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
: "${LIB:=$HERE/../lib.sh}"; : "${UI:=$HERE/../ui.py}"; : "${ARTIFACTS:=$PWD}"
: "${ADB:=adb}"; : "${SIM_HOST:=127.0.0.1}"; : "${SIM_PORT:=631}"
: "${SIM_CONTROL_PORT:=18631}"; : "${COPIES:=2}"; : "${ROUNDS:=3}"
: "${CAPTURE_DIR:=}"
: "${SERIAL:=$(timeout 10 "$ADB" get-serialno 2>/dev/null | tr -d '\r\n')}"
export ARTIFACTS UI ADB SERIAL SIM_CONTROL_PORT
mkdir -p "$ARTIFACTS"
. "$LIB"; . "$HERE/_common.sh"
# Three visually distinct pages (PAGE ONE / TWO / THREE). A one-page fixture makes an order claim
# vacuous: any permutation of one page is the same document.
FIXTURE_PDF="${FIXTURE_PDF:-$HERE/../fixtures/repeat-print-3page.pdf}"

STEP=repeat-print

a11y_names() {
  # a11y_names <key>: the app's own spoken name for a control, both languages, read from the table the
  # app draws it from. The harness reads it rather than copying it: a renamed control then fails here,
  # loudly, instead of matching nothing on the device and being reported as an absent control.
  python3 - "${A11Y_SRC:-$HERE/../../../flutter_ui/lib/src/widgets/a11y_labels.dart}" "$1" <<'PY_NAMES'
import re, sys
src, key = sys.argv[1], sys.argv[2]
table = open(src, encoding="utf-8").read()
m = re.search(r"'" + re.escape(key) + r"':\s*\[\s*'([^']*)'\s*,\s*'([^']*)'", table)
if not m:
    raise SystemExit(3)
print(m.group(1) + "\t" + m.group(2))
PY_NAMES
}

copies_row_line() {
  # copies_row_line <dump>: the row's own selector line, or nothing when no node on the screen carries
  # the word Copies. The row is one node whose description begins with the value: "1, Copies\nCopies".
  grep -m1 "Copies" "$1" 2>/dev/null | grep -F "desc='" || return 1
}

copies_row_visible_in() {
  # copies_row_visible_in <dump>: 0 only when the row is in the dump AND wholly inside the page band.
  # In the tree is not on the screen: a row clipped by the app bar or the tab bar is in the tree, reads
  # as present to a text test, and is exactly the frame a person cannot see. Same distinction the reach
  # control already makes for a tappable label.
  local dump="$1" line bounds x1 y1 x2 y2 h
  line=$(copies_row_line "$dump") || return 1
  bounds=$(printf '%s' "$line" | sed -n "s/.*bounds=\[\([-0-9]*\),\([-0-9]*\)\]\[\([-0-9]*\),\([-0-9]*\)\].*/\1 \2 \3 \4/p")
  [ -n "$bounds" ] || return 1
  read -r x1 y1 x2 y2 <<< "$bounds"
  h=$(screen_size 2>/dev/null | awk '{print $2}')
  case "${h:-}" in ''|*[!0-9]*) h=640 ;; esac
  [ "$y1" -ge 80 ] && [ "$y2" -le "$((h - 80))" ] && [ "$((y2 - y1))" -ge 20 ]
}

reveal_copies_row() {
  # reveal_copies_row <round>: bring the copies row onto the screen, or say which frames it was missing
  # from and what the drags did.
  #
  # Run 49147985737 read the setup screen's first frame once, found no node named Copies in it, and
  # called that an absent row. The setup list is longer than a 320x640 fold - the copies value sits
  # around content y 922 with a ~324 px list viewport - so the row was below the fold, not absent, and
  # the step concluded a screen defect from the top of the page. Look, drag, look again, and keep a
  # per-drag record so the next report can say which frame the read came from.
  local round="$1" dump="${ARTIFACTS:-$PWD}/ui-copies-reveal.selectors.txt" i frames=0 line
  local record="${COPIES_DRAGS:-${ARTIFACTS:-$PWD}/copies-drags.tsv}"
  : > "$record"
  DRAG_TOTAL=0; DRAG_MOVED=0
  for i in $(seq 1 $(( ${SCROLL_LOOKS:-12} + ${SCROLL_EXTRA:-8} ))); do
    if _selectors_snapshot "$dump"; then
      frames=$((frames + 1))
      line=$(copies_row_line "$dump" || true)
      printf 'fwd\t%s\t%s\t%s\t%s\n' "$i" "${line:-<no Copies node>}" "${DRAG_TOTAL}" "${DRAG_MOVED}" >> "$record"
      if copies_row_visible_in "$dump"; then
        pass "$STEP-r$round-copies-row-frame" "round ${round}: the copies row is on the screen in frame ${frames}, after ${DRAG_TOTAL} drag(s) of which ${DRAG_MOVED} proved movement (${line})"
        return 0
      fi
    else
      printf 'fwd\t%s\t<no tree>\t%s\t%s\n' "$i" "${DRAG_TOTAL}" "${DRAG_MOVED}" >> "$record"
    fi
    _scroll_content
    sleep 1
  done
  # The app scrolls its own page too (Scrollable.ensureVisible after a probe answer), so a row can be
  # above where the search started. Walk back past the start before calling it absent.
  for i in $(seq 1 $(( ${SCROLL_LOOKS:-12} + 2 ))); do
    _scroll_content_back
    sleep 1
    if _selectors_snapshot "$dump"; then
      frames=$((frames + 1))
      line=$(copies_row_line "$dump" || true)
      printf 'back\t%s\t%s\t%s\t%s\n' "$i" "${line:-<no Copies node>}" "$DRAG_TOTAL" "$DRAG_MOVED" >> "$record"
      if copies_row_visible_in "$dump"; then
        pass "$STEP-r$round-copies-row-frame" "round ${round}: the copies row is on the screen in frame ${frames}, after walking back ${i} time(s) (${line})"
        return 0
      fi
    fi
  done
  fail "$STEP" "round ${round}: the copies row was not on the screen in any of ${frames} frame(s) after ${DRAG_TOTAL} drag(s), ${DRAG_MOVED} of which proved movement; the last frame carried no node named Copies, so the count is unverified and nothing is submitted (per-drag record: $(basename "$record"))"
}

copies_row_value() {
  # copies_row_value: the number the copies row shows right now, or nothing when it cannot be read.
  # The row is one node whose description begins with the value: "1, Copies\nCopies".
  local dump="${ARTIFACTS:-$PWD}/ui-copies-read.selectors.txt" line
  _selectors_snapshot "$dump" || return 1
  line=$(grep -m1 "Copies" "$dump" 2>/dev/null)
  [ -n "$line" ] || return 1
  printf '%s' "$line" | sed -n "s/.*desc='\([0-9][0-9]*\),.*/\1/p"
}

set_copies_exact() {
  # set_copies_exact <target> <round>: step the copies control to exactly <target> and read it back.
  #
  # This replaces typing into the row. The row is a value label, not a field: it takes no text input,
  # and what it carries is a name and a number. The controls that change it are the two stepper
  # buttons, and since 0153 each carries its own localized name ("زيادة النسخ" / "More copies" and
  # "تقليل النسخ" / "Fewer copies"). So the harness taps a named control, reads the row back, and fails
  # closed if the number it asked for is not the number the row shows: nothing is submitted on an
  # unverified count.
  local target="$1" round="$2" tries=0 cur
  # Resolved here, not at the top of the file: the top of the file runs before a11y_names is defined,
  # and the first device run (49140686117) failed exactly there - the lookup read nothing and the step
  # refused to submit, which is the right refusal for the wrong reason.
  if [ -z "${COPIES_MORE_AR:-}" ] || [ -z "${COPIES_MORE_EN:-}" ]; then
    _copies_names=$(a11y_names moreCopies 2>/dev/null) || _copies_names=""
    COPIES_MORE_AR=$(printf '%s' "${_copies_names%%	*}")
    COPIES_MORE_EN=$(printf '%s' "${_copies_names##*	}")
    _copies_names=$(a11y_names fewerCopies 2>/dev/null) || _copies_names=""
    COPIES_FEWER_AR=$(printf '%s' "${_copies_names%%	*}")
    COPIES_FEWER_EN=$(printf '%s' "${_copies_names##*	}")
  fi
  if [ -z "$COPIES_MORE_AR" ] || [ -z "$COPIES_MORE_EN" ]; then
    fail "$STEP" "round ${round}: the copies buttons' own names could not be read from a11y_labels.dart (key moreCopies), so the stepper cannot be tapped by name and nothing is submitted"
  fi
  # Run 49147985737 read the setup screen's first frame once and called an off-screen row an absent one.
  # Bring it onto the screen first, and fail - naming the frames and the drags - only if it is in none.
  reveal_copies_row "$round" || return 1
  while [ "$tries" -lt 6 ]; do
    if ! cur=$(copies_row_value) || [ -z "$cur" ]; then
      fail "$STEP" "round ${round}: the copies row stopped being readable after ${tries} step(s), so the count is unverified and nothing is submitted"
    fi
    if [ "$cur" = "$target" ]; then
      pass "$STEP-r$round-copies-set" "round ${round}: the copies row reads ${cur}, which is the count this round submits"
      return 0
    fi
    if [ "$cur" -lt "$target" ]; then
      reach_control "$STEP" "the more-copies button (round ${round}, step $((tries + 1)))" "$COPIES_MORE_AR" "$COPIES_MORE_EN" || return 1
    else
      reach_control "$STEP" "the fewer-copies button (round ${round}, step $((tries + 1)))" "$COPIES_FEWER_AR" "$COPIES_FEWER_EN" || return 1
    fi
    sleep 1
    tries=$((tries + 1))
  done
  cur=$(copies_row_value)
  fail "$STEP" "round ${round}: the copies row reads ${cur:-nothing} after ${tries} step(s) and this round needs ${target}, so the count is unverified and nothing is submitted"
}

copy_evidence() {
  # copy_evidence <expected-print-job-index>: what the printer was handed for one round, read off
  # its own capture. Prints one line of key=value, or nothing when the capture cannot answer.
  #
  # The round is bound to a specific capture by index, and the caller requires exactly one new
  # Print-Job capture per round, so a capture from another submission cannot be read as this
  # round's evidence.
  python3 - "$CAPTURE_DIR" "$1" "$FIXTURE_PDF" "$COPIES" <<'PY'
import hashlib, json, os, re, sys
capture, index, fixture, copies = sys.argv[1], int(sys.argv[2]), sys.argv[3], int(sys.argv[4])
if not capture or not os.path.isdir(capture):
    print("")
    raise SystemExit(0)
ipp = os.path.join(capture, "ipp")
jobs = sorted(n for n in os.listdir(ipp) if n.endswith("-Print-Job.json")) if os.path.isdir(ipp) else []
if len(jobs) < index:
    print("")
    raise SystemExit(0)
with open(os.path.join(ipp, jobs[index - 1]), encoding="utf-8") as handle:
    entry = json.load(handle)
# Filter by the parsed operation, not only by the file name: a capture of another IPP operation must
# never be read as this round's Print-Job.
if entry.get("operation") != "Print-Job":
    print("")
    raise SystemExit(0)
# Where the capture keeps the attributes the app sent: split into the operation's and the job's,
# under "request". Reading a top-level "attributes" key found nothing at all, so run 49218063689's
# round 1 printed copies= and media= empty while the capture held copies=2 and
# media=iso_a4_210x297mm under request.job_attributes - and the round failed on evidence that was
# sitting in the file it had just opened. The flat and list-of-lists shapes are kept for another
# writer's capture; an unknown shape stays empty, which the caller reports rather than passing.
request = entry.get("request") or {}
attrs = {}
for group in ("operation_attributes", "job_attributes"):
    part = request.get(group)
    if isinstance(part, dict):
        attrs.update(part)
if not attrs:
    raw = entry.get("attributes")
    if isinstance(raw, list):
        attrs = dict((a[0], a[-1]) for a in raw if isinstance(a, list) and a)
    elif isinstance(raw, dict):
        attrs = dict(raw)


def page_hashes(data):
    """One hash per page object, in file order: identity and order, not a count."""
    starts = [m.start() for m in re.finditer(rb"/Type\s*/Page\b(?!s)", data)]
    out = []
    for position, begin in enumerate(starts):
        stop = starts[position + 1] if position + 1 < len(starts) else len(data)
        out.append(hashlib.sha256(data[begin:stop]).hexdigest()[:16])
    return out


doc = entry.get("document") or {}
pages = ""
hashes = ""
truncated = doc.get("truncated")
if doc:
    path = os.path.join(ipp, jobs[index - 1].replace(".json", ".document"))
    try:
        data = open(path, "rb").read()
        found = page_hashes(data)
        pages = len(found)
        hashes = ",".join(found)
    except OSError:
        pages = ""
fixture_data = open(fixture, "rb").read()
fixture_hashes = page_hashes(fixture_data)
media = attrs.get("media", "")
if isinstance(media, list):
    media = ",".join(media)


def identity(data, fixture_bytes, count):
    """Whether the document is the fixture's content, in order, `count` times over.

    Two shapes count and nothing else does: the fixture's bytes repeated count times byte for byte
    ("repeat"), or every fixture page object appearing in the document in the fixture's order,
    count times through ("inorder"), which a re-serialised copy still satisfies. A page COUNT is
    not accepted: two pages of the wrong content would pass a count and must not.
    """
    if not data or not fixture_bytes:
        return "no"
    if data == fixture_bytes * count:
        return "repeat"
    starts = [m.start() for m in re.finditer(rb"/Type\s*/Page\b(?!s)", fixture_bytes)]
    chunks = []
    for position, begin in enumerate(starts):
        stop = starts[position + 1] if position + 1 < len(starts) else len(fixture_bytes)
        chunks.append(fixture_bytes[begin:stop])
    if not chunks:
        return "no"
    cursor = 0
    for _ in range(count):
        for chunk in chunks:
            found = data.find(chunk, cursor)
            if found < 0:
                return "no"
            cursor = found + len(chunk)
    # The document must be the fixture's content and nothing else: a document carrying the fixture's
    # pages and then more pages is not "the fixture, once", and with a copy attribute on top it would
    # print the extra pages too.
    if data[cursor:].strip():
        return "no"
    return "inorder"


resp = entry.get("response") or {}
job_id = resp.get("job-id")
if job_id in (None, ""):
    uri = str(resp.get("job-uri") or "")
    if "/jobs/" in uri:
        job_id = uri.rsplit("/jobs/", 1)[1]


def page_sizes(data):
    """One WxH in points per page object, in file order, read from the document itself.

    A page that carries no MediaBox of its own inherits one from the page tree, so the
    document's first MediaBox is used for it. An unreadable box is "?" - not a size, and never
    silently a pass.
    """
    starts = [m.start() for m in re.finditer(rb"/Type\s*/Page\b(?!s)", data)]
    inherited = re.search(rb"/MediaBox\s*\[([^\]]*)\]", data)
    boxes = []
    for position, begin in enumerate(starts):
        stop = starts[position + 1] if position + 1 < len(starts) else len(data)
        own = re.search(rb"/MediaBox\s*\[([^\]]*)\]", data[begin:stop])
        boxes.append(own.group(1) if own else (inherited.group(1) if inherited else b""))
    out = []
    for box in boxes:
        try:
            numbers = [float(x) for x in box.split()]
            out.append("%dx%d" % (round(numbers[2] - numbers[0]), round(numbers[3] - numbers[1])))
        except Exception:
            out.append("?")
    return out


document_bytes = b""
if doc:
    try:
        document_bytes = open(os.path.join(ipp, jobs[index - 1].replace(".json", ".document")), "rb").read()
    except OSError:
        document_bytes = b""
sizes = ",".join(page_sizes(document_bytes)) if document_bytes else ""
print("copies=%s media=%s pages=%s truncated=%s page_hashes=%s expected_hashes=%s identity=%s "
      "identity_once=%s fixture_pages=%s doc_bytes=%s job_id=%s page_sizes=%s attrs_seen=%d" % (
    "" if attrs.get("copies") is None else attrs.get("copies"), media, pages,
    "yes" if truncated else "no", hashes, ",".join(fixture_hashes * copies),
    identity(document_bytes, fixture_data, copies),
    identity(document_bytes, fixture_data, 1),
    len(fixture_hashes), doc.get("bytes", ""),
    "" if job_id in (None, "") else job_id, sizes, len(attrs)))
PY
}

copies_row_verdict() {
  # copies_row_verdict <round> <evidence> <copies>: pass|blocked|fail, then the sentence.
  #
  # The judgement lives in one place, the way settings_verdict does, so the same code can be
  # exercised offline against synthetic captures. Run 49218063689 failed a round whose evidence was
  # complete apart from the reader having looked for the attributes where no capture writes them:
  # it reached FAIL - "the copies the person asked for did not reach the printer" - when the honest
  # answer was that the capture could not be read. A capture with no attribute map is now its own
  # BLOCKED branch; only a capture that was read and still lacks the copy count can fail the app.
  python3 - "$@" <<'PY_VERDICT'
import sys
round_no, evidence, copies = sys.argv[1], sys.argv[2], int(sys.argv[3])


def field(text, name):
    for token in text.split():
        if token.startswith(name + "="):
            return token[len(name) + 1:]
    return ""


got_copies = field(evidence, "copies")
truncated = field(evidence, "truncated")
identity = field(evidence, "identity")
identity_once = field(evidence, "identity_once")
fixture_pages = field(evidence, "fixture_pages")
pages = field(evidence, "pages")
attrs_seen = field(evidence, "attrs_seen")

if got_copies and got_copies == str(copies):
    if identity_once == "no" and pages.isdigit() and fixture_pages.isdigit() \
            and int(pages) > int(fixture_pages):
        print("fail:round %s: the request asks for copies=%d and its document already carries %s "
              "pages against the fixture's %s, so the printer would print the pages twice over on "
              "top of the copy count. Captured: %s"
              % (round_no, copies, pages, fixture_pages, evidence))
    elif identity_once == "no" and pages.isdigit() and fixture_pages.isdigit() \
            and int(pages) == int(fixture_pages):
        print("fail:round %s: the document carries the fixture's page count but not the fixture's "
              "pages in the fixture's order (identity_once=no), so the printer was handed a "
              "different document than the one the person chose. Captured: %s"
              % (round_no, evidence))
    elif identity_once in ("repeat", "inorder"):
        print("pass:round %s: the request carries copies=%d and the document is the fixture's "
              "content once (identity_once=%s), which is the protocol shape; %s"
              % (round_no, copies, identity_once, evidence))
    else:
        print("blocked:round %s: the request carries copies=%d but the document's identity against "
              "the fixture could not be judged (identity=%s, truncated=%s), so 'two copies of the "
              "right document' cannot be stated. Captured: %s"
              % (round_no, copies, identity, truncated, evidence))
elif truncated == "yes":
    print("blocked:round %s: the captured document was truncated at the capture limit, so the "
          "duplicated-content case cannot be judged on page identity. Captured: %s"
          % (round_no, evidence))
elif identity in ("repeat", "inorder"):
    print("pass:round %s: no copy attribute, and the document carries the fixture's pages in order, "
          "%d times over (identity=%s): the app duplicated the rendered content, which is the other "
          "legitimate shape. %s" % (round_no, copies, identity, evidence))
elif attrs_seen == "0":
    print("blocked:round %s: the capture carries no attribute map this reader understands "
          "(attrs_seen=0), so whether the request asked for %d copies cannot be stated. The "
          "Print-Job count above still stands, and a BLOCKED row is not a pass. Captured: %s"
          % (round_no, copies, evidence))
else:
    print("fail:round %s: the job the printer received carries neither a copy attribute of %d nor "
          "the fixture's pages repeated in order %d times, so the copies the person asked for did "
          "not reach the printer. Captured: %s" % (round_no, copies, copies, evidence))
PY_VERDICT
}

count() {
  python3 "$HERE/../simcount.py" --port "$SIM_CONTROL_PORT" --key "$1" 2>/dev/null
}

resolve_capture_dir() {
  # Where the printer wrote its own capture of each request, asked of the printer.
  #
  # The copy count and the settings can only be read off the wire, and the printer-sim workflow never
  # sets CAPTURE_DIR (only androidtest and instrumented-rig do), so run 49208258003 recorded its
  # round-1 copies row BLOCKED with CAPTURE_DIR='' while the capture sat in sim-capture/ with
  # 031-Print-Job.json in it - a BLOCKED row for a missing variable, not for missing evidence. The
  # simulator's own /state names the directory it was started with, so ask it; the workflow's default
  # path is the fallback for a control surface that cannot answer.
  local dir
  dir=$(python3 - "$SIM_CONTROL_PORT" <<'PY_DIR'
import json, sys, urllib.request
try:
    with urllib.request.urlopen("http://127.0.0.1:%s/state" % sys.argv[1], timeout=10) as answer:
        state = json.load(answer)
except Exception:
    print("")
    raise SystemExit(0)
print(((state.get("capture") or {}).get("dir") or ""))
PY_DIR
)
  for dir in "$dir" "${CAPTURE_DIR:-}" "$PWD/sim-capture" "$ARTIFACTS/../sim-capture"; do
    [ -n "$dir" ] && [ -d "$dir/ipp" ] && { printf '%s' "$dir"; return 0; }
  done
  return 1
}

job_resolved() {
  # job_resolved <printer-assigned job id>: the printer's own record of THAT job, found by the id
  # the printer answered with and the capture recorded. Not by position in the queue: another job
  # landing between the submission and this read must not be able to supply these values.
  python3 - "$SIM_CONTROL_PORT" "$1" <<'PY'
import json, sys, urllib.request
port, wanted = sys.argv[1], (sys.argv[2] or "").strip()
if not wanted:
    print("found=no resolved_id= wanted_no_job_id_in_capture")
    raise SystemExit(0)
try:
    with urllib.request.urlopen("http://127.0.0.1:%s/state" % port, timeout=10) as answer:
        state = json.load(answer)
except Exception:
    # Unreadable is not "absent": print nothing, and the caller records BLOCKED rather than a value.
    raise SystemExit(0)
match = None
for job in state.get("jobs") or []:
    if str(job.get("id")) == wanted:
        match = job
if match is None:
    print("found=no resolved_id=%s" % wanted)
    raise SystemExit(0)
print("found=yes resolved_id=%s resolved_media=%s resolved_copies=%s resolved_state=%s" % (
    wanted, match.get("media", ""), match.get("copies", ""), match.get("state_name", "")))
PY
}

settings_verdict() {
  # settings_verdict <round> <evidence> <resolved> <expected-copies>: two rows, decided here so the
  # same code can be exercised against synthetic captures. One row compares the printer's own job
  # record with what the person chose; the other reads the page size of the document that was
  # actually sent. Both refuse to pass on missing evidence.
  python3 - "$@" <<'PY'
import sys
round_no, evidence, resolved, expected = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4].strip()


def field(text, name):
    for token in text.split():
        if token.startswith(name + "="):
            return token[len(name) + 1:]
    return ""


job = field(evidence, "job_id")
found = field(resolved, "found")
r_media = field(resolved, "resolved_media")
r_copies = field(resolved, "resolved_copies")
r_state = field(resolved, "resolved_state")
ev_copies = field(evidence, "copies")
ev_media = field(evidence, "media")
sizes = field(evidence, "page_sizes")
pages = field(evidence, "pages")

if not resolved:
    print("resolved:blocked:round %s: the printer's control surface could not be read after this "
          "submission, so the settings it resolved cannot be stated. Missing evidence is not a pass"
          % round_no)
elif found != "yes":
    print("resolved:blocked:round %s: no job on the printer carries the id the capture recorded "
          "(job_id=%s), so the printer's resolved settings for this submission cannot be stated; "
          "either the job was never created or the capture and the queue disagree"
          % (round_no, job or "unrecorded"))
elif not expected:
    print("resolved:blocked:round %s: the captured request matched neither copy shape, so there is "
          "no expected copy count to compare the printer's job %s against" % (round_no, job))
else:
    problems = []
    if str(r_copies) != str(expected):
        problems.append("copies=%s where %s is what this submission should produce"
                        % (r_copies if r_copies != "" else "(absent)", expected))
    if not r_media:
        problems.append("no resolved media")
    elif "a4" not in r_media.lower():
        problems.append("media=%s, not the A4 chosen on the setup screen" % r_media)
    if problems:
        print("resolved:fail:round %s: the printer's own job %s (state=%s) holds %s. The request "
              "carried copies=%s media=%s, and what the printer resolved is what it will print"
              % (round_no, job, r_state or "unknown", "; ".join(problems),
                 ev_copies if ev_copies != "" else "(none)", ev_media or "(none)"))
    else:
        print("resolved:pass:round %s: the printer's own job %s (state=%s) resolved copies=%s "
              "media=%s - the document sent once, at the copy count and paper the person chose"
              % (round_no, job, r_state or "unknown", r_copies, r_media))

if not sizes:
    print("pagesize:blocked:round %s: no page size could be read from the captured document, so "
          "the size its pages would print at cannot be stated" % round_no)
elif pages and len([x for x in sizes.split(",") if x]) != int(pages):
    print("pagesize:blocked:round %s: %s page(s) were captured but only %d page size(s) could be "
          "read (%s), so the document's page sizes cannot be stated"
          % (round_no, pages, len([x for x in sizes.split(",") if x]), sizes))
else:
    wrong = []
    for size in [x for x in sizes.split(",") if x]:
        try:
            width, height = [int(v) for v in size.split("x")]
        except ValueError:
            wrong.append(size + " (unreadable)")
            continue
        short, long_side = min(width, height), max(width, height)
        if not (593 <= short <= 597 and 840 <= long_side <= 844):
            wrong.append(size)
    if wrong:
        print("pagesize:fail:round %s: the document the printer received carries page(s) of %s, "
              "not A4 (595x842 points), so the paper size chosen on the setup screen did not reach "
              "the document that would be printed" % (round_no, ", ".join(wrong)))
    else:
        print("pagesize:pass:round %s: every page of the captured document measures %s points, "
              "which is A4; read from the document itself, not from the request's media attribute"
              % (round_no, sizes.split(",")[0]))
PY
}

sheets_now() {
  python3 - "$SIM_CONTROL_PORT" <<'PY'
import json, sys, urllib.request
try:
    with urllib.request.urlopen("http://127.0.0.1:%s/state" % sys.argv[1], timeout=10) as answer:
        state = json.load(answer)
except Exception:
    raise SystemExit(2)
jobs = state.get("jobs") or []
sheets = 0
impressions = 0
seen = False
for job in jobs:
    attrs = dict((a[0], a[2]) for a in job.get("attributes", []) if isinstance(a, list))
    if "job-media-sheets-completed" in attrs:
        sheets += int(attrs["job-media-sheets-completed"]); seen = True
    if "job-impressions-completed" in attrs:
        impressions += int(attrs["job-impressions-completed"]); seen = True
print("%d %d" % (sheets, impressions) if seen else "")
PY
}

# Library-only mode for the offline control: everything above this line is definitions and settings,
# everything below talks to a device. test_copies_stepper_offline.sh sources this file with this set,
# so what it proves is the real file in its real order - the first device run (49140686117) failed
# because a top-level lookup ran before the function that reads the table was defined, and a control
# built from copied-out functions could never have caught that.
if [ -n "${REPEAT_PRINT_LIB_ONLY:-}" ]; then return 0 2>/dev/null || exit 0; fi

preflight
add_printer "$STEP" "$SIM_HOST" "$SIM_PORT" IPP probe
test_connection "$STEP" || fail "$STEP" "the probe did not report the printer as responding, so \
no submission below reached a device"
save_printer "$STEP"

before_jobs=$(count print_jobs_received)
if [ -z "$before_jobs" ]; then
  fail "$STEP" "the printer's control surface did not report a Print-Job count, so 'three sends \
produced three jobs' cannot be measured. Failing rather than passing on absence"
fi
record "$STEP-baseline" PASS "the printer starts at ${before_jobs} Print-Job request(s)"
if resolved_capture=$(resolve_capture_dir); then
  CAPTURE_DIR="$resolved_capture"
  record "$STEP-capture" PASS "each round's request is read from the printer's own capture at ${CAPTURE_DIR}"
else
  record "$STEP-capture" BLOCKED "the printer's capture directory could not be found (CAPTURE_DIR='${CAPTURE_DIR}', no /state answer, no sim-capture beside this run), so what each request carried will be recorded BLOCKED rather than read"
fi

round=1
while [ "$round" -le "$ROUNDS" ]; do
  share_pdf "$STEP-r$round"
  enter_print_flow "$STEP-r$round"
  if ! goto_setup "$STEP-r$round"; then
    fail "$STEP" "round ${round}: the print settings screen did not load, so the copy count and \
settings could not be set for this submission"
  fi
  # Was two bare tap_any calls: no scroll, so a copies card below the first screenful could not be
  # reached, and the run could not say whether the control was offscreen or absent (49089857247).
  # reach_control keeps the same user path - tap it, scroll to it when it is not on the first
  # screenful - and the same verdict; it only adds the evidence a failed reach needs.
  # Gated cut point for the one-drag preflight: the walk has navigated to print setup for real, and
  # the diagnostic takes over instead of the reach. Empty PREFLIGHT_STOP keeps this exactly as it was.
  if [ "${PREFLIGHT_STOP:-}" = "copies" ] && [ "$round" = "1" ]; then
    # The screen marker is the app's own title, l10n setupTitle: "إعدادات الطباعة". A guessed variant
    # ("إعداد الطباعة") is not on the screen, and the guard rightly refused to drag there.
    preflight_drag_and_stop copies "عدد النسخ" "Copies" "إعدادات الطباعة" "Print setup"
  fi
  # Was: reach the row, then type into it. The row is a value label, not a field, so a typed number
  # never reached the app; the controls are the two named stepper buttons. set_copies_exact taps them
  # by their own names, reads the row back, and fails closed when the count is not the one this round
  # submits, so a submission can never carry an unverified copies value.
  set_copies_exact "$COPIES" "$round"
  # The paper size, set the same way every round and asserted on the wire afterwards.
  if tap_scrolling "حجم الورق" "Paper size"; then
    sleep 1
    tap_any "A4" > /dev/null 2>&1 || true
    sleep 1
  fi
  shot "repeat-${round}-setup" || true
  captures_before=$(ls "$CAPTURE_DIR"/ipp/*-Print-Job.json 2>/dev/null | wc -l | tr -d ' ')
  # The per-look record of every search in this round goes to its own file, so the round that found
  # the control keeps its frames when a later round walks the same screen.
  TAP_RECORD_SUFFIX="-r${round}"
  confirm_and_start "$STEP-r$round"
  unset TAP_RECORD_SUFFIX
  sleep 20
  after_jobs=$(count print_jobs_received)
  captures_after=$(ls "$CAPTURE_DIR"/ipp/*-Print-Job.json 2>/dev/null | wc -l | tr -d ' ')
  accepted=$(count jobs_accepted)
  counters=$(sheets_now)
  resolved=""
  if [ -z "$after_jobs" ]; then
    fail "$STEP" "round ${round}: the printer's Print-Job count became unreadable after the \
submission, so this round cannot be stated"
  fi
  expected=$((before_jobs + round))
  if [ "$after_jobs" -ne "$expected" ]; then
    fail "$STEP" "round ${round}: the printer has been handed ${after_jobs} Print-Job request(s) \
where ${expected} were expected (one per round, ${before_jobs} before the first). A submission that \
sends nothing, or sends twice, shows here"
  fi
  if [ -z "$CAPTURE_DIR" ] || [ ! -d "$CAPTURE_DIR/ipp" ]; then
    record "$STEP-r$round-copies" BLOCKED "round ${round}: the printer's capture of the request was \
not available (CAPTURE_DIR='${CAPTURE_DIR}'), so whether the copy count and settings reached the job \
cannot be stated. The Print-Job count above still stands, and a BLOCKED row is not a pass"
    evidence=""
  elif [ "$captures_after" -ne "$after_jobs" ]; then
    record "$STEP-r$round-copies" BLOCKED "round ${round}: the printer counted ${after_jobs} \
Print-Job request(s) but ${captures_after} capture file(s) exist, so a capture cannot be tied to \
this submission. That happens when something else is talking to this printer; the count and the \
capture must agree before either is used as evidence"
    evidence=""
  elif [ "$captures_after" -eq $((captures_before + 2)) ]; then
    record "$STEP-r$round-copies" BLOCKED "round ${round}: two Print-Job captures appeared for one \
submission. That is the shape of the app's per-copy fallback (two jobs of copies=1), which is \
CORRECT against a printer that reports no support for copies=2 - and this fixture advertises \
copies-supported 1..99, so either the advertised range did not reach the app or the app ignored it. \
That needs a human read: not a pass, and not a failure of the app"
    evidence=""
  elif [ "$captures_after" -ne $((captures_before + 1)) ]; then
    record "$STEP-r$round-copies" BLOCKED "round ${round}: ${captures_after} Print-Job captures \
exist where $((captures_before + 1)) were expected (${captures_before} before this round), so no \
capture can be attributed to this submission. A capture from another round is not this round's \
evidence"
    evidence=""
  else
    evidence=$(copy_evidence "$captures_after")
  fi
  if [ -n "$evidence" ]; then
    got_copies=$(printf '%s' "$evidence" | sed -n 's/.*copies=\([0-9]*\).*/\1/p')
    got_media=$(printf '%s' "$evidence" | sed -n 's/.*media=\([^ ]*\).*/\1/p')
    got_hashes=$(printf '%s' "$evidence" | sed -n 's/.*page_hashes=\([^ ]*\).*/\1/p')
    want_hashes=$(printf '%s' "$evidence" | sed -n 's/.*expected_hashes=\([^ ]*\).*/\1/p')
    truncated=$(printf '%s' "$evidence" | sed -n 's/.*truncated=\([a-z]*\).*/\1/p')
    got_identity=$(printf '%s' "$evidence" | sed -n 's/.*identity=\([a-z]*\).*/\1/p')
    got_once=$(printf '%s' "$evidence" | sed -n 's/.*identity_once=\([a-z]*\).*/\1/p')
    fixture_pages=$(printf '%s' "$evidence" | sed -n 's/.*fixture_pages=\([0-9]*\).*/\1/p')
    # The document's own page count. Anchored at the start of the line: an unanchored match picks
    # up fixture_pages instead, which left the duplicated-page and wrong-document branches below
    # unreachable.
    got_pages=$(printf '%s' "$evidence" | sed -n 's/^copies=[^ ]* media=[^ ]* pages=\([0-9]*\).*/\1/p')
    got_job_id=$(printf '%s' "$evidence" | sed -n 's/.*job_id=\([^ ]*\).*/\1/p')
    got_sizes=$(printf '%s' "$evidence" | sed -n 's/.*page_sizes=\([^ ]*\).*/\1/p')
    copies_verdict=$(copies_row_verdict "$round" "$evidence" "$COPIES")
    case "${copies_verdict%%:*}" in
      pass) pass "$STEP-r$round-copies" "${copies_verdict#*:}" ;;
      fail) fail "$STEP" "${copies_verdict#*:}" ;;
      *) record "$STEP-r$round-copies" BLOCKED "${copies_verdict#*:}" ;;
    esac
    if [ -z "$got_media" ]; then
      record "$STEP-r$round-media" BLOCKED "round ${round}: the captured request carries no media \
attribute, so the paper size the person chose cannot be confirmed on the wire. Captured: ${evidence}"
    elif printf '%s' "$got_media" | grep -qi 'a4'; then
      pass "$STEP-r$round-media" "round ${round}: the request names media=${got_media}, the A4 the \
step chose on the setup screen"
    else
      fail "$STEP" "round ${round}: the request names media=${got_media}, which is not the A4 chosen \
on the setup screen; the settings the person chose did not reach the printer"
    fi
    # What the printer itself resolved for this submission, joined by the id it assigned. The
    # duplicated-content shape legitimately resolves one copy of a document that already carries the
    # pages twice, so its expected copy count is one, not two.
    expected_copies=""
    if [ -n "$got_copies" ] && [ "$got_copies" = "$COPIES" ]; then
      expected_copies="$COPIES"
    elif [ "$got_identity" = "repeat" ] || [ "$got_identity" = "inorder" ]; then
      expected_copies=1
    fi
    resolved=$(job_resolved "$got_job_id")
    verdicts=$(settings_verdict "$round" "$evidence" "$resolved" "$expected_copies")
    while IFS= read -r line; do
      [ -n "$line" ] || continue
      row=${line%%:*}
      rest=${line#*:}
      verdict=${rest%%:*}
      reason=${rest#*:}
      case "$verdict" in
        pass) pass "$STEP-r$round-$row" "$reason" ;;
        fail) fail "$STEP" "$reason" ;;
        *) record "$STEP-r$round-$row" BLOCKED "$reason" ;;
      esac
    done <<< "$verdicts"
  fi
  record "$STEP-r$round" PASS "round ${round}: the printer's own count went ${before_jobs} -> \
${after_jobs} after one submission with copies=${COPIES}; accepted=${accepted:-unreadable}; \
sheets/impressions=${counters:-unreadable}; job=${got_job_id:-unassigned} \
${resolved:-resolved job unreadable}. The resolved settings and the document's page size are \
decided in their own rows above, not by this line"
  case "$round" in
    1) counters_r1="$counters" ;;
    2) counters_r2="$counters" ;;
    3) counters_r3="$counters" ;;
  esac
  round=$((round + 1))
done

if [ -z "${counters_r1:-}" ] || [ -z "${counters_r2:-}" ] || [ -z "${counters_r3:-}" ]; then
  record "$STEP-equal" BLOCKED "the printer did not report its sheet and impression counters, so \
whether the three jobs were identical cannot be stated; the Print-Job counts above still stand"
elif [ "$counters_r1" = "$counters_r2" ] && [ "$counters_r1" = "$counters_r3" ]; then
  record "$STEP-equal" PASS "the printer's own sheet/impression totals agree across the three \
submissions (${counters_r1}), which is what identical settings should produce"
else
  record "$STEP-equal" FAIL "the printer's sheet/impression totals differ across three identical \
submissions: ${counters_r1} / ${counters_r2} / ${counters_r3}. Either the app changed the job \
between rounds or a round did not carry the settings that were set"
fi

if open_jobs; then
  sleep 2
  dump_screen "repeat-history" > /dev/null 2>&1 || true
  shot "repeat-history" || true
  record "$STEP-app-account" PASS "the app's job history after three submissions: \
$(tail -c 400 "$ARTIFACTS/ui-repeat-history.selectors.txt" 2>/dev/null | tr '\n' '|')"
else
  record "$STEP-app-account" BLOCKED "the app's job history could not be opened, so its account of \
the three submissions was not read; the device's counts above are unaffected"
fi

echo "repeat-print: ${ROUNDS} submissions at copies=${COPIES}; the printer's own counts are the \
evidence and the app's history is recorded beside them"
