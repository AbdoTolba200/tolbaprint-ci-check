#!/usr/bin/env python3
"""Judge what the APP did, from the printer's wire log and the phone's logcat.

What this can settle without a human: whether the app reached the printer at all,
which protocol it used, what it asked for, whether the printer answered, whether
the app crashed or hung, and whether it stayed alive to the end.

What it cannot settle: anything about what the app put on the screen. Every
scenario prints its JUDGE lines for that, and the screenshot is the evidence.

    assert-app-traffic.py --scenario healthy --log-dir sim-logs --logcat artifacts/logcat.txt

Exit code 0 means every machine-checkable fact held. It never means the app is
correct: read the JUDGE lines before saying anything about behaviour.
"""

import argparse
import glob
import json
import os
import re
import sys

PACKAGE = "com.mtolba.printerhubpro"
WIRE_PROTOCOLS = ("ipp", "ipps", "snmp", "lpd", "raw")

# A heuristic, not a proof. A RAW connection carrying more than this is treated as a document
# rather than a port check or a PJL handshake, because 49100629266's healthy capture shows the
# probe's own connections at 1, 0, 90, 4, 0, 67, 4 and 34 bytes and the fixture PDF is far larger.
# It cannot prove nothing was submitted: a small job, a chunked send, or a RAW submission the sim
# logged without a byte count would all pass it. That the app sent nothing over RAW is proved by
# the printer's own job records, not by this number.
RAW_PROBE_LIMIT = 1024

GREEN = "\033[32m"
RED = "\033[31m"
DIM = "\033[2m"
RESET = "\033[0m"


def load_wire(log_dir):
    files = sorted(glob.glob(os.path.join(log_dir, "*.jsonl")), key=os.path.getmtime)
    if not files:
        return None, []
    entries = []
    with open(files[-1], encoding="utf-8") as handle:
        for line in handle:
            line = line.strip()
            if not line:
                continue
            try:
                entries.append(json.loads(line))
            except ValueError:
                continue
    return files[-1], entries


def count(entries, protocol, needle):
    return sum(1 for e in entries
               if is_traffic(e) and e.get("protocol") == protocol
               and needle in str(e.get("message", "")))


LIFECYCLE = ("listening on", " closed", "scenario ", "DEVICE GONE", "stopped",
             "goodbye", "announcement")


def is_traffic(entry):
    """True when this line records something a client sent, not the simulator's own
    lifecycle. The harness logs "listening on tcp/631" with protocol ipp, and counting
    that as app traffic would make every scenario look exercised."""
    if entry.get("protocol") not in WIRE_PROTOCOLS:
        return False
    message = str(entry.get("message", ""))
    return not any(marker in message for marker in LIFECYCLE)


def protocols_used(entries):
    return sorted({e.get("protocol") for e in entries if is_traffic(e)})


def logcat_text(path):
    try:
        with open(path, encoding="utf-8", errors="replace") as handle:
            return handle.read()
    except OSError:
        return ""


class Result:
    def __init__(self, scenario):
        self.scenario = scenario
        self.results = []
        self.judge = []

    def check(self, name, ok, detail=""):
        self.results.append((name, bool(ok), detail))
        mark = (GREEN + "PASS" + RESET) if ok else (RED + "FAIL" + RESET)
        print("  %s  %-62s %s" % (mark, name, "" if ok else detail), flush=True)
        return ok

    def skip(self, name, why):
        # A check that could not be attempted is not a pass and not a failure.
        self.results.append((name, True, why))
        self.skipped = getattr(self, "skipped", 0) + 1
        print("  %s  %-62s %s" % (DIM + "SKIP" + RESET, name, why), flush=True)
        return True

    def must_judge(self, what, look_for):
        self.judge.append((what, look_for))

    def failures(self):
        return [r for r in self.results if not r[1]]


def crash_checks(result, logcat, have_logcat=True, stream=""):
    if not have_logcat:
        # Without logcat these three cannot be attempted. Saying so is the point:
        # a skipped check is not a passed one.
        result.skip("the app did not crash", "no logcat supplied, nothing checked")
        result.skip("the app did not hang (no ANR)", "no logcat supplied, nothing checked")
        result.skip("the app was started by the harness", "no logcat supplied, nothing checked")
        return
    both = logcat + "\n" + stream
    fatal = re.findall(r"FATAL EXCEPTION|AndroidRuntime: FATAL", both)
    result.check("the app did not crash", not fatal,
                 "%d fatal exception line(s) in logcat" % len(fatal))
    anr = re.findall(r"ANR in %s" % re.escape(PACKAGE), both)
    result.check("the app did not hang (no ANR)", not anr,
                 "%d ANR line(s) in logcat" % len(anr))
    # The start line is looked for in every capture supplied, and the check says which one
    # answered. A `-d` dump taken at the end of a 22-minute run has usually rolled the launch out
    # of its buffer: 49100629266's start line was in the stream while artifacts/logcat.txt had
    # none. The stream itself rolls once past its cap, so on a 62-minute run the line can be in
    # <file>.1 and in neither the live stream nor the dump: 49226435686's was, and the workflow
    # now passes the rolled capture as a second --logcat-stream. The pattern
    # needs no change - modern Android writes "ActivityTaskManager: START u0 {cmp=<pkg>/<activity>}",
    # which the existing "START u0.*<pkg>" arm already matches.
    start = re.compile(r"Displayed %s|START u0.*%s" % (re.escape(PACKAGE), re.escape(PACKAGE)))
    started = bool(start.search(both))
    where = ("the logcat stream" if stream and start.search(stream)
             else "the logcat dump" if start.search(logcat) else "")
    result.check("the app was started by the harness", started,
                 "no activity start line in %s" % (where or "either capture"))


def main(argv=None):
    parser = argparse.ArgumentParser()
    parser.add_argument("--scenario", required=True)
    parser.add_argument("--log-dir", required=True)
    parser.add_argument("--logcat", help="the device logcat dump; without it the "
                                         "three logcat checks are skipped, not passed")
    parser.add_argument("--logcat-stream", action="append",
                        help="the logcat written from the start of the job by "
                             "tools/sim/logcat-stream.sh; preferred for the startup line, "
                             "because a -d dump taken at the end of a long run has rolled. "
                             "Repeatable, and the rolled capture must be passed too: past "
                             "its cap the stream rolls once to <file>.1 and keeps writing "
                             "to <file>, so on a long run the launch line is in the rolled "
                             "one - run 49226435686's was, 134 lines of it, while both the "
                             "live stream and the dump had none")
    parser.add_argument("--rounds", type=int, default=3,
                        help="how many submissions the repeat-print scenario makes")
    parser.add_argument("--snmp", choices=("expect", "skip"), default="expect",
                        help="skip: SNMP cannot be reached in this run, so the SNMP "
                             "checks are skipped and said to be skipped")
    args = parser.parse_args(argv)

    scenario = args.scenario
    log_path, entries = load_wire(args.log_dir)
    if args.logcat and not os.path.isfile(args.logcat):
        print("no such logcat file: %s" % args.logcat, file=sys.stderr)
        return 2
    logcat = logcat_text(args.logcat) if args.logcat else ""
    stream = ""
    for path in args.logcat_stream or []:
        if not os.path.isfile(path):
            print("no such logcat stream file: %s" % path, file=sys.stderr)
            return 2
        stream += "\n" + logcat_text(path)
    result = Result(scenario)

    print("Scenario: %s" % scenario)
    print("Wire log: %s" % (log_path or "none written"))
    print("Protocols the app used: %s" % (", ".join(protocols_used(entries)) or "none"))
    print("-" * 78)

    crash_checks(result, logcat, have_logcat=bool(args.logcat or stream), stream=stream)

    if scenario == "healthy":
        result.check("the app asked for the printer's attributes over IPP",
                     count(entries, "ipp", "Get-Printer-Attributes request-id=") >= 1,
                     "no Get-Printer-Attributes in the wire log")
        result.check("the printer answered successfully",
                     count(entries, "ipp", "-> successful-ok") >= 1,
                     "no successful answer in the wire log")
        if args.snmp == "skip":
            result.skip("the app also read SNMP", "SNMP is UDP and adb reverse is TCP "
                        "only, so this run cannot reach it; not checked")
        else:
            result.check("the app also read SNMP",
                         count(entries, "snmp", "") >= 1,
                         "no SNMP request reached the printer")
        result.must_judge("capabilities on screen match the device",
                          "media A4/Letter/Legal, one-sided and two-sided-long-edge, "
                          "PDF/PS/PWG/JPEG, monochrome only, toner 4200/10000 and drum "
                          "8800/10000, Tray 1 A4 180/250")
        result.must_judge("no invented values",
                          "no colour, no duplex default, no formats beyond the four, "
                          "no supply percentage the device did not send")

    elif scenario == "no-media":
        result.check("the app asked for the printer's attributes",
                     count(entries, "ipp", "Get-Printer-Attributes request-id=") >= 1,
                     "no Get-Printer-Attributes in the wire log")
        result.must_judge("the paper list is empty and says so",
                          "no A4/Letter/any size, no tray, no paper level; the screen "
                          "states that the printer reported no media rather than showing "
                          "a default")
        result.must_judge("a job is still possible or refused with a reason",
                          "either a Print-Job with no media attribute, or a refusal that "
                          "names the missing paper")

    elif scenario == "refuses-job":
        sent = count(entries, "ipp", "Print-Job request-id=")
        refused = count(entries, "ipp", "-> client-error-not-possible")
        result.check("the app sent the job and the printer refused it",
                     sent >= 1 and refused >= 1,
                     "Print-Job requests: %d, refusals logged: %d" % (sent, refused))
        result.must_judge("the refusal is reported as the printer's refusal",
                          "the message names the printer refusing the job, with the "
                          "device's state reason (media needed); not 'network error', "
                          "not 'printed', not 'queued'")
        result.must_judge("the printer is shown as stopped / not accepting jobs",
                          "state stopped, accepting-jobs false, reason media-needed")

    elif scenario == "offline":
        reached = [e for e in entries if is_traffic(e)]
        result.check("nothing was listening, so nothing was served",
                     not reached,
                     "%d request(s) somehow reached a closed port" % len(reached))
        result.must_judge("unreachable is reported as unreachable",
                          "every transport tried is listed as not reachable; no cached "
                          "capabilities, supplies or state shown as current; no job "
                          "reported as sent")

    elif scenario == "self-signed-tls":
        tls = [e for e in entries if e.get("protocol") == "ipps"]
        plain = count(entries, "ipp", "Get-Printer-Attributes request-id=")
        result.check("the app tried the TLS endpoint",
                     bool(tls),
                     "no IPPS handshake or request reached the printer")
        answered = count(entries, "ipps", "Get-Printer-Attributes request-id=")
        result.check("either the handshake completed or it was refused, and the log says which",
                     answered >= 1 or count(entries, "ipps", "TLS handshake failed") >= 1,
                     "the IPPS log has neither an answer nor a handshake failure")
        result.must_judge("the certificate decision is stated",
                          "trusted by the user / pinned by fingerprint / refused with a "
                          "reason; and never 'valid certificate'")
        result.must_judge("no silent downgrade",
                          "if it fell back to plain IPP (%d request(s) on 631), the screen "
                          "must not present that as secure" % plain)

    elif scenario == "out-of-range-values":
        result.check("the app read the device's attributes",
                     count(entries, "ipp", "Get-Printer-Attributes request-id=") >= 1,
                     "no Get-Printer-Attributes in the wire log")
        if args.snmp == "skip":
            result.skip("the app read SNMP as well", "SNMP is UDP and adb reverse is TCP "
                        "only, so this run cannot reach it; not checked")
        else:
            result.check("the app read SNMP as well",
                         count(entries, "snmp", "") >= 1,
                         "no SNMP request reached the printer")
        result.must_judge("out-of-range values are clamped, not displayed",
                          "toner shown as full (not 250%), drum as unknown or empty (not "
                          "-0.05%), tray as full (not 400%); A5 not offered as a "
                          "supported size although it is ready in the tray")
        result.must_judge("the screen still works",
                          "no blank capability screen, no crash, no spinner that never ends")

    elif scenario == "answers-nothing":
        ignored = count(entries, "ipp", "request received and ignored")
        result.check("the app sent a request and the printer never answered",
                     ignored >= 1,
                     "the printer logged no ignored request, so the app never got that far")
        result.check("the app gave up instead of hanging",
                     not re.search(r"ANR in %s" % re.escape(PACKAGE), logcat),
                     "the app hung waiting for the silent printer")
        result.must_judge("the silence is reported as no answer",
                          "the screen says the printer did not answer (timeout / "
                          "unconfirmed); it does not show capabilities, does not say "
                          "the printer is offline for good, and does not claim a job "
                          "printed")

    elif scenario == "repeat-print":
        # What the wire can prove: one Print-Job per round, each answered, and nothing submitted on
        # the transports this scenario does not drive. What it cannot: the copies value. The log
        # records the operation and its status ("Print-Job request-id=N from ...", "Print-Job ->
        # successful-ok (0x0000)"), not the job's attributes - so the copies assertion stays where it
        # is, in the step against the printer's own counters, and is not restated here as a weaker
        # claim.
        rounds = args.rounds
        jobs = count(entries, "ipp", "Print-Job request-id=")
        answered = count(entries, "ipp", "Print-Job -> successful-ok")
        result.check("the app sent one Print-Job per round",
                     jobs == rounds,
                     "Print-Job requests: %d, rounds: %d" % (jobs, rounds))
        result.check("every Print-Job was answered by the printer",
                     answered == jobs and jobs >= 1,
                     "Print-Job answers: %d, requests: %d" % (answered, jobs))
        lpd_jobs = count(entries, "lpd", "job complete for queue")
        result.check("nothing was submitted over LPD", lpd_jobs == 0,
                     "%d LPD job(s) completed; this scenario drives IPP only" % lpd_jobs)
        big_raw = []
        for entry in entries:
            if entry.get("protocol") != "raw" or not is_traffic(entry):
                continue
            found = re.search(r"received (\d+) bytes", str(entry.get("message", "")))
            if found and int(found.group(1)) > RAW_PROBE_LIMIT:
                big_raw.append(int(found.group(1)))
        result.check("nothing document-sized was sent over RAW (heuristic: > %d bytes)"
                     % RAW_PROBE_LIMIT, not big_raw,
                     "RAW connection(s) carried %s bytes; this scenario drives IPP only. A size "
                     "heuristic, not proof: the printer's own job records prove what was submitted"
                     % (", ".join(str(n) for n in big_raw) or "no"))
        result.must_judge("the copies count and settings were the same in every round",
                          "the printer's own job records show one job per round with the same "
                          "copies and paper, and the screen reports what the printer said rather "
                          "than estimating it")
        result.must_judge("a second submission is the person's, not a resend",
                          "any extra job is tied to a deliberate action in the run; a suspected "
                          "replay is stated as suspected, not as fact")

    else:
        result.check("the scenario has machine checks defined", False,
                     "no rules for %r; add them to assert-app-traffic.py" % scenario)

    print("-" * 78)
    failures = result.failures()
    skipped = getattr(result, "skipped", 0)
    print("%d machine checks, %d failed, %d skipped"
          % (len(result.results), len(failures), skipped))
    if result.judge:
        print("\nWhat a person still has to judge from the screenshot:")
        for what, look_for in result.judge:
            print("  - %s" % what)
            print("    %s%s%s" % (DIM, look_for, RESET))
    if failures:
        print("\nFailures:")
        for name, _ok, detail in failures:
            print("  %s  %s" % (name, detail))
        return 1
    print("\nEvery machine check held. That is not a pass: read the JUDGE lines.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
