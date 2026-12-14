"""Keep what the app actually sent, as files, next to the wire log.

The wire log records that something happened ("Print-Job accepted, 18 bytes"). This
module records what happened: the request body as it arrived, the attributes it
carried, the document's format and hash, and the bytes themselves - so a report can
say "here is what we sent" rather than "the job completed".

Layout, all under one directory:

    index.jsonl                 one line per captured item, in arrival order
    ipp/003-Print-Job.bin       the IPP request body exactly as received
    ipp/003-Print-Job.json      the same request parsed: operation, attributes, job
                                attributes, document format, size, sha256
    ipp/003-Print-Job.document  the document bytes (first max_payload bytes)
    raw/004-9100.bin            the first max_payload bytes that arrived on 9100
    raw/004-9100.json           peer, size, sha256 of the whole payload, first bytes
    lpd/005-lp.bin              the control file and data for one LPD job

Nothing here decides anything: a capture failure must never change what the device
answers, so every write is guarded and reported through the wire log instead.
"""

import hashlib
import json
import os
import threading


class Capture:
    def __init__(self, directory, max_payload=65536, log=None):
        self.dir = directory
        self.max_payload = max_payload
        self.log = log
        self._lock = threading.Lock()
        self._seq = 0
        for sub in ("ipp", "raw", "lpd"):
            os.makedirs(os.path.join(directory, sub), exist_ok=True)
        self.index_path = os.path.join(directory, "index.jsonl")
        open(self.index_path, "a", encoding="utf-8").close()

    # ---- plumbing -------------------------------------------------------
    def _next(self):
        with self._lock:
            self._seq += 1
            return self._seq

    def _write(self, kind, base, suffix, data):
        path = os.path.join(self.dir, kind, base + suffix)
        try:
            with open(path, "wb") as handle:
                handle.write(data)
            return os.path.relpath(path, self.dir)
        except OSError as exc:
            self._note("capture write failed for %s: %s" % (path, exc))
            return None

    def _record(self, entry):
        try:
            with self._lock:
                with open(self.index_path, "a", encoding="utf-8") as handle:
                    handle.write(json.dumps(entry, ensure_ascii=False) + "\n")
        except OSError as exc:
            self._note("capture index write failed: %s" % exc)

    def _note(self, message):
        if self.log:
            try:
                self.log("capture", message)
            except Exception:
                pass

    # ---- IPP ------------------------------------------------------------
    def ipp(self, operation, body, request, status, peer, response=None):
        """One IPP request: the bytes, the parsed attributes, the document, the answer.

        The answer is recorded because it is where the printer names the job it created
        (job-id / job-uri). A check that wants the printer's own record of a job has to join
        on that id; without it the only available handle is a position in the queue, which
        another job can occupy.
        """
        seq = self._next()
        base = "%03d-%s" % (seq, operation.replace(" ", "-"))
        entry = {
            "seq": seq, "kind": "ipp", "operation": operation, "peer": peer,
            "status": "0x%04x" % status, "bytes": len(body),
            "body_sha256": hashlib.sha256(body).hexdigest(),
            "request": request.describe() if hasattr(request, "describe") else {},
            "response": dict(response or {}),
            "files": {},
        }
        entry["files"]["body"] = self._write("ipp", base, ".bin", body)
        document = getattr(request, "document", b"") or b""
        if document:
            entry["document"] = {
                "bytes": len(document),
                "sha256": hashlib.sha256(document).hexdigest(),
                "format": request.get("document-format") or "",
                "head_hex": document[:16].hex(),
                "truncated": len(document) > self.max_payload,
            }
            entry["files"]["document"] = self._write(
                "ipp", base, ".document", document[:self.max_payload])
        meta = json.dumps(entry, indent=2, ensure_ascii=False).encode("utf-8")
        entry["files"]["json"] = self._write("ipp", base, ".json", meta)
        self._record(entry)
        return entry

    # ---- RAW 9100 -------------------------------------------------------
    def raw(self, payload, peer, port=9100, kind="raw"):
        seq = self._next()
        base = "%03d-%s" % (seq, port or kind)
        entry = {
            "seq": seq, "kind": kind, "port": port, "peer": peer,
            "bytes": len(payload),
            "sha256": hashlib.sha256(payload).hexdigest(),
            "truncated": len(payload) > self.max_payload,
            "files": {},
        }
        entry["files"]["body"] = self._write("raw", base, ".bin", payload[:self.max_payload])
        meta = json.dumps(entry, indent=2, ensure_ascii=False).encode("utf-8")
        entry["files"]["json"] = self._write("raw", base, ".json", meta)
        self._record(entry)
        return entry

    # ---- LPD ------------------------------------------------------------
    def lpd(self, queue, control, payload, peer):
        seq = self._next()
        base = "%03d-%s" % (seq, queue or "lp")
        control = control or b""
        entry = {
            "seq": seq, "kind": "lpd", "queue": queue, "peer": peer,
            "control_bytes": len(control),
            # The control file is text (RFC 1179 section 7.2): job name, host,
            # the "f" line naming the data file and its size.
            "control": control.decode("latin-1", "replace"),
            "bytes": len(payload),
            "sha256": hashlib.sha256(payload).hexdigest(),
            "truncated": len(payload) > self.max_payload,
            "files": {},
        }
        entry["files"]["control"] = self._write("lpd", base, ".control", control)
        entry["files"]["body"] = self._write("lpd", base, ".bin", payload[:self.max_payload])
        meta = json.dumps(entry, indent=2, ensure_ascii=False).encode("utf-8")
        entry["files"]["json"] = self._write("lpd", base, ".json", meta)
        self._record(entry)
        return entry

    # ---- reporting ------------------------------------------------------
    def summary(self):
        entries = []
        try:
            with open(self.index_path, "r", encoding="utf-8") as handle:
                for line in handle:
                    line = line.strip()
                    if line:
                        entries.append(json.loads(line))
        except (OSError, ValueError):
            pass
        counts = {}
        for entry in entries:
            counts[entry["kind"]] = counts.get(entry["kind"], 0) + 1
        formats = sorted({e["document"]["format"] for e in entries
                          if e.get("document", {}).get("format")})
        return {"dir": self.dir, "counts": counts, "document_formats": formats,
                "items": len(entries)}
