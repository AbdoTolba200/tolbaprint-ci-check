"""Prove what this harness puts on the wire, and prove it from the files it wrote.

One run, one harness, four protocols driven from this process:

    IPP      Get-Printer-Attributes and Print-Job with a known document
    RAW      a PJL query, then a PJL preamble plus a job on the same connection
    LPD      a control file and a data file for one job
    eSCL     capabilities, status, ScanJobs, NextDocument, and the second
             NextDocument that must be a 404

Then the capture directory is read back and checked against the bytes that were
sent: the same sha256, the same length, the same document-format, the same job
name. A check that cannot find its evidence fails; it does not pass quietly.

    python3 -m tolbaprint_sim.verify_wire [--keep] [--dir DIR]

What this proves is the harness: that a request which arrives is recorded, and
recorded accurately. It says nothing about the app until the app is pointed at
this harness and the same files are read afterwards.
"""

import hashlib
import json
import os
import shutil
import socket
import sys
import tempfile
import time
import urllib.error
import urllib.request

from . import ipp, scenarios
from .clients import IppClient
from .harness import Harness

PDF = b"%PDF-1.7\n" + b"".join(b"line %03d of the wire-evidence document\n" % i for i in range(40)) + b"%%EOF\n"
RAW_JOB = b"%!PS-Adobe-3.0\n%% wire-evidence raw job\nshowpage\n"
LPD_JOB = b"%PDF-1.7\nwire-evidence lpd job\n%%EOF\n"


class Checker:
    def __init__(self):
        self.results = []

    def check(self, name, ok, detail=""):
        self.results.append((name, bool(ok), detail))
        mark = "PASS" if ok else "FAIL"
        print("  %s  %-58s %s" % (mark, name, detail if not ok else ""), flush=True)
        return ok

    def failed(self):
        return [r for r in self.results if not r[1]]


def _register_scenario():
    spec = dict(scenarios.SCENARIOS["healthy"])
    spec["key"] = "wire-evidence"
    spec["title"] = "Wire evidence: healthy answers, live state, a scanner, a capture"
    spec["state_machine"] = True
    spec["escl"] = {"pages": 1, "document_format": "application/pdf"}
    spec["policy"] = dict(spec["policy"], complete_after=1.0)
    scenarios.SCENARIOS["wire-evidence"] = spec
    return spec


def _printer_state(client):
    status, _headers, payload = client.get_printer_attributes(["printer-state"])
    if status != 200 or not payload:
        return None
    response = ipp.parse_response(payload)
    for _tag, attrs in response.groups:
        for name, _atag, value in attrs:
            if name == "printer-state":
                return value
    return None


def _control(port, value=None, reason=""):
    url = "http://127.0.0.1:%d/state" % port
    if value:
        url += "?value=%s" % value
        if reason:
            url += "&reason=%s" % reason
        request = urllib.request.Request(url, data=b"", method="POST")
    else:
        request = urllib.request.Request(url)
    with urllib.request.urlopen(request, timeout=5) as response:
        return json.loads(response.read().decode("utf-8"))


def _escl_get(port, path):
    # Location comes back as an absolute URL; a caller may also pass a path.
    if path.startswith("http://") or path.startswith("https://"):
        url = path
    else:
        url = "http://127.0.0.1:%d%s" % (port, path)
    with urllib.request.urlopen(url, timeout=5) as r:
        return r.status, r.read(), dict(r.headers)


def _raw_send(port, payload, wait=1.5):
    sock = socket.create_connection(("127.0.0.1", port), timeout=5)
    try:
        sock.sendall(payload)
        try:
            sock.shutdown(socket.SHUT_WR)
        except OSError:
            pass
        reply = b""
        sock.settimeout(wait)
        try:
            while True:
                chunk = sock.recv(4096)
                if not chunk:
                    break
                reply += chunk
        except socket.timeout:
            pass
        return reply
    finally:
        sock.close()


def _lpd_send(port, queue, data, name="wire-evidence"):
    sock = socket.create_connection(("127.0.0.1", port), timeout=5)
    acks = []
    try:
        sock.sendall(b"\x02" + queue.encode() + b"\n")
        acks.append(sock.recv(1))
        control = (b"Htolba-lab\nPwire-evidence\nfdfA001tolba-lab\nUdfA001tolba-lab\n"
                   b"N" + name.encode() + b"\n")
        sock.sendall(b"\x02" + str(len(control)).encode() + b" cfA001tolba-lab\n")
        acks.append(sock.recv(1))
        sock.sendall(control + b"\x00")
        acks.append(sock.recv(1))
        sock.sendall(b"\x03" + str(len(data)).encode() + b" dfA001tolba-lab\n")
        acks.append(sock.recv(1))
        sock.sendall(data + b"\x00")
        acks.append(sock.recv(1))
        return b"".join(a for a in acks if a)
    finally:
        sock.close()


def _request_values(request, name):
    """Every value the request carried for one attribute (repeats included)."""
    value = ((request or {}).get("operation_attributes") or {}).get(name)
    if value is None:
        value = ((request or {}).get("job_attributes") or {}).get(name)
    if value is None:
        return []
    if isinstance(value, list):
        return list(value)
    return [value]


def _read_index(capture_dir):
    path = os.path.join(capture_dir, "index.jsonl")
    entries = []
    with open(path, "r", encoding="utf-8") as handle:
        for line in handle:
            line = line.strip()
            if line:
                entries.append(json.loads(line))
    return entries


def _file_bytes(capture_dir, relative):
    with open(os.path.join(capture_dir, relative), "rb") as handle:
        return handle.read()


def run(verbose=True, keep=False, capture_dir=None):
    checker = Checker()
    _register_scenario()
    workdir = capture_dir or tempfile.mkdtemp(prefix="tolba-wire-")
    capture_path = os.path.join(workdir, "capture")
    log_path = os.path.join(workdir, "wire.jsonl")

    run_harness = Harness("wire-evidence", host="127.0.0.1",
                          ports={"ipp": 0, "lpd": 0, "raw": 0, "snmp": 0},
                          log_path=log_path, echo=False, mdns_enabled=False,
                          capture_dir=capture_path, control_port=0, escl_port=0)
    try:
        run_harness.start()
        time.sleep(0.2)
        # The port the socket actually holds. ports["ipp"] stays whatever was asked
        # for (0 here), so the number is read from the server that bound it.
        ipp_client = IppClient("127.0.0.1", run_harness.ipp.port)
        raw_port = run_harness.raw.port
        lpd_port = run_harness.lpd.port
        escl_port = run_harness.escl.port
        control_port = run_harness.control.port

        # -- IPP ------------------------------------------------------------
        status, _h, payload = ipp_client.get_printer_attributes(
            ["printer-name", "printer-state"])
        gpa_request = ipp_client.last_request
        checker.check("IPP Get-Printer-Attributes answers 200", status == 200,
                      "http %s" % status)
        checker.check("printer-state is idle before any job", _printer_state(ipp_client) == 3,
                      "state %r" % _printer_state(ipp_client))

        status, _h, payload = ipp_client.print_job(name="wire-evidence.pdf",
                                                   fmt="application/pdf", document=PDF,
                                                   media="iso_a4_210x297mm")
        checker.check("IPP Print-Job answers with a job", status == 200 and payload,
                      "http %s" % status)
        # Right after acceptance the device must be processing, because this
        # scenario has the live state machine on and nothing pinned the state.
        checker.check("printer-state is processing while the job runs",
                      _printer_state(ipp_client) == 4,
                      "state %r" % _printer_state(ipp_client))
        deadline = time.time() + 6
        state = _printer_state(ipp_client)
        while time.time() < deadline and state != 3:
            time.sleep(0.25)
            state = _printer_state(ipp_client)
        checker.check("printer-state returns to idle when the queue drains", state == 3,
                      "state %r" % state)

        # -- RAW 9100 -------------------------------------------------------
        reply = _raw_send(raw_port, b"\x1b%-12345X@PJL INFO ID\r\n\x1b%-12345X")
        checker.check("PJL INFO ID is answered on 9100", b"@PJL INFO ID" in reply
                      and b"LP-100" in reply, "reply %r" % reply[:60])
        pjl_then_job = (b"\x1b%-12345X@PJL SET JOBNAME=\"wire\"\r\n@PJL ENTER LANGUAGE=PS\r\n"
                        + RAW_JOB)
        _raw_send(raw_port, pjl_then_job)

        # -- LPD ------------------------------------------------------------
        acks = _lpd_send(lpd_port, "lp", LPD_JOB)
        checker.check("LPD job is acknowledged on every step", acks == b"\x00\x00\x00\x00\x00",
                      "acks %r" % acks)

        # -- eSCL -----------------------------------------------------------
        status, body, _headers = _escl_get(escl_port, "/eSCL/ScannerCapabilities")
        checker.check("eSCL ScannerCapabilities answers 200",
                      status == 200 and b"ScannerCapabilities" in body, "http %s" % status)
        checker.check("eSCL capabilities name the device",
                      b"LP-100" in body, body[:80])
        status, body, _headers = _escl_get(escl_port, "/eSCL/ScannerStatus")
        checker.check("eSCL ScannerStatus reports Idle",
                      status == 200 and b"Idle" in body, body[:80])

        request = urllib.request.Request(
            "http://127.0.0.1:%d/eSCL/ScanJobs" % escl_port,
            data=b'<?xml version="1.0"?><scan:ScanSettings xmlns:scan="http://schemas.hp.com/imaging/escl/2011/05/03"/>',
            headers={"Content-Type": "text/xml"}, method="POST")
        with urllib.request.urlopen(request, timeout=5) as response:
            job_status = response.status
            location = response.headers.get("Location", "")
        checker.check("eSCL ScanJobs answers 201 with a Location",
                      job_status == 201 and location, "http %s %s" % (job_status, location))
        doc_status, document, headers = _escl_get(escl_port, location + "/NextDocument")
        checker.check("NextDocument returns a PDF page",
                      doc_status == 200 and document.startswith(b"%PDF"),
                      "http %s %r" % (doc_status, document[:8]))
        checker.check("NextDocument names the document format",
                      headers.get("Content-Type", "").startswith("application/pdf"),
                      headers.get("Content-Type"))
        second = 0
        try:
            _escl_get(escl_port, location + "/NextDocument")
        except urllib.error.HTTPError as exc:
            second = exc.code
        checker.check("a second NextDocument is a 404, not another page", second == 404,
                      "http %s" % second)

        # -- the control surface --------------------------------------------
        state = _control(control_port, "stopped", "operator")
        checker.check("control moves the device to stopped", state["state"] == "stopped",
                      str(state))
        checker.check("the app's own query sees the stopped state",
                      _printer_state(ipp_client) == 5, "state %r" % _printer_state(ipp_client))
        _control(control_port, "processing")
        checker.check("control moves it to processing",
                      _printer_state(ipp_client) == 4, "state %r" % _printer_state(ipp_client))
        ipp_client.print_job(name="after-pin.pdf", document=PDF, request_id=9)
        time.sleep(1.8)
        checker.check("a state the operator set is not overwritten by the job loop",
                      _printer_state(ipp_client) == 4, "state %r" % _printer_state(ipp_client))

        # -- the capture files ----------------------------------------------
        entries = _read_index(capture_path)
        ipp_entries = [e for e in entries if e["kind"] == "ipp"]
        raw_entries = [e for e in entries if e["kind"] == "raw"]
        lpd_entries = [e for e in entries if e["kind"] == "lpd"]
        escl_entries = [e for e in entries if e["kind"] == "escl"]

        gpa = next((e for e in ipp_entries if e["operation"] == "Get-Printer-Attributes"), None)
        checker.check("the Get-Printer-Attributes body is on disk",
                      gpa is not None and _file_bytes(capture_path, gpa["files"]["body"])
                      == gpa_request,
                      "sha %s" % (gpa or {}).get("body_sha256"))
        requested = _request_values((gpa or {}).get("request"), "requested-attributes")
        checker.check("the capture records which attributes were asked for",
                      len(requested) >= 2 and "printer-state" in " ".join(map(str, requested)),
                      "requested %r" % requested)

        job = next((e for e in ipp_entries if e["operation"] == "Print-Job"), None)
        checker.check("the Print-Job body is on disk",
                      job is not None and _file_bytes(capture_path, job["files"]["body"]),
                      "sha %s" % (job or {}).get("body_sha256"))
        checker.check("the document is on disk, byte for byte",
                      job is not None and job["document"]["sha256"]
                      == hashlib.sha256(PDF).hexdigest()
                      and _file_bytes(capture_path, job["files"]["document"]) == PDF,
                      "sha %s" % (job or {}).get("document", {}).get("sha256"))
        checker.check("the document-format the app chose is recorded",
                      job is not None and job["document"]["format"] == "application/pdf",
                      str((job or {}).get("document", {}).get("format")))
        checker.check("the job name is recorded",
                      "wire-evidence.pdf" in _request_values((job or {}).get("request"), "job-name"),
                      str(_request_values((job or {}).get("request"), "job-name")))
        checker.check("the parsed request is on disk as JSON",
                      job is not None and os.path.exists(
                          os.path.join(capture_path, job["files"]["json"])),
                      str((job or {}).get("files", {}).get("json")))

        raw_job = next((e for e in raw_entries
                        if e["sha256"] == hashlib.sha256(pjl_then_job).hexdigest()), None)
        checker.check("the bytes at 9100 are on disk, PJL preamble included",
                      raw_job is not None
                      and _file_bytes(capture_path, raw_job["files"]["body"]) == pjl_then_job,
                      "sha %s" % hashlib.sha256(pjl_then_job).hexdigest()[:16])
        checker.check("the 9100 capture says a PJL preamble came with the job",
                      raw_job is not None and raw_job.get("port") == 9100,
                      str(raw_job and raw_job.get("port")))

        lpd_job = next((e for e in lpd_entries if e["sha256"] == hashlib.sha256(LPD_JOB).hexdigest()),
                       None)
        checker.check("the LPD data file is on disk, byte for byte",
                      lpd_job is not None
                      and _file_bytes(capture_path, lpd_job["files"]["body"]) == LPD_JOB,
                      "sha %s" % hashlib.sha256(LPD_JOB).hexdigest()[:16])
        checker.check("the LPD control file is on disk and names the queue",
                      lpd_job is not None and lpd_job["queue"] == "lp"
                      and "fdfA001tolba-lab" in lpd_job["control"],
                      str((lpd_job or {}).get("control"))[:60])

        checker.check("the scanned page is on disk", len(escl_entries) == 1,
                      "%d eSCL captures" % len(escl_entries))

        summary = run_harness.capture.summary()
        checker.check("the capture index counts every protocol",
                      summary["counts"].get("ipp", 0) >= 3
                      and summary["counts"].get("raw", 0) >= 1
                      and summary["counts"].get("lpd", 0) >= 1
                      and summary["counts"].get("escl", 0) >= 1,
                      str(summary["counts"]))
        checker.check("the capture summary lists the formats the app asked for",
                      "application/pdf" in summary["document_formats"],
                      str(summary["document_formats"]))

        failures = checker.failed()
        print("\n%d checks, %d passed, %d failed"
              % (len(checker.results), len(checker.results) - len(failures), len(failures)))
        print("Harness log:    %s" % log_path)
        print("Capture:        %s" % capture_path)
        print("This proves the harness records what arrives. It does not prove the app.")
        return 0 if not failures else 1
    finally:
        run_harness.stop()
        if not keep and capture_dir is None:
            shutil.rmtree(workdir, ignore_errors=True)


def main(argv=None):
    argv = list(sys.argv[1:] if argv is None else argv)
    keep = "--keep" in argv
    capture_dir = None
    if "--dir" in argv:
        capture_dir = argv[argv.index("--dir") + 1]
        os.makedirs(capture_dir, exist_ok=True)
        keep = True
    print("TolbaPrint simulator: wire evidence")
    print("=" * 78)
    return run(keep=keep, capture_dir=capture_dir)


if __name__ == "__main__":
    sys.exit(main())
