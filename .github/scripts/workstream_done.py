#!/usr/bin/env python3
"""Spec 48.1 and 48.2: the verification gate of one connected run.

Section 48 corrects items 1 and 28 of the spec. Those two ask for everything in one connected run
with no stop and no approval prompt; section 48 keeps that and adds what was missing: the run ends
in a gate, every workstream in it declares its Definition of Done, and no workstream counts as done
without its evidence. A workstream that did not run is named with its reason instead of being
folded in with the finished ones (48.3).

Two kinds of miss, deliberately kept apart (48.3, and the reason this gate exists at all):
  * FATAL - a hosted workstream that ran in this run and did not meet its DoD, a job in the run with
    no DoD declared here, or a stop the spec forbids appearing in the workflows. These fail the run.
  * REPORTED - a device workstream that this run does not carry. It is named with its reason and
    never fails the run: an emulator that is not there is not a red change, and a gate that goes red
    for reasons unrelated to the change stops being read.

It reads the workflow files and the run's job results, and it never changes anything.
"""

from __future__ import annotations

import glob
import json
import os
import re
import sys

WORKFLOWS = ".github/workflows"

# Every workstream of this run, with the Definition of Done the run is judged by.
# `job` is the job name in ci.yml, and this list must match the gate job's `needs`.
WORKSTREAMS = [
    {
        "job": "rust-tests",
        "name": "Rust engine",
        "done": "cargo test --locked in native/printer_core compiles and exits 0, with the low-port "
                "sysctl step run so the LPD tests could bind 515",
    },
    {
        "job": "flutter-analyze",
        "name": "Flutter analyze",
        "done": "flutter analyze runs and the error, warning and info counts do not exceed "
                ".github/analyze-baseline.json",
    },
    {
        "job": "flutter-test",
        "name": "Flutter tests",
        "done": "flutter test --no-pub in flutter_ui exits 0",
    },
    {
        "job": "kotlin-compile",
        "name": "Kotlin compile",
        "done": ":app:compileDebugKotlin exits 0 with no tests and no APK, so a Kotlin error is "
                "named as Kotlin and not masked by a Dart one",
    },
    {
        "job": "android-unit-tests",
        "name": "Kotlin unit tests and debug APK",
        "done": ":app:testDebugUnitTest exits 0, at least one test XML exists so zero executed "
                "tests cannot read as a pass, and the debug APK is uploaded named for this run's "
                "outcome",
    },
    {
        "job": "python-tests",
        "name": "Printer simulator tests",
        "done": "python3 -m unittest discover in tools/printer-sim exits 0",
    },
    {
        "job": "layer-boundary",
        "name": "The layer boundary",
        "done": "tools/check-layers.py --selftest proves every rule still fires and that comments do "
                "not trip it, and tools/check-layers.py exits 0 over every production Kotlin and Dart "
                "file: no Kotlin socket, HTTP request, NsdManager or protocol bytes outside the "
                "allowlist, and no Dart protocol bytes or port decision. The allowlist is debt, and an "
                "entry that matches nothing fails the same check, so it cannot outlive its reason",
    },
    {
        "job": "workflow-lint",
        "name": "Workflow lint",
        "done": "actionlint 1.7.7 lints every file under .github/workflows with no error, which is "
                "the only check that can see a mistake in a workflow before GitHub refuses to start it",
    },
]

# Workstreams with a Definition of Done that this run does not carry. Reported, never fatal.
DEVICE_WORKSTREAMS = [
    {
        "job": "androidtest",
        "name": "Instrumented acceptance tests",
        "done": "connectedAndroidTest on an API 34 emulator compiles the androidTest sources and "
                "runs the acceptance tests that are not ignored",
        "why_not_run": "needs an emulator with KVM; dispatched by hand or by a path filter",
    },
    {
        "job": "printer-sim",
        "name": "Printer simulator on a device",
        "done": "the Rust wire test against the Python printer simulator exits 0",
        "why_not_run": "needs the simulator fleet and an emulator on the runner; not triggered by a "
                       "push to this branch",
    },
    {
        "job": "emulator-rig",
        "name": "Emulator rig",
        "done": "the rig sweep returns a verdict read from the printer's own wire log, not from the "
                "screen",
        "why_not_run": "needs an emulator with KVM and a run id plus sha typed in by hand",
    },
    {
        "job": "emulator-smoke",
        "name": "Emulator smoke",
        "done": "the debug APK boots on API 34 and the overflow check passes",
        "why_not_run": "needs an emulator with KVM; dispatched by hand",
    },
]

FATAL = "fatal"
REPORTED = "reported"


def load_needs() -> dict:
    raw = os.environ.get("NEEDS_JSON", "").strip()
    if not raw:
        # Locally, with no run around it, the gate can still be exercised: every job counts as
        # success unless the caller says otherwise.
        return {}
    try:
        data = json.loads(raw)
    except json.JSONDecodeError as e:
        print(f"::error title=The gate could not read the run's job results::{e}")
        sys.exit(1)
    return data if isinstance(data, dict) else {}


def uncommented(path: str) -> list[str]:
    return [ln for ln in open(path, encoding="utf-8").read().splitlines() if not ln.lstrip().startswith("#")]


def approval_stops() -> list[str]:
    """Any environment: key is an approval stop. There is none today; this keeps it that way."""
    found = []
    for path in sorted(glob.glob(os.path.join(WORKFLOWS, "*.yml"))):
        for ln in uncommented(path):
            if re.match(r"^ {2,6}environment\s*:", ln):
                found.append(f"{path} declares environment:, which is an approval stop")
    return found


def trigger_problems() -> list[str]:
    path = os.path.join(WORKFLOWS, "ci.yml")
    if not os.path.exists(path):
        return [f"{path} is missing, so the gate has nothing to read"]
    body = "\n".join(uncommented(path))
    if not re.search(r"^\s*push\s*:", body, re.M) and not re.search(r"^\s*pull_request\s*:", body, re.M):
        return ["ci.yml has no push or pull_request trigger, so a person has to start the run"]
    return []


def main() -> int:
    needs = load_needs()
    declared = {w["job"] for w in WORKSTREAMS} | {w["job"] for w in DEVICE_WORKSTREAMS}

    rows = []      # (name, done, verdict, why, kind)
    fatal = []

    for w in WORKSTREAMS:
        if needs and w["job"] not in needs:
            rows.append((w["name"], w["done"], "NOT DONE", "the job is not part of this run", FATAL))
            fatal.append(w["name"])
            continue
        result = needs.get(w["job"], {}).get("result", "success") if needs else "success"
        if result == "success":
            rows.append((w["name"], w["done"], "done", "ran in this run", "met"))
        elif result == "skipped":
            rows.append((w["name"], w["done"], "NOT DONE", "skipped by its own condition while the run carried it", FATAL))
            fatal.append(w["name"])
        else:
            rows.append((w["name"], w["done"], "NOT DONE", f"job result {result}", FATAL))
            fatal.append(w["name"])

    for w in DEVICE_WORKSTREAMS:
        rows.append((w["name"], w["done"], "NOT DONE", f"not run in this run: {w['why_not_run']}", REPORTED))

    problems = []
    # 48.2's teeth: a job in the run with no Definition of Done declared here fails the gate.
    for job in sorted(needs):
        if job not in declared:
            problems.append(
                f"job '{job}' ran in this run with no Definition of Done in "
                f"{os.path.basename(__file__)}; 48.2 asks for one per workstream"
            )
    problems += approval_stops()
    problems += trigger_problems()

    width = max(len(r[0]) for r in rows)
    for name, done, verdict, why, kind in rows:
        print(f"{name.ljust(width)}  {verdict:8s}  {why}  [{kind}]")
        print(f"{' ' * width}  DoD: {done}")
    print()
    # 48.1's other half, stated as a fact and not as a change: there is no approval prompt to remove.
    if not approval_stops():
        print("No approval prompt: no workflow under .github/workflows declares an environment or a "
              "required reviewer, so nothing in this pipeline waits for a person.")
    print("Fatal misses fail this run. Reported misses are named with their reason and do not.")

    summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary_path:
        with open(summary_path, "a", encoding="utf-8") as fh:
            fh.write("## Definition of Done per workstream (spec 48.2)\n\n")
            fh.write("| workstream | met | why | kind | Definition of Done |\n")
            fh.write("|---|---|---|---|---|\n")
            for name, done, verdict, why, kind in rows:
                fh.write(f"| {name} | {verdict} | {why} | {kind} | {done} |\n")
            fh.write("\nNo approval prompt: no workflow declares an environment or a required "
                     "reviewer, so nothing in this pipeline waits for a person.\n\n")

    for p in problems:
        print(f"::error title=The gate stopped the run::{p}")

    if fatal:
        print(f"\nFatal misses: {', '.join(fatal)}")
    if fatal or problems:
        return 1
    print("\nEvery workstream that ran in this run met its Definition of Done.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
