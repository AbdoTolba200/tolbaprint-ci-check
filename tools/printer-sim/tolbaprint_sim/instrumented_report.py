"""Turn an instrumented run into counts, named failures, and the wire evidence beside them.

The suite under app/src/androidTest has never been compiled, so the first job is
not to grade it but to report it: how many tests there were, how many passed, how
many failed, how many were skipped and why. Then, for each failure, the capture
entries and wire-log lines from the same run whose time window brackets it, so the
failing test and the request that caused it travel together.

Inputs, all optional except the XML:

    --results DIR|FILE   JUnit XML written by the instrumentation run
    --run-log PATH       the harness JSONL from the same run
    --capture DIR        the capture directory from the same run

The time window for a test comes from its <testsuite timestamp="..."> plus the
test's own duration. That is the runner's clock, and the harness's log is written
on the same host, so the two are comparable. It is a bracket, not a proof of
causation, and this prints it as a bracket.

    python3 -m tolbaprint_sim.instrumented_report --results app/build/outputs/androidTest-results/connected
"""

import argparse
import glob
import json
import os
import sys
import xml.etree.ElementTree as ET
from datetime import datetime, timedelta


def _parse_time(value):
    """A timestamp from a log line, in either shape the logs have carried, and which shape it was.

    The harness writes ISO-8601 strings. The android run log has also carried epoch seconds as a
    JSON number, and the first version of this function assumed every timestamp was a string: it
    called .strip() on a float and the reporter died with AttributeError. Both shapes are read
    here, and neither is coerced into the other's - a string is parsed by its own format, a number
    is read as epoch seconds in UTC - because a str() would have made "1765000000.0" look like an
    unparseable date instead of a number, and hidden the type change instead of reporting it.

    Returns (datetime, kind) with kind one of "iso", "epoch" or None when nothing was readable.
    """
    if value is None or value == "":
        return None, None
    if isinstance(value, bool):
        return None, None
    if isinstance(value, (int, float)):
        try:
            return datetime.utcfromtimestamp(float(value)), "epoch"
        except (OverflowError, OSError, ValueError):
            return None, None
    text = str(value)
    for fmt in ("%Y-%m-%dT%H:%M:%S", "%Y-%m-%dT%H:%M:%S.%f", "%Y-%m-%d %H:%M:%S"):
        try:
            return datetime.strptime(text.strip(), fmt), "iso"
        except ValueError:
            continue
    return None, None


def read_results(path):
    """Every testcase in every XML under path, with its outcome and its window."""
    files = []
    if os.path.isdir(path):
        files = sorted(glob.glob(os.path.join(path, "**", "*.xml"), recursive=True))
    elif os.path.exists(path):
        files = [path]
    tests = []
    for name in files:
        try:
            root = ET.parse(name).getroot()
        except ET.ParseError as exc:
            tests.append({"suite": os.path.basename(name), "class": "", "name": "",
                          "outcome": "unreadable", "message": str(exc),
                          "start": None, "end": None})
            continue
        suites = [root] if root.tag == "testsuite" else root.findall("testsuite")
        for suite in suites:
            suite_start, _ = _parse_time(suite.get("timestamp"))
            for case in suite.findall("testcase"):
                outcome, message = "passed", ""
                for tag in ("failure", "error", "skipped"):
                    node = case.find(tag)
                    if node is not None:
                        outcome = {"failure": "failed", "error": "errored",
                                   "skipped": "skipped"}[tag]
                        message = (node.get("message") or node.text or "").strip()
                        break
                duration = float(case.get("time") or 0.0)
                start = suite_start
                end = (suite_start + timedelta(seconds=duration)) if suite_start else None
                tests.append({"suite": suite.get("name") or os.path.basename(name),
                              "class": case.get("classname") or "",
                              "name": case.get("name") or "",
                              "outcome": outcome, "message": message.splitlines()[0][:160] if message else "",
                              "start": start, "end": end})
    return tests


def read_log(path):
    entries = []
    if not path or not os.path.exists(path):
        return entries
    with open(path, "r", encoding="utf-8", errors="replace") as handle:
        for line in handle:
            line = line.strip()
            if not line:
                continue
            try:
                entry = json.loads(line)
            except ValueError:
                continue
            raw = entry.get("ts")
            if raw is None:
                raw = entry.get("time")
            when, kind = _parse_time(raw)
            entries.append({"at": when, "kind": kind, "text": line})
    return entries


def read_capture(directory):
    """Capture entries in arrival order, with the file mtime as their time."""
    items = []
    index = os.path.join(directory or "", "index.jsonl")
    if not directory or not os.path.exists(index):
        return items
    with open(index, "r", encoding="utf-8") as handle:
        for line in handle:
            line = line.strip()
            if not line:
                continue
            try:
                entry = json.loads(line)
            except ValueError:
                continue
            body = (entry.get("files") or {}).get("body")
            at = None
            if body:
                try:
                    at = datetime.fromtimestamp(os.path.getmtime(
                        os.path.join(directory, body)))
                except OSError:
                    at = None
            items.append({"at": at, "kind": entry.get("kind"),
                          "operation": entry.get("operation") or entry.get("queue") or "",
                          "peer": entry.get("peer"), "files": entry.get("files") or {},
                          "document": entry.get("document") or {}})
    return items


def report(results, run_log=None, capture_dir=None, verbose=True):
    tests = read_results(results)
    counts = {"total": len(tests), "passed": 0, "failed": 0, "errored": 0, "skipped": 0,
              "unreadable": 0}
    for test in tests:
        counts[test["outcome"]] = counts.get(test["outcome"], 0) + 1
    log = read_log(run_log)
    captures = read_capture(capture_dir)
    kinds = {}
    for entry in log:
        kinds[entry["kind"]] = kinds.get(entry["kind"], 0) + 1
    counts["log_timestamp_kinds"] = kinds

    if verbose:
        print("Instrumented run")
        print("=" * 78)
        print("  %d tests: %d passed, %d failed, %d errored, %d skipped, %d unreadable"
              % (counts["total"], counts["passed"], counts["failed"], counts["errored"],
                 counts["skipped"], counts["unreadable"]))
        if log:
            # Which shape the log's timestamps had, said out loud: a log that changes shape again
            # should be visible in this line, not absorbed by a parse that guesses.
            print("  run log: %d lines, timestamps %s"
                  % (len(log), ", ".join("%s x%d" % (kind or "unreadable", n)
                                         for kind, n in sorted(kinds.items(),
                                                               key=lambda kv: str(kv[0])))))
        if counts["total"] == 0:
            print("  No test results found at %r. A suite that did not run is not a pass."
                  % results)
        for test in tests:
            if test["outcome"] in ("failed", "errored"):
                print("\n  %s %s#%s" % (test["outcome"].upper(), test["class"], test["name"]))
                if test["message"]:
                    print("    %s" % test["message"])
                if test["start"] and test["end"]:
                    window = [c for c in captures
                              if c["at"] and test["start"] <= c["at"] <= test["end"]]
                    lines = [l for l in log if l["at"] and test["start"] <= l["at"] <= test["end"]]
                    print("    window %s .. %s: %d capture entries, %d log lines"
                          % (test["start"].strftime("%H:%M:%S.%f")[:-3],
                             test["end"].strftime("%H:%M:%S.%f")[:-3],
                             len(window), len(lines)))
                    for item in window[:5]:
                        print("      %s %s from %s %s"
                              % (item["kind"], item["operation"], item["peer"],
                                 item["document"].get("format", "")))
                    for line in lines[:5]:
                        print("      log: %s" % line["text"][:150])
                else:
                    print("    no timestamp on this result: it cannot be bracketed against "
                          "the wire log, and that is reported rather than guessed")
            elif test["outcome"] == "skipped" and test["message"]:
                print("  SKIPPED %s#%s: %s" % (test["class"], test["name"], test["message"]))
        print("\nA passing instrumented test means the app and the harness agreed, on an "
              "emulator,\nabout a device the harness simulated. It does not mean the app "
              "works on a real printer.")
    return counts


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--results", required=True)
    parser.add_argument("--run-log")
    parser.add_argument("--capture")
    parser.add_argument("--json", action="store_true")
    args = parser.parse_args(argv)
    counts = report(args.results, args.run_log, args.capture, verbose=not args.json)
    if args.json:
        print(json.dumps(counts, indent=2))
    return 0 if counts["failed"] == 0 and counts["errored"] == 0 and counts["total"] > 0 else 1


if __name__ == "__main__":
    sys.exit(main())
