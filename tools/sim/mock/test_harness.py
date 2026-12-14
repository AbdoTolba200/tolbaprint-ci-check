#!/usr/bin/env python3
"""Self-test for the two harness bugs fixed beside this file.

    python3 tools/sim/mock/test_harness.py

It proves three things and nothing about the app:

  1. `lib.sh` `record()` writes one valid JSON object per line, whatever the step's
     message contains (quotes, backslashes, newlines, tabs). Before the fix a message
     with a double quote in it deleted its own record: `sim_runner` skips a line it
     cannot parse, so a scenario ended as "the steps file recorded no result" and the
     real reason was gone.
  2. `ui.py` `has-text` / `tap-text` / `wait-text` also find a string the app published
     as a content description, which is what every dump at ad4ed689 looks like.
  3. A real text match still wins: the description fallback never changes which node a
     selector picks when a text match exists, so existing steps files behave as before.

No device, no adb and no app are needed: a fake `adb` serves a canned accessibility
tree. A pass here proves the harness, never the app.
"""

import json
import os
import re
import shutil
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
SIM = os.path.dirname(HERE)
LIB = os.path.join(SIM, "lib.sh")
UI = os.path.join(SIM, "ui.py")

RESULTS = []


def check(name, ok, detail=""):
    RESULTS.append((name, bool(ok), detail))
    mark = "PASS" if ok else "FAIL"
    print("  %s  %-62s %s" % (mark, name, "" if ok else detail))
    return ok


FAKE_ADB = """#!/bin/sh
# Fake adb for the harness self-test: one canned screen, taps appended to $TAPS.
case "$*" in
  *get-serialno*) echo "emulator-test" ;;
  *"uiautomator dump"*) echo "UI hierchary dumped to: /sdcard/ui.xml" ;;
  *"cat /sdcard/ui.xml"*) cat "$SCREEN" ;;
  *"input tap "*) echo "$*" >> "$TAPS" ;;
esac
exit 0
"""


def node(text="", desc="", bounds="[0,0][10,10]", clickable=True):
    return (
        '<node index="0" text="%s" resource-id="" class="android.view.View" '
        'package="com.mtolba.printerhubpro" content-desc="%s" clickable="%s" '
        'enabled="true" bounds="%s" />' % (text, desc, "true" if clickable else "false",
                                           bounds)
    )


def screen(nodes):
    return ('<?xml version="1.0" encoding="UTF-8" standalone="yes" ?><hierarchy '
            'rotation="0">%s</hierarchy>' % "".join(nodes))


def run_ui(workdir, dump, *args):
    """Run ui.py against a canned screen. Returns (rc, stdout, taps)."""
    screen_path = os.path.join(workdir, "screen.xml")
    taps_path = os.path.join(workdir, "taps.log")
    with open(screen_path, "w", encoding="utf-8") as handle:
        handle.write(dump)
    open(taps_path, "w").close()
    env = dict(os.environ)
    env.update({"ADB": os.path.join(workdir, "adb"), "SERIAL": "",
                "SCREEN": screen_path, "TAPS": taps_path})
    done = subprocess.run([sys.executable, UI] + list(args), capture_output=True,
                          text=True, env=env, timeout=60)
    with open(taps_path, encoding="utf-8") as handle:
        taps = [line.strip() for line in handle if line.strip()]
    return done.returncode, (done.stdout or "") + (done.stderr or ""), taps


def test_record(workdir):
    print("record() writes valid JSON Lines")
    results = os.path.join(workdir, "steps.jsonl")
    message = 'the probe said "did not respond" \\ and left\nnothing\tbehind'
    # The message goes through a file, not through shell quoting: a backslash and a
    # newline have to arrive at record() exactly as written, or this test would be
    # measuring bash's quoting instead of the escaper.
    message_path = os.path.join(workdir, "message.txt")
    with open(message_path, "w", encoding="utf-8") as handle:
        handle.write(message)
    script = (
        'set -uo pipefail\n'
        'STEP_RESULTS=%s\n'
        '. %s\n'
        'detail=$(cat %s)\n'
        'record probe FAIL "$detail"\n'
        'record plain PASS "no quotes here"\n'
        % (json.dumps(results), json.dumps(LIB), json.dumps(message_path))
    )
    done = subprocess.run(["bash", "-c", script], capture_output=True, text=True,
                          timeout=60)
    check("record() ran without an error", done.returncode == 0,
          done.stderr.strip()[:200])
    try:
        with open(results, encoding="utf-8") as handle:
            lines = [line for line in handle.read().splitlines() if line.strip()]
    except OSError as exc:
        check("the results file exists", False, str(exc))
        return
    check("one line per record", len(lines) == 2, "got %d line(s)" % len(lines))
    parsed = []
    for line in lines:
        try:
            parsed.append(json.loads(line))
        except ValueError as exc:
            check("every line parses as JSON", False, "%s: %r" % (exc, line[:120]))
            return
    check("every line parses as JSON", len(parsed) == 2)
    if len(parsed) < 2:
        return
    check("the quoted message survives verbatim", parsed[0]["detail"] == message,
          "got %r" % parsed[0]["detail"])
    check("the plain record is unchanged",
          parsed[1] == {"name": "plain", "status": "PASS", "detail": "no quotes here"},
          "got %r" % (parsed[1],))


def test_ui(workdir):
    print("ui.py finds a string published as a content description")
    desc_only = screen([
        node(desc="Printers\\nTab 2 of 5", bounds="[64,560][128,640]"),
        node(desc="Refresh search\\nContinue", bounds="[24,253][296,360]"),
    ])
    rc, out, taps = run_ui(workdir, desc_only, "has-text", "Printers")
    check("has-text matches a description", rc == 0, out.strip()[:200])
    rc, out, taps = run_ui(workdir, desc_only, "tap-text", "Refresh search")
    check("tap-text taps a node found by its description", rc == 0 and len(taps) == 1,
          "rc=%s taps=%r %s" % (rc, taps, out.strip()[:120]))
    check("the tap lands on the node's centre", taps and "160 306" in taps[0],
          "taps=%r" % (taps,))
    rc, out, _ = run_ui(workdir, desc_only, "wait-text", "Refresh search", "--timeout", "1")
    check("wait-text finds it too", rc == 0, out.strip()[:200])

    print("a real text match still wins, and a miss still misses")
    both = screen([
        node(desc="Open settings", bounds="[100,100][200,200]"),
        node(text="Open", bounds="[0,0][10,10]"),
    ])
    rc, out, taps = run_ui(workdir, both, "tap-text", "Open", "--exact")
    check("an exact text match is picked over an earlier description",
          rc == 0 and taps and "5 5" in taps[0], "taps=%r %s" % (taps, out.strip()[:120]))
    rc, out, _ = run_ui(workdir, both, "has-text", "Settings")
    check("has-text still matches a text value", rc == 0, out.strip()[:200])
    rc, out, _ = run_ui(workdir, both, "has-text", "No such thing")
    check("a miss is still exit 3", rc == 3, "rc=%s" % rc)
    rc, out, _ = run_ui(workdir, screen([node(text="", desc="")]), "has-text", "Printers")
    check("an empty tree is still a miss, not a match", rc == 3, "rc=%s" % rc)


def test_mock_nodes_are_tappable(workdir):
    """Every node the mock publishes must clear the harness's own tappable floor.

    The mock used to emit bounds=[0,0][10,10] for every node, under TAPPABLE_MIN_HEIGHT=32, so every
    tap was a sliver tap and sixteen scenarios failed as if the app were broken. This check fails as
    a MOCK defect instead: if the mock cannot be tapped, the suite says so once rather than sixteen
    times in the app's name.
    """
    print("mock nodes clear the harness's tappable floor")
    floor = int(os.environ.get("TAPPABLE_MIN_HEIGHT", "32"))
    mock = os.path.join(HERE, "fake_ui.py")
    state = os.path.join(workdir, "mockstate")
    os.makedirs(state, exist_ok=True)
    env = dict(os.environ, MOCK_STATE=state, SIM_HOST="127.0.0.1")
    short = []
    screens = ["dashboard", "printers", "manual_add", "saved", "preview", "source", "setup",
               "confirm", "live_completed"]
    for screen in screens:
        with open(os.path.join(state, "screen"), "w", encoding="utf-8") as handle:
            handle.write(screen + "\n")
        selectors = os.path.join(workdir, "sel-%s.txt" % screen)
        done = subprocess.run([sys.executable, mock, "dump", "--selectors", selectors],
                              capture_output=True, text=True, env=env, timeout=60)
        if done.returncode != 0:
            check("mock dump on %r" % screen, False, done.stderr.strip()[:200])
            continue
        with open(selectors, encoding="utf-8") as handle:
            for line in handle:
                found = re.search(r"bounds=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", line)
                if not found:
                    continue
                _, top, _, bottom = (int(g) for g in found.groups())
                if bottom - top < floor:
                    short.append("%s: %r is %dpx tall" % (screen, line.strip()[:40],
                                                          bottom - top))
    check("every mock node clears TAPPABLE_MIN_HEIGHT (%d)" % floor, not short,
          "; ".join(short[:4]))


def main():
    workdir = tempfile.mkdtemp(prefix="harness-selftest-")
    try:
        adb = os.path.join(workdir, "adb")
        with open(adb, "w", encoding="utf-8") as handle:
            handle.write(FAKE_ADB)
        os.chmod(adb, 0o755)
        test_record(workdir)
        test_ui(workdir)
        test_mock_nodes_are_tappable(workdir)
    finally:
        shutil.rmtree(workdir, ignore_errors=True)
    failed = [r for r in RESULTS if not r[1]]
    print("\n%d checks, %d passed, %d failed" % (len(RESULTS),
                                                 len(RESULTS) - len(failed), len(failed)))
    if failed:
        print("The harness is not fixed: the failures above are real.")
        return 1
    print("Both harness fixes behave as described. This proves the harness, not the app.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
