#!/usr/bin/env python3
"""Turn one scenario run's artifacts into an index a person can read, row by row.

What it joins
-------------
  steps.jsonl        one record per step the drive actually ran: name, status, detail
  step-<label>-*.png the screenshots the drive took before and after that step
  sim-logs/*.jsonl   what the simulated printer was asked for and answered
  rows.json          which spec row each scenario is evidence for, and what kind

What it refuses to do
---------------------
Show a picture for a claim that was not executed. A row appears as closed only when
its declared step recorded PASS in this run. If the step is missing, FAIL or
BLOCKED, the row is listed under "not closed in this run" with the reason, and the
image is not offered as evidence for it. A screenshot set that quietly includes a
picture of the wrong screen is worse than no screenshots, because it reads as proof.

The three kinds of evidence, kept apart
---------------------------------------
  S  screen    the claim is about what is on the screen. The picture closes it.
  L  log       the claim is a state change, a refusal, a job outcome or an identity.
               The picture shows the screen; the step's own record and the printer's
               wire log are what prove the claim.
  F  file      the claim is a produced artefact. The file is the evidence; the
               picture only shows the app offered it.

Usage
-----
  shots-index.py --artifacts artifacts --rows tools/sim/shots/rows.json \
                 --out artifacts/screenshots/index.md [--strict] [--summary]

  --summary prints the table to stdout as well, for a CI job summary.
  --strict  exits 1 when any declared row was not closed in this run.
  --selftest proves the joins and the refusals with synthetic artifacts, no device.
"""

import argparse
import glob
import json
import os
import sys

KINDS = {"S": "screen", "L": "log", "F": "file"}


# ---------------------------------------------------------------------------
# inputs
# ---------------------------------------------------------------------------
def read_steps(path):
    """The drive's own record. A line it cannot parse is kept as a broken record
    rather than skipped: a step that wrote nothing is not a step that passed."""
    records = []
    if not os.path.exists(path):
        return records
    with open(path, encoding="utf-8", errors="replace") as handle:
        for number, line in enumerate(handle, 1):
            line = line.strip()
            if not line:
                continue
            try:
                entry = json.loads(line)
            except ValueError:
                records.append({"name": "line-%d" % number, "status": "UNREADABLE",
                                "detail": line[:200]})
                continue
            records.append({"name": entry.get("name", ""),
                            "status": entry.get("status", ""),
                            "detail": entry.get("detail", "")})
    return records


def read_manifest(path):
    with open(path, encoding="utf-8") as handle:
        return json.load(handle)


def shots_for(artifacts, label):
    """The screenshots the drive took around a step, by the names `step()` writes."""
    found = []
    for suffix in ("before", "after"):
        path = os.path.join(artifacts, "step-%s-%s.png" % (label, suffix))
        if os.path.exists(path) and os.path.getsize(path) > 0:
            found.append(os.path.basename(path))
    return found


def sim_log_lines(artifacts, limit=4):
    """A few of the printer's own lines, to sit beside the picture for an L row."""
    lines = []
    for path in sorted(glob.glob(os.path.join(artifacts, "..", "sim-logs", "*.jsonl"))):
        with open(path, encoding="utf-8", errors="replace") as handle:
            for line in handle:
                line = line.strip()
                if line:
                    lines.append(line[:220])
    return lines[-limit:] if limit else lines


# ---------------------------------------------------------------------------
# the join
# ---------------------------------------------------------------------------
def named_shot(artifacts, name):
    """One capture the drive was told to take, by the exact name in the manifest."""
    path = os.path.join(artifacts, name)
    if os.path.exists(path) and os.path.getsize(path) > 0:
        return [name]
    return []


def build(manifest, steps, artifacts, sim_lines=None, only=None, report=None):
    """Row-level results for one run. Pure, so --selftest can prove every branch.

    `only` narrows the manifest to the one scenario this job ran. A matrix job that
    indexed every scenario would report the other eight as "not closed in this run"
    in each job, which trains a reader to ignore the section that matters.

    Two rules do the work here:

    * one non-PASS record in a scenario disqualifies every row of it, because a
      scenario that stopped early has not driven the journey the rows are about;
    * a row the emulator cannot settle is listed with the reason, not closed. A row
      that says the printer must actually print something is not closed by a
      screenshot of a printer that does not exist.
    """
    by_name = {}
    for record in steps:
        by_name.setdefault(record["name"], []).append(record)

    # Where each record sits in the file. steps.jsonl is append-only in drive order, so
    # a record's position says whether it came before or after a row's evidence. A step
    # that failed earlier stopped the journey, and the screens after it were never
    # reached; a step that failed later is a separate defect and does not unmake a
    # picture already taken. Without this, one accessibility failure at the end of a
    # file would void the eleven screenshots taken before it.
    position = {}
    for index, record in enumerate(steps):
        position[record["name"]] = index
    first_bad = next((index for index, record in enumerate(steps)
                      if record["status"] != "PASS"), None)

    closed, open_rows, excluded = [], [], []
    for scenario, spec in manifest.get("scenarios", {}).items():
        if only and scenario != only:
            continue
        scenario_steps = spec.get("steps_recorded", True)
        for row in spec.get("rows", []):
            entry = {"scenario": scenario, "id": row["id"], "kind": row.get("kind", "S"),
                     "claim": row.get("claim", ""),
                     "does_not_prove": row.get("does_not_prove", ""),
                     "step": row.get("step"), "image": row.get("image"),
                     "shots": [], "detail": "",
                     "files": [], "reason": row.get("why") or None}
            if row.get("closable") is False:
                if not entry["reason"]:
                    entry["reason"] = "the manifest does not say why this row is out of reach"
                excluded.append(entry)
                continue
            if row.get("kind", "S") not in KINDS:
                entry["reason"] = "the manifest gives kind %r, which is not S, L or F" % (
                    row.get("kind"),)
                open_rows.append(entry)
                continue
            if not scenario_steps:
                entry["reason"] = "this scenario is not driven by a steps file yet"
                open_rows.append(entry)
                continue
            if row.get("step"):
                reached = position.get(row["step"])
                if first_bad is not None and (reached is None or first_bad < reached):
                    early = steps[first_bad]
                    entry["reason"] = ("the scenario stopped before this row's evidence: "
                                       "%r recorded %s (%s)" % (
                                           early["name"], early["status"],
                                           early["detail"][:120]))
                    open_rows.append(entry)
                    continue
                records = by_name.get(row["step"], [])
                if not records:
                    entry["reason"] = ("step %r never ran in this scenario, so there is no "
                                       "evidence for this row" % row["step"])
                    open_rows.append(entry)
                    continue
                entry["detail"] = records[-1]["detail"]
                if records[-1]["status"] != "PASS":
                    entry["reason"] = "step %r recorded %s: %s" % (
                        row["step"], records[-1]["status"], records[-1]["detail"][:160])
                    open_rows.append(entry)
                    continue
            if row.get("image"):
                entry["shots"] = named_shot(artifacts, row["image"])
                if not entry["shots"]:
                    entry["reason"] = ("the capture %r this row names is not in the artifacts, "
                                       "so the drive did not reach that screen" % row["image"])
                    open_rows.append(entry)
                    continue
            elif row.get("assertion_only"):
                # The claim is about what a step asserted, and a picture cannot carry it: no
                # photograph of a screen shows that the printer received one Print-Job. The
                # step record is the evidence, and the row still needs it.
                if not row.get("step"):
                    entry["reason"] = ("this row is assertion-only and names no step, so it "
                                       "has no evidence at all")
                    open_rows.append(entry)
                    continue
            elif row.get("step"):
                entry["shots"] = shots_for(artifacts, row["step"])
                if not entry["shots"]:
                    entry["reason"] = ("step %r passed but left no screenshot file, so a "
                                       "picture of it cannot be shown" % row["step"])
                    open_rows.append(entry)
                    continue
            else:
                # A row that names no step and no capture would close on whatever pictures
                # the scenario happened to take. That is how a row about a warning got closed
                # by a picture of the home screen: the pictures were incidental to the claim.
                entry["reason"] = ("this row names neither a step nor a capture, so it would "
                                   "close on whichever pictures the scenario happened to take. "
                                   "Name the step and the capture that prove it")
                open_rows.append(entry)
                continue
            if row.get("fact"):
                # A row about produced bytes is closed by what the bytes are, not by the
                # file being there. The report is check-capture.py's, and a missing report
                # leaves the row open: "no measurement" is not "measured, and it holds".
                fact = row["fact"]
                got = ((report or {}).get("picked") or {}).get(fact.get("key"))
                if got != fact.get("equals"):
                    entry["reason"] = (
                        "the captured document reports %s=%r and this row needs %r%s" % (
                            fact.get("key"), got, fact.get("equals"),
                            "" if report else "; no capture report was produced"))
                    open_rows.append(entry)
                    continue
                entry["detail"] = "%s=%r" % (fact.get("key"), got)
            if row.get("file_glob"):
                entry["files"] = [os.path.basename(path) for path in
                                  sorted(glob.glob(os.path.join(artifacts,
                                                                row["file_glob"])))]
                if entry["kind"] == "F" and not entry["files"]:
                    entry["reason"] = ("this row's evidence is a produced file and %r matched "
                                       "nothing" % row["file_glob"])
                    open_rows.append(entry)
                    continue
            closed.append(entry)
    return closed, open_rows, excluded


# ---------------------------------------------------------------------------
# output
# ---------------------------------------------------------------------------
def render(closed, open_rows, header, excluded=()):
    out = ["# Screenshots, row by row", ""]
    for key in ("run", "commit", "device", "build"):
        if header.get(key):
            out.append("* %s: %s" % (key, header[key]))
    out.append("* closed on this run: **%d** row(s); not closed: **%d**; out of an "
               "emulator's reach: **%d**" % (len(closed), len(open_rows), len(excluded)))
    out.append("")
    out.append("Every row below is closed by emulator evidence, not by a real device. "
               "A screenshot proves a screen rendered; where the claim is a state change, "
               "a refusal or a produced file, the evidence is the record or the file named "
               "beside it.")
    out.append("")
    if closed:
        out.append("| row | kind | scenario | step | image | claim | what the picture does not prove |")
        out.append("|---|---|---|---|---|---|---|")
        for entry in closed:
            image = entry["shots"][0] if entry["shots"] else "(none)"
            out.append("| %s | %s | %s | %s | `%s` | %s | %s |" % (
                entry["id"], KINDS[entry["kind"]], entry["scenario"],
                entry["step"] or "whole scenario", image, entry["claim"],
                entry["does_not_prove"]))
            if entry["kind"] in ("L", "F"):
                # A row that names its own capture is not a record of one step, so the
                # scenario's last record would be a claim about a different screen.
                if entry["kind"] == "L" and entry["detail"] and not entry.get("image"):
                    out.append("| | | | | | printer/app record: %s | |" % entry["detail"][:200])
                if entry["files"]:
                    out.append("| | | | | | produced file(s): %s | |" %
                               ", ".join("`%s`" % name for name in entry["files"]))
        out.append("")
    if open_rows:
        out.append("## Not closed in this run")
        out.append("")
        for entry in open_rows:
            out.append("* **%s** (%s) - %s" % (entry["id"], entry["scenario"], entry["reason"]))
        out.append("")
    if excluded:
        out.append("## Not closable by an emulator run, and why")
        out.append("")
        out.append("These rows are declared in the spec and are not evidence a screenshot "
                   "can supply. They are listed here so the count at the top is not read as "
                   "\"the rest passed\".")
        out.append("")
        for entry in excluded:
            out.append("* **%s** (%s) %s" % (entry["id"], entry["scenario"], entry["claim"]))
            out.append("  * %s" % entry["reason"])
        out.append("")
    return "\n".join(out) + "\n"


# ---------------------------------------------------------------------------
# arithmetic and refusals, no device needed
# ---------------------------------------------------------------------------
def selftest():
    failures = []
    ran = []

    def check(name, condition, detail=""):
        ran.append(name)
        print("  %s  %s%s" % ("PASS" if condition else "FAIL", name,
                              "" if condition else "  " + str(detail)))
        if not condition:
            failures.append(name)

    import tempfile
    root = tempfile.mkdtemp()
    artifacts = os.path.join(root, "artifacts")
    os.makedirs(artifacts)
    for label in ("goto_setup", "share_pdf", "refused"):
        for suffix in ("before", "after"):
            with open(os.path.join(artifacts, "step-%s-%s.png" % (label, suffix)), "wb") as fh:
                fh.write(b"\x89PNG\r\n\x1a\n" + b"x" * 20)

    manifest = {"scenarios": {"healthy": {"rows": [
        {"id": "24.33", "kind": "S", "step": "goto_setup", "claim": "setup loads",
         "does_not_prove": "that the printer printed"},
        {"id": "32.5", "kind": "L", "step": "share_pdf", "claim": "mismatch refused",
         "does_not_prove": "anything about a real printer"},
        {"id": "38.19", "kind": "L", "step": "never_ran", "claim": "certainty shown",
         "does_not_prove": "the printer's own state"},
        {"id": "50.7", "kind": "F", "step": "share_pdf", "file_glob": "*.pdf",
         "claim": "two steps to a job", "does_not_prove": "the elapsed time"},
    ]}}}

    steps = [{"name": "goto_setup", "status": "PASS", "detail": ""},
             {"name": "share_pdf", "status": "PASS", "detail": "sent in 2 taps"}]

    closed, open_rows, excluded = build(manifest, steps, artifacts)
    closed_ids = [entry["id"] for entry in closed]
    open_ids = [entry["id"] for entry in open_rows]

    check("a declared step that passed and has shots is closed",
          "24.33" in closed_ids, closed_ids)
    check("its shots are the pair the drive wrote",
          [entry for entry in closed if entry["id"] == "24.33"][0]["shots"] ==
          ["step-goto_setup-before.png", "step-goto_setup-after.png"],
          [entry for entry in closed if entry["id"] == "24.33"][0]["shots"])
    check("an L row carries the step's own record beside the picture",
          [entry for entry in closed if entry["id"] == "32.5"][0]["detail"] == "sent in 2 taps")
    check("a declared step that never ran is not closed", "38.19" in open_ids, open_ids)
    check("the reason names the step that never ran",
          "never_ran" in [entry for entry in open_rows if entry["id"] == "38.19"][0]["reason"])
    check("an F row with no produced file is not closed", "50.7" in open_ids, open_ids)
    check("the reason names the missing glob",
          "*.pdf" in [entry for entry in open_rows if entry["id"] == "50.7"][0]["reason"])

    failing = [{"name": "goto_setup", "status": "FAIL", "detail": "selector matched nothing"}]
    closed, open_rows, _ = build(manifest, failing, artifacts)
    check("a FAILED step closes nothing even though the shots exist",
          [entry["id"] for entry in closed] == [] and
          any("recorded FAIL" in entry["reason"] and "goto_setup" in entry["reason"]
              for entry in open_rows),
          (closed, open_rows))

    blocked = [{"name": "goto_setup", "status": "BLOCKED", "detail": "no steps file"}]
    closed, open_rows, _ = build(manifest, blocked, artifacts)
    check("a BLOCKED step closes nothing", closed == [], closed)

    empty = os.path.join(root, "empty")
    os.makedirs(empty)
    closed, open_rows, _ = build({"scenarios": {"healthy": {"rows": [
        {"id": "24.33", "kind": "S", "step": "goto_setup", "claim": "x",
         "does_not_prove": "y"}]}}}, steps, empty)
    check("a step that passed with no screenshot file is not closed",
          closed == [] and "screenshot" in open_rows[0]["reason"], open_rows)

    # A row that names no evidence would close on whichever pictures the scenario took.
    # That is the shape that closed a warning row on a picture of the home screen.
    bare = {"scenarios": {"media-mismatch": {"steps_recorded": True, "rows": [
        {"id": "32.5", "kind": "S", "claim": "the mismatch warning appeared",
         "does_not_prove": "the wording"}]}}}
    closed, open_rows, _ = build(bare, steps, artifacts)
    check("a row naming neither a step nor a capture is not closed by the scenario's pictures",
          closed == [] and "neither a step nor a capture" in open_rows[0]["reason"],
          (closed, open_rows))

    # ... and the same row with its own evidence is closed, so the refusal is about the
    # missing evidence and not about the row.
    named = {"scenarios": {"media-mismatch": {"steps_recorded": True, "rows": [
        {"id": "32.5", "kind": "S", "step": "share_pdf", "image": "step-share_pdf-after.png",
         "claim": "the mismatch warning appeared", "does_not_prove": "the wording"}]}}}
    closed, open_rows, _ = build(named, steps, artifacts)
    check("the same row with its own step and capture is closed", len(closed) == 1, open_rows)

    # An assertion-only row is settled by the step record, and a picture cannot stand in
    # for it; it still must name the step.
    asserted = {"scenarios": {"power-cut-mid-job": {"steps_recorded": True, "rows": [
        {"id": "38.19", "kind": "S", "step": "share_pdf", "assertion_only": True,
         "claim": "no reprint", "does_not_prove": "the wording"}]}}}
    closed, open_rows, _ = build(asserted, steps, artifacts)
    check("an assertion-only row closes on its step record with no picture",
          len(closed) == 1 and closed[0]["shots"] == [], (closed, open_rows))

    asserted_bad = {"scenarios": {"power-cut-mid-job": {"steps_recorded": True, "rows": [
        {"id": "38.19", "kind": "S", "assertion_only": True,
         "claim": "no reprint", "does_not_prove": "the wording"}]}}}
    closed, open_rows, _ = build(asserted_bad, steps, artifacts)
    check("an assertion-only row that names no step is not closed",
          closed == [] and "no evidence at all" in open_rows[0]["reason"], (closed, open_rows))

    asserted_failed = {"scenarios": {"power-cut-mid-job": {"steps_recorded": True, "rows": [
        {"id": "38.19", "kind": "S", "step": "goto_setup", "assertion_only": True,
         "claim": "no reprint", "does_not_prove": "the wording"}]}}}
    closed, open_rows, _ = build(asserted_failed, blocked, artifacts)
    check("an assertion-only row whose step was BLOCKED is not closed", closed == [], closed)

    page = render(closed if closed else [], open_rows,
                  {"run": "42", "commit": "abc123", "device": "API 34 emulator"})
    check("the index says the evidence is emulator evidence", "emulator evidence" in page)
    check("the index lists an unclosed row with its reason", "Not closed in this run" in page)
    check("the index names the run", "run: 42" in page)

    closed, open_rows, _ = build(manifest, steps, artifacts, only="healthy")
    check("narrowing to one scenario keeps its rows and drops the others",
          [entry["id"] for entry in closed] == ["24.33", "32.5"], closed)
    closed, open_rows, _ = build(manifest, steps, artifacts, only="no-such-scenario")
    check("a scenario name that matches nothing closes nothing and does not raise",
          closed == [] and open_rows == [], (closed, open_rows))

    # a row closed by what the bytes are, not by the file being present
    with open(os.path.join(artifacts, "produced.pdf"), "wb") as fh:
        fh.write(b"%PDF-1.7\n")
    manifest3 = {"scenarios": {"slides": {"steps_recorded": True, "rows": [
        {"id": "8.55", "kind": "F", "image": "step-goto_setup-before.png",
         "file_glob": "produced.pdf",
         "fact": {"key": "pdf_pages", "equals": 3},
         "claim": "one image per slide", "does_not_prove": "that the image looks like the slide"},
    ]}}}
    report = {"picked": {"pdf_pages": 3, "format": "pdf"}}
    closed, open_rows, _ = build(manifest3, [], artifacts, report=report)
    check("a produced-bytes row closes when the report agrees",
          [entry["id"] for entry in closed] == ["8.55"], (closed, open_rows))
    closed, open_rows, _ = build(manifest3, [], artifacts,
                                 report={"picked": {"pdf_pages": 4}})
    check("it stays open when the report disagrees, and says both numbers",
          closed == [] and "4" in open_rows[0]["reason"] and "3" in open_rows[0]["reason"],
          open_rows)
    closed, open_rows, _ = build(manifest3, [], artifacts, report=None)
    check("it stays open when no report was produced at all",
          closed == [] and "no capture report" in open_rows[0]["reason"], open_rows)

    # a capture the manifest names by hand, and a row that is out of reach
    with open(os.path.join(artifacts, "05-paper-size.png"), "wb") as fh:
        fh.write(b"\x89PNG\r\n\x1a\n" + b"y" * 20)
    manifest2 = {"scenarios": {"healthy": {"rows": [
        {"id": "0.5", "kind": "S", "step": "goto_setup", "image": "05-paper-size.png",
         "claim": "no unsupported option", "does_not_prove": "that the printer printed"},
        {"id": "45.4", "kind": "S", "closable": False,
         "why": "needs a printed page compared to the preview",
         "claim": "Arabic print fidelity", "does_not_prove": "nothing"},
        {"id": "8.37", "kind": "S", "step": "goto_setup", "image": "missing.png",
         "claim": "slide preview", "does_not_prove": "nothing"},
    ]}}}
    closed, open_rows, excluded = build(manifest2, steps, artifacts)
    check("a row naming its own capture is closed by that file",
          [entry["id"] for entry in closed] == ["0.5"], closed)
    check("its image is the file the manifest named, not the step's pair",
          closed[0]["shots"] == ["05-paper-size.png"], closed[0]["shots"])
    check("a row marked out of reach is listed with its reason, not closed",
          [entry["id"] for entry in excluded] == ["45.4"] and
          "printed page" in excluded[0]["reason"], excluded)
    check("a capture that is not in the artifacts leaves the row open",
          [entry["id"] for entry in open_rows] == ["8.37"] and
          "missing.png" in open_rows[0]["reason"], open_rows)
    page = render(closed, open_rows, {"run": "1"}, excluded)
    check("the page carries the out-of-reach rows in their own section",
          "Not closable by an emulator run" in page and "45.4" in page)
    closed_after, open_after, _ = build(manifest2,
        steps + [{"name": "healthy-labeltext", "status": "FAIL", "detail": "no label"}],
        artifacts)
    check("a failure after a row's evidence does not unmake it",
          [entry["id"] for entry in closed_after] == ["0.5"], closed_after)
    closed_before, open_before, _ = build(manifest2,
        [{"name": "healthy", "status": "FAIL", "detail": "probe refused"}] + steps, artifacts)
    check("a failure before a row's evidence leaves it open",
          closed_before == [] and "probe refused" in open_before[0]["reason"], open_before)

    with open(os.path.join(root, "broken.jsonl"), "w") as fh:
        fh.write('{"name": "ok", "status": "PASS"}\nnot json at all\n')
    records = read_steps(os.path.join(root, "broken.jsonl"))
    check("a line the drive wrote badly is kept as UNREADABLE, not dropped",
          [record["status"] for record in records] == ["PASS", "UNREADABLE"], records)

    # The count is the checks that ran. A hardcoded base made the total drift away from
    # the work: the suite grew and the line still said 25.
    print("\n%d checks, %d failed" % (len(ran), len(failures)))
    return 0 if not failures else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--selftest", action="store_true")
    parser.add_argument("--artifacts", default="artifacts")
    parser.add_argument("--rows", default="tools/sim/shots/rows.json")
    parser.add_argument("--out", default=None)
    parser.add_argument("--strict", action="store_true")
    parser.add_argument("--capture-report", default=None,
                        help="check-capture.py's JSON, for rows whose evidence is produced bytes")
    parser.add_argument("--only-scenario", default=None,
                        help="index only this scenario's rows (one matrix job)")
    parser.add_argument("--summary", action="store_true")
    args = parser.parse_args()

    if args.selftest:
        return selftest()

    steps = read_steps(os.path.join(args.artifacts, "steps.jsonl"))
    manifest = read_manifest(args.rows)
    header = {}
    for name in ("run", "commit", "device", "build"):
        path = os.path.join(args.artifacts, "%s.txt" % name)
        if os.path.exists(path):
            header[name] = open(path, encoding="utf-8").read().strip()
    report = None
    if args.capture_report and os.path.exists(args.capture_report):
        with open(args.capture_report, encoding="utf-8") as handle:
            report = json.load(handle)
    closed, open_rows, excluded = build(manifest, steps, args.artifacts,
                                        sim_log_lines(args.artifacts),
                                        only=args.only_scenario, report=report)
    page = render(closed, open_rows, header, excluded)
    if args.out:
        os.makedirs(os.path.dirname(args.out) or ".", exist_ok=True)
        with open(args.out, "w", encoding="utf-8") as handle:
            handle.write(page)
    if args.summary:
        print("closed %d, not closed %d" % (len(closed), len(open_rows)))
        for entry in closed:
            print("  %-7s %-4s %s" % (entry["id"], KINDS[entry["kind"]], entry["scenario"]))
        for entry in open_rows:
            print("  %-7s OPEN %s" % (entry["id"], entry["reason"]))
    if args.strict and open_rows:
        print("%d declared row(s) not closed in this run" % len(open_rows), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
