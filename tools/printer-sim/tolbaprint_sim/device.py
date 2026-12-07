"""Job state and per-scenario policy for one simulated printer.

A job only moves through states a real printer would use (RFC 8011 5.3.7):
pending(3) -> processing(5) -> completed(9), or pending-held(4), or stopped(6).
Nothing here marks a job printed unless the simulated device actually finished
it, and the harness never reports a job state the app did not ask for.
"""

import threading
import time

from . import ipp


STATE_PENDING = 3
STATE_PENDING_HELD = 4
STATE_PROCESSING = 5
STATE_PROCESSING_STOPPED = 6
STATE_CANCELED = 7
STATE_ABORTED = 8
STATE_COMPLETED = 9

STATE_NAMES = {
    STATE_PENDING: "pending",
    STATE_PENDING_HELD: "pending-held",
    STATE_PROCESSING: "processing",
    STATE_PROCESSING_STOPPED: "processing-stopped",
    STATE_CANCELED: "canceled",
    STATE_ABORTED: "aborted",
    STATE_COMPLETED: "completed",
}


class Job:
    def __init__(self, job_id, name, state, reasons, k_octets=0, media="",
                 copies=1, fmt="", user="tolbaprint"):
        self.id = job_id
        self.name = name
        self.state = state
        self.reasons = list(reasons or ["none"])
        self.k_octets = k_octets
        self.media = media
        self.copies = copies
        self.format = fmt
        self.user = user
        self.impressions = 0
        self.sheets = 0
        self.created = time.time()
        self.completed_at = None

    def attributes(self):
        attrs = [
            ("job-id", ipp.TAG_INTEGER, self.id),
            ("job-uri", ipp.TAG_URI, "ipp://localhost/jobs/%d" % self.id),
            ("job-state", ipp.TAG_ENUM, self.state),
        ]
        for reason in self.reasons:
            attrs.append(("job-state-reasons", ipp.TAG_KEYWORD, reason))
        attrs.append(("job-name", ipp.TAG_NAME, self.name))
        attrs.append(("job-originating-user-name", ipp.TAG_NAME, self.user))
        attrs.append(("job-k-octets", ipp.TAG_INTEGER, self.k_octets))
        attrs.append(("job-impressions-completed", ipp.TAG_INTEGER, self.impressions))
        attrs.append(("job-media-sheets-completed", ipp.TAG_INTEGER, self.sheets))
        attrs.append(("job-printer-uri", ipp.TAG_URI, "ipp://localhost/ipp/print"))
        attrs.append(("time-at-creation", ipp.TAG_INTEGER, int(self.created)))
        return attrs

    def describe(self):
        return {
            "id": self.id,
            "name": self.name,
            "state": self.state,
            "state_name": STATE_NAMES.get(self.state, "unknown"),
            "reasons": self.reasons,
            "format": self.format,
            "media": self.media,
            "copies": self.copies,
            "k_octets": self.k_octets,
        }


class Device:
    """One printer: its model, its job queue, and the scenario policy."""

    def __init__(self, model, policy=None, log=None):
        self.model = model
        self.policy = dict(policy or {})
        self.log = log or (lambda *a, **k: None)
        self.jobs = {}
        self._next_job_id = self.policy.get("first_job_id", 100)
        self._lock = threading.Lock()
        self.print_jobs_received = 0
        self.jobs_accepted = 0
        self.jobs_rejected = 0
        self.auth_failures = 0
        self.auth_successes = 0
        self.print_requests = []
        self.on_job_accepted = None
        for job in self.policy.get("initial_jobs", []):
            created = Job(job["id"], job.get("name", "held job"),
                          job.get("state", STATE_PENDING_HELD),
                          job.get("reasons", ["job-hold-until-specified"]),
                          job.get("k_octets", 12), job.get("media", ""),
                          job.get("copies", 1), job.get("format", "application/pdf"))
            self.jobs[created.id] = created
            self._next_job_id = max(self._next_job_id, created.id + 1)
        self._timer = None
        self._stop = threading.Event()
        if self.policy.get("complete_after") is not None:
            self._timer = threading.Thread(target=self._complete_loop, daemon=True)
            self._timer.start()

    # ---- lifecycle ------------------------------------------------------
    def stop(self):
        self._stop.set()

    def _complete_loop(self):
        delay = float(self.policy.get("complete_after", 2.0))
        while not self._stop.is_set():
            time.sleep(0.2)
            now = time.time()
            with self._lock:
                for job in self.jobs.values():
                    if job.state == STATE_PENDING and now - job.created >= delay:
                        job.state = STATE_PROCESSING
                        job.reasons = ["job-printing"]
                    elif job.state == STATE_PROCESSING and now - job.created >= delay * 2:
                        if self.policy.get("complete_jobs", True):
                            job.state = STATE_COMPLETED
                            job.reasons = ["job-completed-successfully"]
                            job.impressions = self.policy.get("impressions", 1)
                            job.sheets = self.policy.get("sheets", 1)
                            job.completed_at = now
                            if getattr(self.model, "state_machine", False) and not getattr(self.model, "state_pinned", False):
                                still_busy = any(j.state in (STATE_PENDING, STATE_PROCESSING)
                                                 for j in self.jobs.values())
                                if not still_busy:
                                    self.model.state = "idle"
                                    self.model.state_reasons = ["none"]

    # ---- IPP: printer attributes ---------------------------------------
    def printer_attributes(self, requested=None):
        attrs = self.model.printer_attributes(queued_jobs=self.queued_job_count())
        if requested:
            attrs = ipp.filter_attributes(attrs, requested)
        return attrs

    def queued_job_count(self):
        return sum(1 for job in self.jobs.values()
                   if job.state in (STATE_PENDING, STATE_PENDING_HELD, STATE_PROCESSING))

    # ---- IPP: operations ------------------------------------------------
    def print_job(self, request):
        """Return (status, job_attributes, unsupported_attributes).

        unsupported_attributes is what goes into the Unsupported Attributes group
        that RFC 8011 4.1.7 requires alongside a 0x040B status.
        """
        self.print_jobs_received += 1
        document = request.document
        fmt = request.get("document-format") or ""
        media = request.get("media") or ""
        copies = request.get("copies") or 1
        name = request.get("job-name") or "Untitled"
        # The password value is never kept or logged: only the fact that one was
        # sent and how long it was. The JSONL log is handed to other people.
        password = request.get("job-password")
        self.print_requests.append({
            "name": name,
            "format": fmt,
            "media": media,
            "copies": copies,
            "document_bytes": len(document),
            "document_head": document[:8].hex(),
            "password_present": password is not None,
            "password_length": len(password) if password else 0,
        })

        if password is not None and self.policy.get("reject_job_password"):
            self.jobs_rejected += 1
            self.log("ipp", "Print-Job rejected: job-password supplied but this device "
                            "does not support secure print (%d octets, value not logged)"
                     % len(password))
            # RFC 8011 4.1.7: an unsupported attribute is returned in the
            # Unsupported Attributes group with the out-of-band value 'unsupported'.
            return 0x040B, [], [("job-password", ipp.TAG_UNSUPPORTED, None)]

        reject_formats = self.policy.get("reject_formats") or []
        if fmt and fmt in reject_formats:
            self.jobs_rejected += 1
            self.log("ipp", "Print-Job rejected: document-format %s not supported" % fmt)
            return 0x040A, [], []

        forced = self.policy.get("print_job_status")
        if forced is not None:
            self.jobs_rejected += 1
            self.log("ipp", "Print-Job refused with %s" % ipp.STATUS.get(forced, forced))
            return forced, [], []

        unsupported_media = self.policy.get("reject_media") or []
        if media and media in unsupported_media:
            self.jobs_rejected += 1
            return 0x040B, [], [("media", ipp.TAG_UNSUPPORTED, None)]

        with self._lock:
            job_id = self._next_job_id
            self._next_job_id += 1
            if self.policy.get("hold_new_jobs"):
                state, reasons = STATE_PENDING_HELD, ["job-hold-until-specified"]
            else:
                state, reasons = STATE_PENDING, ["none"]
            job = Job(job_id, name, state, reasons, k_octets=len(document) // 1024,
                      media=media, copies=copies, fmt=fmt)
            self.jobs[job_id] = job
            self.jobs_accepted += 1
        # Opt-in per scenario: a device that moves to processing when it takes a job.
        # Off by default because the existing scenarios pin a state for their own
        # assertions, and moving it under them would change what they measure.
        if getattr(self.model, "state_machine", False) and not getattr(self.model, "state_pinned", False):
            self.model.state = "processing"
            self.model.state_reasons = ["job-printing"]
        self.log("ipp", "Print-Job accepted: id=%d name=%r format=%s media=%s bytes=%d"
                 % (job_id, name, fmt or "(none)", media or "(none)", len(document)))
        if self.on_job_accepted:
            self.on_job_accepted(self)
        return 0x0000, job.attributes(), []

    def get_jobs(self, request):
        which = request.get("which-jobs") or "not-completed"
        limit = request.get("limit")
        groups = []
        for job in sorted(self.jobs.values(), key=lambda j: j.id):
            if which == "completed" and job.state != STATE_COMPLETED:
                continue
            if which == "not-completed" and job.state == STATE_COMPLETED:
                continue
            groups.append(job.attributes())
            if limit and len(groups) >= int(limit):
                break
        return 0x0000, groups

    def get_job_attributes(self, request):
        job_id = request.get("job-id")
        if job_id is None:
            return 0x0400, []
        job = self.jobs.get(int(job_id))
        if job is None:
            return 0x0406, []
        return 0x0000, job.attributes()

    def cancel_job(self, request):
        job_id = request.get("job-id")
        if job_id is None:
            return 0x0400, []
        job = self.jobs.get(int(job_id))
        if job is None:
            return 0x0406, []
        if job.state in (STATE_COMPLETED, STATE_CANCELED, STATE_ABORTED):
            return 0x0404, []  # client-error-not-possible
        job.state = STATE_CANCELED
        job.reasons = ["job-canceled-by-user"]
        return 0x0000, []

    def validate_job(self, request):
        fmt = request.get("document-format") or ""
        reject_formats = self.policy.get("reject_formats") or []
        if fmt and fmt in reject_formats:
            return 0x040A, []
        forced = self.policy.get("print_job_status")
        if forced is not None:
            return forced, []
        return 0x0000, []

    def describe(self):
        return {
            "jobs": [job.describe() for job in sorted(self.jobs.values(), key=lambda j: j.id)],
            "print_jobs_received": self.print_jobs_received,
            "jobs_accepted": self.jobs_accepted,
            "jobs_rejected": self.jobs_rejected,
            "auth_failures": self.auth_failures,
            "auth_successes": self.auth_successes,
            "print_requests": self.print_requests,
        }
