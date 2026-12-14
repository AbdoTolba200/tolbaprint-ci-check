"""Wire observation for an app-side arrival hold, not a printer-side Release-Job."""
import json
import threading


class ArrivalLink:
    def __init__(self, wire_log):
        self.log = wire_log
        self.phase = "before"
        self.lock = threading.Lock()

    def set_phase(self, phase):
        with self.lock:
            self.phase = phase
            self.log("arrival-wire", json.dumps({"phase": phase, "event": "phase"}))
            return phase

    def observe(self, operation, request_id):
        with self.lock:
            blocked = self.phase == "outage"
            self.log("arrival-wire", json.dumps({
                "event": "request", "phase": self.phase, "operation": operation,
                "requestId": request_id, "blockedByFixture": blocked,
            }))
            return blocked


def verify(entries):
    """Decide from the recorder's own records, not from job counts or hold UI."""
    events = [json.loads(row["message"]) for row in entries if row["protocol"] == "arrival-wire"]
    phases = [row["phase"] for row in events if row["event"] == "phase"]
    requests = [row for row in events if row["event"] == "request"]
    payload = {"Print-Job", "Send-Document", "Create-Job"}
    for row in requests:
        if row["operation"] in payload and row["phase"] != "refired":
            return 1, "premature %s attempt during %s (request-id=%s); rejection is not a hold" % (
                row["operation"], row["phase"], row["requestId"])
    if phases != ["before", "outage", "recovered", "refired"]:
        return 2, "missing or out-of-order recorder phase markers"
    for phase in phases[:3]:
        if not any(row["phase"] == phase and row["operation"] == "Get-Printer-Attributes"
                   and row["blockedByFixture"] == (phase == "outage") for row in requests):
            return 2, "missing recorder probe for %s" % phase
    sent = [row for row in requests if row["operation"] in payload]
    if len(sent) != 1 or sent[0]["operation"] != "Print-Job":
        return 1, "expected exactly one Print-Job after the second condition signal; observed %s" % sent
    accepted = [row for row in entries if row["protocol"] == "ipp"
                and row["message"].startswith("Print-Job accepted:")]
    if len(accepted) != 1:
        return 1, "expected one backend acceptance; observed %d" % len(accepted)
    return 0, "no submission before the second condition signal; one Print-Job accepted after it"


if __name__ == "__main__":
    import sys

    if len(sys.argv) != 2:
        raise SystemExit("usage: python3 -m tolbaprint_sim.arrival_wire WIRE.jsonl")
    try:
        with open(sys.argv[1], encoding="utf-8") as stream:
            status, detail = verify([json.loads(line) for line in stream if line.strip()])
    except (ValueError, OSError, KeyError) as exc:
        status, detail = 2, "cannot read recorder evidence: %s" % exc
    print(("PASS", "FAIL", "BLOCKED")[status] + " [arrival-hold-wire]: " + detail)
    raise SystemExit(status)
