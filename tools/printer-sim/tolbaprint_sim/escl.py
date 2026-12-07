"""An eSCL scanner endpoint: the protocol a modern MFP answers for scanning.

eSCL (Mopria / AirPrint scanning) is XML over HTTP, and the four things a client does
are: read ScannerCapabilities, read ScannerStatus, POST ScanJobs to start a scan, then
GET .../NextDocument for each page until 404. This module serves exactly that, so the
scan rows can be exercised against a device instead of against nothing.

What is simulated honestly and what is not: the capabilities, the state and the job
lifecycle are the device's real answers from the model. The page itself is a generated
one-page PDF - a real scanner produces a picture of paper, and this produces a valid
PDF of a page that says it came from the simulator. A client that renders it will show
that page; a client that expects a photograph of a document will get a page, and the
difference is stated in the file's own text rather than hidden.
"""

import hashlib
import re
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

SCAN_NS = "http://schemas.hp.com/imaging/escl/2011/05/03"
PWG_NS = "http://www.pwg.org/schemas/2010/12/sm"


def _pdf(title, lines):
    """A minimal, valid one-page PDF. No external library, no image."""
    text = ["BT", "/F1 18 Tf", "72 760 Td", "(%s) Tj" % title]
    for line in lines:
        text.append("0 -26 Td")
        text.append("(%s) Tj" % line)
    text.append("ET")
    stream = "\n".join(text).encode("latin-1")
    objects = [
        b"<< /Type /Catalog /Pages 2 0 R >>",
        b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] "
        b"/Resources << /Font << /F1 5 0 R >> >> /Contents 4 0 R >>",
        b"<< /Length " + str(len(stream)).encode() + b" >>\nstream\n" + stream + b"\nendstream",
        b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
    ]
    out = bytearray(b"%PDF-1.4\n")
    offsets = []
    for index, body in enumerate(objects, start=1):
        offsets.append(len(out))
        out += b"%d 0 obj\n" % index + body + b"\nendobj\n"
    xref = len(out)
    out += b"xref\n0 %d\n" % (len(objects) + 1)
    out += b"0000000000 65535 f \n"
    for offset in offsets:
        out += b"%010d 00000 n \n" % offset
    out += b"trailer\n<< /Size %d /Root 1 0 R >>\nstartxref\n%d\n%%%%EOF\n" % (
        len(objects) + 1, xref)
    return bytes(out)


class _Handler(BaseHTTPRequestHandler):
    server_version = "tolbaprint-escl/1"
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        pass

    # ---- helpers --------------------------------------------------------
    def _send(self, status, body=b"", content_type="text/xml; charset=utf-8", extra=None):
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        for name, value in (extra or {}).items():
            self.send_header(name, value)
        self.end_headers()
        if body:
            self.wfile.write(body)

    def _log(self, message):
        if self.server.log:
            self.server.log("escl", message)

    # ---- protocol -------------------------------------------------------
    def do_GET(self):
        path = self.path.split("?")[0].rstrip("/") or "/"
        state = self.server.state()
        if path in ("/eSCL/ScannerCapabilities", "/ScannerCapabilities"):
            self._log("ScannerCapabilities read")
            self._send(200, self.server.capabilities_xml().encode("utf-8"))
            return
        if path in ("/eSCL/ScannerStatus", "/ScannerStatus"):
            self._log("ScannerStatus read (state %s)" % state)
            self._send(200, self.server.status_xml().encode("utf-8"))
            return
        match = re.match(r"^/(?:eSCL/)?ScanJobs/([^/]+)(?:/(NextDocument|ScanImageInfo|State))?$",
                         path)
        if match:
            job_id, leaf = match.group(1), match.group(2)
            job = self.server.jobs.get(job_id)
            if job is None:
                self._send(404, b"no such job")
                return
            if leaf is None:
                self._send(200, self.server.job_xml(job).encode("utf-8"))
                return
            if leaf == "ScanImageInfo":
                self._send(200, self.server.image_info_xml(job).encode("utf-8"))
                return
            if leaf == "State":
                self._send(200, self.server.job_state_xml(job).encode("utf-8"))
                return
            if job["pages_served"] >= job["pages"]:
                self._log("NextDocument for %s: no more pages" % job_id)
                self._send(404, b"")
                return
            body = job["document"]
            job["pages_served"] += 1
            self._log("NextDocument %s page %d/%d, %d bytes, sha256 %s"
                      % (job_id, job["pages_served"], job["pages"], len(body),
                         hashlib.sha256(body).hexdigest()[:16]))
            if self.server.capture:
                self.server.capture.raw(body, "escl", port=None, kind="escl")
            self._send(200, body, content_type=job["format"],
                       extra={"Content-Length": str(len(body))})
            return
        self._send(404, b"no such eSCL resource")

    def do_POST(self):
        path = self.path.split("?")[0].rstrip("/")
        if path not in ("/eSCL/ScanJobs", "/ScanJobs"):
            self._send(404, b"no such eSCL resource")
            return
        length = int(self.headers.get("Content-Length") or 0)
        body = self.rfile.read(length) if length else b""
        if self.server.state() == "Stopped":
            self._log("ScanJobs refused: device is Stopped")
            self._send(503, b"device stopped")
            return
        job = self.server.new_job(body)
        location = "http://%s:%d/eSCL/ScanJobs/%s" % (
            self.headers.get("Host", "127.0.0.1").split(":")[0], self.server.port, job["id"])
        self._log("ScanJobs created %s (%d request bytes, format %s)"
                  % (job["id"], len(body), job["format"]))
        if self.server.capture:
            self.server.capture.raw(body, "escl-request")
        self._send(201, b"", extra={"Location": location})

    def do_DELETE(self):
        path = self.path.split("?")[0].rstrip("/")
        match = re.match(r"^/(?:eSCL/)?ScanJobs/([^/]+)$", path)
        if not match:
            self._send(404, b"no such eSCL resource")
            return
        job = self.server.jobs.pop(match.group(1), None)
        self._log("ScanJobs deleted %s" % match.group(1))
        self._send(200 if job else 404, b"")


class EsclServer:
    """The scanner half of the device, served on its own port."""

    def __init__(self, model, host="0.0.0.0", port=8080, log=None, capture=None,
                 pages=1, document_format="application/pdf"):
        self.model = model
        self.host = host
        self.port = port
        self.log = log
        self.capture = capture
        self.pages = pages
        self.document_format = document_format
        self.jobs = {}
        self._seq = 0
        self._httpd = None
        self._thread = None

    # ---- device state ---------------------------------------------------
    def state(self):
        # eSCL's own vocabulary, driven by the printer model's state so one control
        # moves both halves of the device.
        return {"idle": "Idle", "processing": "Processing",
                "stopped": "Stopped"}.get(self.model.state, "Idle")

    # ---- documents ------------------------------------------------------
    def new_job(self, request_body):
        self._seq += 1
        job_id = "job-%d" % self._seq
        document = _pdf("TolbaPrint simulator scan",
                        ["page %d of %d" % (1, self.pages),
                         "This page was produced by the simulator,",
                         "not by scanning paper."])
        job = {"id": job_id, "pages": self.pages, "pages_served": 0,
               "document": document, "format": self.document_format,
               "request_bytes": len(request_body)}
        self.jobs[job_id] = job
        return job

    # ---- XML ------------------------------------------------------------
    def capabilities_xml(self):
        resolutions = "".join(
            "<scan:DiscreteResolution><scan:XResolution>%d</scan:XResolution>"
            "<scan:YResolution>%d</scan:YResolution></scan:DiscreteResolution>"
            % (dpi, dpi) for dpi in (75, 150, 200, 300, 600))
        return (
            '<?xml version="1.0" encoding="UTF-8"?>\n'
            '<scan:ScannerCapabilities xmlns:scan="%s" xmlns:pwg="%s">'
            "<pwg:Version>2.63</pwg:Version>"
            "<pwg:MakeAndModel>%s</pwg:MakeAndModel>"
            "<scan:ScannerConfiguration>"
            "<scan:DeviceSettings><scan:InputSourceCaps>"
            "<scan:MinWidth>16</scan:MinWidth><scan:MaxWidth>2550</scan:MaxWidth>"
            "<scan:MinHeight>16</scan:MinHeight><scan:MaxHeight>3508</scan:MaxHeight>"
            "</scan:InputSourceCaps></scan:DeviceSettings>"
            "</scan:ScannerConfiguration>"
            "<scan:Platen><scan:PlatenInputCaps>"
            "<scan:MinWidth>16</scan:MinWidth><scan:MaxWidth>2550</scan:MaxWidth>"
            "<scan:MinHeight>16</scan:MinHeight><scan:MaxHeight>3508</scan:MaxHeight>"
            "<scan:SettingProfiles><scan:SettingProfile>"
            "<scan:ColorModes><scan:ColorMode>RGB24</scan:ColorMode>"
            "<scan:ColorMode>Grayscale8</scan:ColorMode></scan:ColorModes>"
            "<scan:DocumentFormats><pwg:DocumentFormat>%s</pwg:DocumentFormat>"
            "<pwg:DocumentFormat>image/jpeg</pwg:DocumentFormat>"
            "</scan:DocumentFormats>"
            "<scan:SupportedResolutions><scan:DiscreteResolutions>%s"
            "</scan:DiscreteResolutions></scan:SupportedResolutions>"
            "</scan:SettingProfile></scan:SettingProfiles>"
            "</scan:PlatenInputCaps></scan:Platen>"
            "</scan:ScannerCapabilities>"
            % (SCAN_NS, PWG_NS, _xml_escape(self.model.make_model),
               self.document_format, resolutions))

    def status_xml(self):
        jobs = "".join(
            "<scan:JobInfo><pwg:JobUri>/eSCL/ScanJobs/%s</pwg:JobUri>"
            "<pwg:JobUuid>%s</pwg:JobUuid>"
            "<scan:Age>0</scan:Age><scan:ImagesCompleted>%d</scan:ImagesCompleted>"
            "<scan:ImagesToTransfer>%d</scan:ImagesToTransfer>"
            "<scan:JobState>%s</scan:JobState></scan:JobInfo>"
            % (job["id"], job["id"], job["pages_served"],
               max(job["pages"] - job["pages_served"], 0),
               "Completed" if job["pages_served"] >= job["pages"] else "Processing")
            for job in self.jobs.values())
        return (
            '<?xml version="1.0" encoding="UTF-8"?>\n'
            '<scan:ScannerStatus xmlns:scan="%s" xmlns:pwg="%s">'
            "<pwg:Version>2.63</pwg:Version><pwg:State>%s</pwg:State>"
            "%s</scan:ScannerStatus>" % (SCAN_NS, PWG_NS, self.state(), jobs))

    def job_xml(self, job):
        return ('<?xml version="1.0" encoding="UTF-8"?>\n'
                '<scan:ScanJob xmlns:scan="%s" xmlns:pwg="%s">'
                "<pwg:JobUri>/eSCL/ScanJobs/%s</pwg:JobUri>"
                "<scan:JobState>%s</scan:JobState></scan:ScanJob>"
                % (SCAN_NS, PWG_NS, job["id"],
                   "Completed" if job["pages_served"] >= job["pages"] else "Processing"))

    def job_state_xml(self, job):
        return ('<?xml version="1.0" encoding="UTF-8"?>\n'
                '<scan:JobState xmlns:scan="%s"><scan:JobState>%s</scan:JobState>'
                "</scan:JobState>"
                % (SCAN_NS,
                   "Completed" if job["pages_served"] >= job["pages"] else "Processing"))

    def image_info_xml(self, job):
        return ('<?xml version="1.0" encoding="UTF-8"?>\n'
                '<scan:ScanImageInfo xmlns:scan="%s" xmlns:pwg="%s">'
                "<pwg:JobUri>/eSCL/ScanJobs/%s</pwg:JobUri>"
                "<scan:Format>%s</scan:Format><scan:BytesPerLine>0</scan:BytesPerLine>"
                "<scan:NumberOfLines>0</scan:NumberOfLines>"
                "</scan:ScanImageInfo>" % (SCAN_NS, PWG_NS, job["id"], job["format"]))

    # ---- lifecycle ------------------------------------------------------
    def start(self):
        httpd = ThreadingHTTPServer((self.host, self.port), _Handler)
        httpd.state = self.state
        httpd.capabilities_xml = self.capabilities_xml
        httpd.status_xml = self.status_xml
        httpd.job_xml = self.job_xml
        httpd.job_state_xml = self.job_state_xml
        httpd.image_info_xml = self.image_info_xml
        httpd.new_job = self.new_job
        httpd.jobs = self.jobs
        httpd.log = self.log
        httpd.capture = self.capture
        self._httpd = httpd
        # The Location header has to carry the port the socket holds, so it is
        # read back after the bind, not from the port we were asked for.
        self.port = httpd.server_address[1]
        httpd.port = self.port
        # Not exercised by the self-test, which never starts this listener: the
        # change is the same one line as the IPP server's, and a green CI run is
        # no evidence about this file.
        self._thread = threading.Thread(target=httpd.serve_forever,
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

    def describe(self):
        return self.snapshot()

    def snapshot(self):
        return {"port": self.port, "state": self.state(),
                "jobs": [{"id": j["id"], "pages": j["pages"],
                          "served": j["pages_served"]} for j in self.jobs.values()]}


def _xml_escape(text):
    return (text or "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
