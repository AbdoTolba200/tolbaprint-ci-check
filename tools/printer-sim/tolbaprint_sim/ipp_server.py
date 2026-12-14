"""HTTP/1.1 transport for the IPP endpoint.

Real printers answer IPP over plain HTTP on 631 with `Content-Type:
application/ipp`, return IPP-level errors inside a 200 response, and challenge
with `401` + `WWW-Authenticate: Basic` when a password is required. This server
does the same, and nothing else.
"""

import base64
import html
import os
import socket
import ssl
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from . import icons, ipp

CERT_DIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), "certs")
DEFAULT_CERT = os.path.join(CERT_DIR, "printer-cert.pem")
DEFAULT_KEY = os.path.join(CERT_DIR, "printer-key.pem")


def tls_context(cert=None, key=None):
    """A TLS server context holding the simulator's self-signed certificate.

    The certificate is generated once and shipped in the package: CN=TolbaPrint Lab
    LP-100, SAN DNS:localhost, DNS:printer.local, IP:127.0.0.1. It is self-signed on
    purpose, because that is what a printer on a LAN presents and what the app has to
    cope with.
    """
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.load_cert_chain(cert or DEFAULT_CERT, key or DEFAULT_KEY)
    return context


class _Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "TolbaPrintSim/1.0"
    sys_version = ""

    # quiet: the harness prints its own wire log
    def log_message(self, fmt, *args):
        pass

    def setup(self):
        """Wrap the connection in TLS when this listener is the IPPS one.

        A handshake failure is logged and the connection dropped; it must never take
        the listener down, because a client that probes with plain HTTP on 631 and a
        TLS client that rejects the certificate are both normal events.
        """
        context = getattr(self.server, "tls_context", None)
        if context is not None:
            try:
                self.request = context.wrap_socket(self.request, server_side=True)
            except (ssl.SSLError, OSError) as exc:
                self.server.config["log"]("ipps", "TLS handshake failed from %s: %s"
                                          % (self.client_address[0], exc))
                raise
        super().setup()

    # ---- helpers --------------------------------------------------------
    @property
    def device(self):
        return self.server.device

    @property
    def config(self):
        return self.server.config

    def _log(self, message):
        self.config["log"](self.config.get("protocol", "ipp"), message)

    def _send(self, status, body=b"", extra_headers=None, content_type="application/ipp"):
        self.send_response(status)
        if body:
            self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        for key, value in (extra_headers or {}).items():
            self.send_header(key, value)
        self.send_header("Connection", "close")
        self.end_headers()
        if body:
            self.wfile.write(body)
        self.close_connection = True

    def _unauthorized(self, reason):
        self.device.auth_failures += 1
        self._log("401 %s from %s" % (reason, self.client_address[0]))
        body = b""
        self._send(401, body, {
            "WWW-Authenticate": 'Basic realm="%s"' % self.config.get("realm", "printer"),
        })

    def _check_auth(self):
        auth = self.config.get("auth")
        if not auth:
            return True
        header = self.headers.get("Authorization", "")
        if not header.lower().startswith("basic "):
            self._unauthorized("no credentials")
            return False
        try:
            decoded = base64.b64decode(header.split(" ", 1)[1]).decode("utf-8", "replace")
        except Exception:
            self._unauthorized("undecodable credentials")
            return False
        user, _, password = decoded.partition(":")
        if user == auth[0] and password == auth[1]:
            self.device.auth_successes += 1
            self._log("credentials accepted for user %r" % user)
            return True
        self._unauthorized("wrong credentials for user %r" % user)
        return False

    # ---- request handling ----------------------------------------------
    def do_POST(self):
        length = int(self.headers.get("Content-Length") or 0)
        body = self.rfile.read(length) if length else b""

        if self.config.get("mode") == "silent":
            self._log("request received and ignored (silent device): %d bytes" % len(body))
            # A device that accepts the connection and never answers. Hold the
            # socket until the client gives up or the harness stops.
            # Hold the socket until the client gives up, then release it. A real
            # device that accepts and never answers behaves exactly like this.
            try:
                self.connection.settimeout(20)
                while not self.config["stop"].is_set():
                    if not self.connection.recv(1):
                        break
            except OSError:
                pass
            self.close_connection = True
            return

        if self.config.get("response_delay"):
            time.sleep(float(self.config["response_delay"]))

        if not self._check_auth():
            return

        if self.path.split("?")[0] not in self.config["paths"]:
            self._log("404 for path %s" % self.path)
            self._send(404, b"")
            return

        try:
            request = ipp.parse_request(body)
        except Exception as exc:
            self._log("bad IPP request: %s" % exc)
            self._send(400, b"")
            return

        self._log("%s request-id=%d from %s" % (
            request.operation_name, request.request_id, self.client_address[0]))

        gate = self.config.get("arrival_link")
        if gate is not None:
            # Record before rejecting, and before the backend can accept or mutate a job.
            blocked = gate.observe(request.operation_name, request.request_id)
            if blocked:
                self._send(503, b"")
                return

        status, groups, http_status = self._dispatch(request)
        capture = self.config.get("capture")
        if capture is not None:
            try:
                answered = {}
                for _group_tag, attributes in groups or ():
                    for name, _attr_tag, value in attributes or ():
                        answered.setdefault(name, value)
                capture.ipp(request.operation_name, body, request, status,
                            self.client_address[0], response=answered)
            except Exception as exc:  # capture must never change the answer
                self._log("capture failed: %s" % exc)

        self._log("%s -> %s (0x%04x)" % (
            request.operation_name, ipp.STATUS.get(status, "status-0x%04x" % status), status))

        payload = ipp.encode_response(
            (request.version_major, request.version_minor), status, request.request_id,
            groups)
        self._send(http_status, payload)

    def do_GET(self):
        """The web interface page, when this device has one.

        Real printers serve a page here with the model, the status and the supplies.
        Some apps read it as a second opinion when IPP is thin, so the simulator has
        to have one: a page with values the device actually holds, not placeholders.
        """
        path = self.path.split("?")[0]
        # The device's own picture, at the path printer-icons advertises and at the
        # name a browser asks for by itself. Served whether or not this device has a
        # web page: printer-icons is a printer attribute, not part of the web UI.
        image = self._image_for(path)
        if image is not None:
            self._log("GET %s -> 200 image (%d bytes, %s)"
                      % (path, len(image), icons.CONTENT_TYPE))
            self._send(200, image, content_type=icons.CONTENT_TYPE)
            return
        if not self.config.get("web_ui"):
            self._log("GET %s (web UI off for this device)" % self.path)
            self._send(404, b"no web interface on this device", content_type="text/plain")
            return
        if self.path.split("?")[0] not in ("/", "/index.html", "/status.html"):
            self._log("GET %s -> 404" % self.path)
            self._send(404, b"not found", content_type="text/plain")
            return
        page = self._web_page().encode("utf-8")
        self._log("GET %s -> 200 web UI (%d bytes: model, state, supplies, media)"
                  % (self.path, len(page)))
        self._send(200, page, content_type="text/html; charset=utf-8")

    def _image_for(self, path):
        """The bytes this device serves at `path`, or None if it serves nothing there.

        A device without its own pictures answers the path printer-icons advertises
        with the lab icon, exactly as before; a device that brings its own pictures
        answers those and nothing else.
        """
        images = getattr(self.device.model, "images", None) or {}
        if path == "/favicon.ico":
            return images.get(icons.PATH, icons.PNG)
        if path in images:
            return images[path]
        if path == icons.PATH:
            return icons.PNG
        return None

    def _web_page(self):
        model = self.device.model
        state_label = {3: "idle", 4: "processing", 5: "stopped"}.get(
            model.state, "state-%s" % model.state)
        rows = []
        for supply in model.supplies:
            rows.append("<tr><td>%s</td><td>%s%%</td></tr>"
                        % (html.escape(supply.description), supply.level))
        for tray in model.trays:
            rows.append("<tr><td>%s</td><td>%s</td></tr>"
                        % (html.escape(tray.name), html.escape(str(tray.media_name))))
        return (
            "<!DOCTYPE html><html><head><title>%s</title>"
            "<link rel=\"icon\" type=\"image/png\" href=\"%s\">"
            "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
            "</head><body>"
            "<img class=\"printer-icon\" src=\"%s\" alt=\"%s\" width=\"64\" height=\"64\">"
            "%s"
            "<h1>%s</h1>"
            "<p class=\"status\">Device status: %s</p>"
            "<p class=\"model\">Model: %s</p>"
            "<p class=\"media\">Media: %s</p>"
            "<table class=\"supplies\">%s</table>"
            "</body></html>"
        ) % (html.escape(model.name), icons.PATH, icons.PATH, html.escape(model.name),
             self._product_image_block(model), html.escape(model.name),
             html.escape(state_label), html.escape(model.make_model),
             html.escape(", ".join(model.media_supported)), "".join(rows))

    def _product_image_block(self, model):
        """The larger picture of the device on its own page, when it publishes one.

        A device with only an icon renders nothing here, so its page is the same
        page it has always been.
        """
        path = getattr(model, "page_image", None)
        if not path or path == icons.PATH:
            return ""
        return ("<img class=\"product-image\" src=\"%s\" alt=\"%s product image\""
                " width=\"192\" height=\"192\">" % (html.escape(path),
                                                       html.escape(model.name)))

    # ---- operation dispatch --------------------------------------------
    def _dispatch(self, request):
        try:
            return self._dispatch_inner(request)
        except Exception:
            # A bug in the simulator must look like a printer error in the log,
            # never like a dropped connection the app cannot report.
            import traceback
            self._log("simulator fault while handling %s:\n%s"
                      % (request.operation_name, traceback.format_exc()))
            return (0x0500, [(ipp.DELIM_OPERATION, ipp.operation_attributes())], 200)

    def _dispatch_inner(self, request):
        device = self.device
        op = request.operation
        http_status = 200
        if self.config.get("http_error_on_ipp_error"):
            # Some firmware answers a failed operation with HTTP 500 and a valid
            # IPP error body. Only used by the scenario that asks for it.
            pass

        op_attrs = ipp.operation_attributes()

        if op == ipp.OP_GET_PRINTER_ATTRIBUTES:
            requested = request.get_all("requested-attributes")
            if requested and "all" not in requested and "printer-description" in requested:
                requested = None
            attrs = device.printer_attributes(requested)
            unsupported = []
            status = 0x0000
            wanted_status = self.config.get("unsupported_attributes_status")
            if wanted_status and requested:
                modelled = {name for name, _tag, _value in attrs}
                for name in requested:
                    if name not in modelled and name not in unsupported:
                        unsupported.append(name)
                if unsupported:
                    status = int(wanted_status)
            groups = [(ipp.DELIM_OPERATION, op_attrs), (ipp.DELIM_PRINTER, attrs)]
            if unsupported:
                # RFC 8011 4.1.7: a name the Printer cannot answer goes back in the
                # Unsupported Attributes group with the out-of-band 'unsupported'
                # value, so a client can tell "this printer does not have it" from
                # "I never asked".
                groups.append((ipp.DELIM_UNSUPPORTED,
                               [(name, ipp.TAG_UNSUPPORTED, None)
                                for name in unsupported]))
                self._log("IPP answered %d unsupported attribute(s) with status %s: %s"
                          % (len(unsupported), ipp.STATUS.get(status, status),
                             ", ".join(unsupported)))
            return status, groups, http_status

        if op == ipp.OP_PRINT_JOB:
            status, job_attrs, unsupported = device.print_job(request)
            if status != 0x0000 and self.config.get("http_error_on_ipp_error"):
                http_status = 500
            groups = [(ipp.DELIM_OPERATION, op_attrs)]
            if unsupported:
                groups.append((ipp.DELIM_UNSUPPORTED, unsupported))
            if job_attrs:
                groups.append((ipp.DELIM_JOB, job_attrs))
            return status, groups, http_status

        if op == ipp.OP_VALIDATE_JOB:
            status, _ = device.validate_job(request)
            return status, [(ipp.DELIM_OPERATION, op_attrs)], http_status

        if op == ipp.OP_GET_JOBS:
            status, job_groups = device.get_jobs(request)
            groups = [(ipp.DELIM_OPERATION, op_attrs)]
            for attrs in job_groups:
                groups.append((ipp.DELIM_JOB, attrs))
            return status, groups, http_status

        if op == ipp.OP_GET_JOB_ATTRIBUTES:
            status, job_attrs = device.get_job_attributes(request)
            groups = [(ipp.DELIM_OPERATION, op_attrs)]
            if job_attrs:
                groups.append((ipp.DELIM_JOB, job_attrs))
            return status, groups, http_status

        if op == ipp.OP_CANCEL_JOB:
            status, _ = device.cancel_job(request)
            return status, [(ipp.DELIM_OPERATION, op_attrs)], http_status

        if op == ipp.OP_IDENTIFY_PRINTER:
            return 0x0000, [(ipp.DELIM_OPERATION, op_attrs)], http_status

        self._log("operation %s not supported" % request.operation_name)
        return 0x0501, [(ipp.DELIM_OPERATION, op_attrs)], http_status


class _IppHttpServer(ThreadingHTTPServer):
    """Threaded HTTP server that treats a client's TLS or socket failure as noise.

    A probe that sends plain HTTP to the TLS port, or a client that hangs up mid
    handshake, is an ordinary event on a printer's port. It is logged by the handler
    and must not print a traceback over the self-test output.
    """

    daemon_threads = True

    def handle_error(self, request, client_address):
        import sys
        error = sys.exc_info()[1]
        if isinstance(error, (ssl.SSLError, OSError)):
            return
        super().handle_error(request, client_address)


class IppServer:
    def __init__(self, host, port, paths, device, log, auth=None, mode="answer",
                 response_delay=0.0, http_error_on_ipp_error=False, stop_event=None,
                 realm="printer", silent_hold_seconds=60,
                 unsupported_attributes_status=None, tls=False, web_ui=True,
                 cert=None, key=None, capture=None, arrival_link=None):
        self.host = host
        self.port = port
        self.paths = list(paths)
        self.device = device
        self.log = log
        self.auth = auth
        self.mode = mode
        self.response_delay = response_delay
        self.http_error_on_ipp_error = http_error_on_ipp_error
        self.stop_event = stop_event or threading.Event()
        self.realm = realm
        self.silent_hold_seconds = silent_hold_seconds
        # None keeps the old behaviour: unknown requested attributes are left out of
        # the answer silently. 0x0001 or 0x040B turns on the Unsupported Attributes
        # group, because both are answers a real printer gives.
        self.unsupported_attributes_status = unsupported_attributes_status
        # TLS on this listener makes it the IPPS endpoint: same IPP, over a
        # self-signed certificate a real printer on a LAN presents.
        self.tls = tls
        self.web_ui = web_ui
        self.cert = cert
        self.key = key
        # When set, every request body and its parsed attributes are written to disk.
        # None means no capture, which is the behaviour every existing caller gets.
        self.capture = capture
        self.arrival_link = arrival_link
        self._httpd = None
        self._thread = None

    def start(self):
        protocol = "ipps" if self.tls else "ipp"
        if self.mode == "closed":
            self.log(protocol, "port %d closed" % self.port)
            return
        handler = _Handler
        self._httpd = _IppHttpServer((self.host, self.port), handler)
        # The port the socket actually holds, not the one we were asked for. With port 0 the
        # kernel picks it for the process that owns the socket, and the log line below is how a
        # caller learns which one it got. Anything that asks for a specific port gets that number
        # back unchanged.
        self.port = self._httpd.server_address[1]
        # The device's own URIs and mDNS record carry this number, so they have to follow the
        # socket rather than the request. A device built for port 0 would advertise ipp://host:0.
        if getattr(self.device, "ipp_port", None) is not None:
            self.device.ipp_port = self.port
        self._httpd.daemon_threads = True
        self._httpd.device = self.device
        self._httpd.tls_context = (tls_context(self.cert, self.key)
                                   if self.tls else None)
        self._httpd.config = {
            "auth": self.auth,
            "mode": self.mode,
            "protocol": protocol,
            "web_ui": self.web_ui,
            "response_delay": self.response_delay,
            "http_error_on_ipp_error": self.http_error_on_ipp_error,
            "stop": self.stop_event,
            "realm": self.realm,
            "silent_hold_seconds": self.silent_hold_seconds,
            "unsupported_attributes_status": self.unsupported_attributes_status,
            "paths": self.paths,
            "log": self.log,
            "capture": self.capture,
            "arrival_link": self.arrival_link,
        }
        # poll_interval is how often serve_forever looks up to see whether it has
        # been asked to stop, and shutdown() blocks for up to one interval. The
        # default is 0.5s, which a client never notices and the self-test pays 43
        # times: 36 scenarios plus the TLS fixtures, each starting one or two of
        # these. At 0.02s a shutdown costs a scheduler tick instead of half a
        # second, and nothing about the protocol changes.
        self._thread = threading.Thread(target=self._httpd.serve_forever,
                                        kwargs={"poll_interval": 0.02},
                                        name="ipp-http", daemon=True)
        self._thread.start()
        self.log(protocol, "listening on tcp/%d paths=%s mode=%s%s%s" % (
            self.port, ",".join(self.paths), self.mode,
            " auth=required" if self.auth else "",
            " tls=self-signed" if self.tls else ""))

    def stop(self):
        if self._httpd:
            self._httpd.shutdown()
            self._httpd.server_close()
            self._httpd = None
