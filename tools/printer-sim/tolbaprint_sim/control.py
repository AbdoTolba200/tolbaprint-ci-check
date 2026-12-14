"""A control surface for a running device: move its state, read what it holds.

The point is to test states that only exist while something is running - a printer
that goes to stopped mid-job, a scanner that reports busy - without editing a
scenario and restarting the harness. It listens on 127.0.0.1 only: nothing off the
machine can move a device, and the emulator's host alias (10.0.2.2) does not reach
loopback-only listeners, so the app cannot see it either.

    GET  /state                  -> {"state": ..., "state_reasons": [...], "jobs": [...]}
    GET  /counts                 -> how many print jobs arrived, were accepted, were rejected
    POST /state?value=processing -> move the printer-state (idle | processing | stopped)
    GET  /health                 -> {"ok": true, "scenario": ...}
"""

import json
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs

VALID_STATES = ("idle", "processing", "stopped")


class _Handler(BaseHTTPRequestHandler):
    server_version = "tolbaprint-control/1"

    def log_message(self, fmt, *args):  # keep the console quiet
        pass

    def _json(self, status, payload):
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        parsed = urlparse(self.path)
        if parsed.path == "/health":
            self._json(200, {"ok": True, "scenario": self.server.scenario_key})
            return
        if parsed.path == "/state":
            self._json(200, self.server.describe())
            return
        if parsed.path == "/counts":
            self._json(200, self.server.counts())
            return
        self._json(404, {"error": "no such control", "path": parsed.path})

    def do_POST(self):
        parsed = urlparse(self.path)
        if parsed.path == "/arrival-link" and self.server.arrival_link is not None:
            phase = (parse_qs(parsed.query).get("phase") or [""])[0]
            if phase not in ("before", "outage", "recovered", "refired"):
                self._json(400, {"error": "invalid arrival-link phase"})
            else:
                self._json(200, {"phase": self.server.arrival_link.set_phase(phase)})
            return
        if parsed.path != "/state":
            self._json(404, {"error": "no such control", "path": parsed.path})
            return
        value = (parse_qs(parsed.query).get("value") or [""])[0].strip().lower()
        if value not in VALID_STATES:
            self._json(400, {"error": "value must be one of %s" % ", ".join(VALID_STATES),
                             "got": value})
            return
        reason = (parse_qs(parsed.query).get("reason") or [""])[0].strip()
        self.server.set_state(value, reason)
        self._json(200, self.server.describe())


class ControlServer:
    """Owns the HTTP server; the harness gives it the model to move."""

    def __init__(self, model, device, scenario_key, host="127.0.0.1", port=0, arrival_link=None):
        self.model = model
        self.device = device
        self.scenario_key = scenario_key
        self.host = host
        self.port = port
        self.arrival_link = arrival_link
        self._httpd = None
        self._thread = None

    def set_state(self, value, reason=""):
        self.model.state = value
        if reason:
            self.model.state_reasons = [reason]
        elif value == "idle":
            self.model.state_reasons = ["none"]
        # A state the operator set is not a state the job loop may overwrite.
        if hasattr(self.model, "state_pinned"):
            self.model.state_pinned = True

    def describe(self):
        return {
            "state": self.model.state,
            "state_reasons": list(self.model.state_reasons),
            "scenario": self.scenario_key,
            "jobs": self.device.describe().get("jobs", []) if self.device else [],
        }

    def counts(self):
        """What the device has seen, counted.

        A claim that a second print did not happen is settled by counting the requests the
        printer received, and by nothing on a screen: a UI that says "sent once" is the
        app's opinion about itself. The device counts every Print-Job it is handed, so the
        count is here rather than inferred from a job list that a scenario may clear.
        """
        device = self.device
        return {
            "print_jobs_received": getattr(device, "print_jobs_received", None),
            "jobs_accepted": getattr(device, "jobs_accepted", None),
            "jobs_rejected": getattr(device, "jobs_rejected", None),
            "jobs_held": len(getattr(device, "jobs", {}) or {}),
            "scenario": self.scenario_key,
        }

    def start(self):
        server = ThreadingHTTPServer((self.host, self.port), _Handler)
        server.scenario_key = self.scenario_key
        server.arrival_link = self.arrival_link
        server.describe = self.describe
        server.set_state = self.set_state
        server.counts = self.counts
        self._httpd = server
        self.port = server.server_address[1]
        # Not exercised by the self-test, which never starts this listener: the
        # change is the same one line as the IPP server's, and a green CI run is
        # no evidence about this file.
        self._thread = threading.Thread(target=server.serve_forever,
                                       kwargs={"poll_interval": 0.02}, daemon=True)
        self._thread.start()
        return self

    def stop(self):
        if self._httpd:
            try:
                self._httpd.shutdown()
                self._httpd.server_close()
            except Exception:
                pass
            self._httpd = None
