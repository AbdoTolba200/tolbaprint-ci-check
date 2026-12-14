"""Starts and stops one simulated printer and keeps the wire log."""

import json
import os
import socket
import ssl
import threading
import time

from . import ipp_server, lpd_raw, mdns, scenarios, snmp, ssdp
from .capture import Capture
from .device import Device
from .printer_model import PrinterModel

# 631/161/515/9100 are the real ports; the TLS listener gets 6631 because a
# container cannot bind 631 twice. A real printer answers IPPS on 631 itself,
# so the port is a simulator concession, not a claim about the protocol.
DEFAULT_PORTS = {"ipp": 631, "ipps": 6631, "snmp": 161, "lpd": 515, "raw": 9100}

# Service types the app actually browses (MdnsParsing.PRINT_SERVICE_TYPES in the
# Android source), mapped to the listener that answers on the advertised port.
DEFAULT_MDNS_SERVICES = {
    "_ipp._tcp.local": "ipp",
    "_ipps._tcp.local": "ipps",
    "_printer._tcp.local": "lpd",
    "_pdl-datastream._tcp.local": "raw",
}


def local_addresses():
    addresses = []
    try:
        probe = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        probe.connect(("192.0.2.1", 9))
        addresses.append(probe.getsockname()[0])
        probe.close()
    except OSError:
        pass
    try:
        for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            address = info[4][0]
            if address not in addresses and not address.startswith("127."):
                addresses.append(address)
    except OSError:
        pass
    if not addresses:
        addresses.append("127.0.0.1")
    return addresses


class WireLog:
    """The device's own record of what arrived: one JSON object per line.

    More than one writer can reach one log file - the threads in this process, and
    a second process handed the same path. The lock covers the first. The single
    unbuffered write() per line on an O_APPEND descriptor covers the second: the
    kernel appends the whole buffer as one operation, so a reader never sees half
    a line and never sees two lines woven into each other.

    The buffered writer this replaces kept a buffer and a file offset per process,
    so two simulators of one scenario started in the same second spliced their
    lines together and lost the rest. That is how a Print-Job line came back in CI
    with a Get-Printer-Attributes line inside it: the wire test runs one scenario
    twice in parallel, and the log name only had one-second resolution.
    """

    def __init__(self, path=None, echo=True):
        self.path = path
        self.echo = echo
        self._lock = threading.Lock()
        self._fd = None
        if path:
            self._fd = os.open(path,
                               os.O_WRONLY | os.O_CREAT | os.O_TRUNC | os.O_APPEND,
                               0o644)
        self.entries = []

    def __call__(self, protocol, message):
        entry = {"ts": round(time.time(), 3), "t": time.strftime("%H:%M:%S"),
                 "protocol": protocol, "message": message}
        # Encoded and written as bytes so the line is one write() call, whatever
        # else is running in this process or in another one.
        line = (json.dumps(entry, ensure_ascii=False) + "\n").encode("utf-8")
        with self._lock:
            self.entries.append(entry)
            if self._fd is not None:
                view = memoryview(line)
                while view:
                    written = os.write(self._fd, view)
                    if written <= 0:
                        raise OSError("wire log write returned %d" % written)
                    view = view[written:]
            if self.echo:
                print("[%s] %-5s %s" % (entry["t"], protocol, message), flush=True)

    def close(self):
        with self._lock:
            if self._fd is not None:
                os.close(self._fd)
                self._fd = None


class Harness:
    def __init__(self, scenario_key, host="0.0.0.0", ports=None, log_path=None,
                 echo=True, silent_hold_seconds=60, mdns_enabled=True, ssdp_enabled=True,
                 capture_dir=None, control_port=None, escl_port=None):
        self.scenario = scenarios.get(scenario_key)
        self.host = host
        self.ports = dict(DEFAULT_PORTS)
        self.ports.update(ports or {})
        self.log = WireLog(log_path, echo=echo)
        self.silent_hold_seconds = silent_hold_seconds
        # The automated emulator pass turns mDNS off: multicast does not cross the
        # emulator's NAT, and binding 5353 on a shared machine only invites noise.
        self.mdns_enabled = mdns_enabled
        # SSDP is off for the same reason as mDNS: an M-SEARCH is a multicast packet
        # and does not cross the emulator's NAT. The lab pass leaves it on.
        self.ssdp_enabled = ssdp_enabled
        # Optional extras, all off by default so nothing existing changes:
        #   capture_dir  - write every request body and payload to disk
        #   control_port - a loopback control surface that can move the device's state
        #   escl_port    - the scanner half (eSCL) on its own port
        self.capture_dir = capture_dir
        self.capture = None
        self.control_port = control_port
        self.control = None
        self.escl_port = escl_port
        self.escl = None
        self._stop = threading.Event()
        self._gone = threading.Event()
        self.model = None
        self.device = None
        self.ipp = None
        self.ipps = None
        self.mdns = None
        self.ssdp = None
        self.agent = None
        self.lpd = None
        self.raw = None
        self.started_at = None

    # ---- setup ----------------------------------------------------------
    def _build_model(self):
        device_spec = dict(self.scenario["device"])
        device_spec["ipp_host"] = self.scenario.get("advertise_host") or self._advertise_host()
        device_spec["ipp_port"] = self.ports["ipp"]
        device_spec["ipp_path"] = "/ipp/print"
        if (self.scenario.get("ipp") or {}).get("tls"):
            # A device that answers IPPS advertises the port it answers on, so the
            # ipps:// URI in printer-uri-supported is one a client can actually use.
            device_spec["ipps_port"] = self.ports["ipps"]
        return PrinterModel(**device_spec)

    def _advertise_host(self):
        if self.host not in ("0.0.0.0", "", None):
            return self.host
        return local_addresses()[0]

    def _build_users(self):
        users = []
        for spec in self.scenario["snmp"].get("users") or ():
            users.append(snmp.UsmUser(
                spec["name"],
                auth_protocol=snmp.AUTH_SHA1,
                auth_password=spec.get("auth"),
                priv_protocol=snmp.AUTH_SHA1,
                priv_password=spec.get("priv"),
                require_auth=spec.get("require_auth", False),
            ))
        return users

    def start(self):
        self.started_at = time.time()
        self.model = self._build_model()
        # The model reports printer-up-time and the *-change-time pair from this,
        # so the clock a client reads is this device's own uptime.
        self.model.started = self.started_at
        self.device = Device(self.model, self.scenario.get("policy"), self.log)
        # A scenario that asks for a live state machine gets one: the device moves to
        # processing when it takes a job and back to idle when the queue drains.
        self.model.state_machine = bool(self.scenario.get("state_machine"))
        self.model.state_pinned = False
        if self.capture_dir:
            # Imported at module level, not here: a missing module must fail when the
            # harness is loaded, not halfway through starting a device where it reads
            # as a device fault. Capture is part of the package; if it is ever absent,
            # nothing that uses the harness should start at all.
            self.capture = Capture(self.capture_dir, log=self.log)
            self.log("harness", "capturing request bodies to %s" % self.capture_dir)

        disappear_after = self.scenario.get("policy", {}).get("disappear_after_jobs")
        if disappear_after:
            # A device that vanishes on acceptance is gone before a single page is
            # printed. disappear_after_seconds makes it vanish that many seconds
            # after accepting, which is what a power cut during a long job looks
            # like: the job has started, and then there is nothing to ask.
            delay = float(self.scenario.get("policy", {}).get("disappear_after_seconds") or 0)

            def _watch(device, limit=disappear_after, delay=delay):
                if device.jobs_accepted < limit or self._gone.is_set():
                    return
                reason = ("printer stopped answering %s after %d accepted job(s)"
                          % ("%.1fs" % delay if delay else "immediately",
                             device.jobs_accepted))
                if delay:
                    timer = threading.Timer(delay, lambda: self._go_away(reason))
                    timer.daemon = True
                    timer.start()
                else:
                    self._go_away(reason)
            self.device.on_job_accepted = _watch

        ipp_spec = self.scenario["ipp"]
        arrival_link = None
        if ipp_spec.get("arrival_link"):
            from .arrival_wire import ArrivalLink
            arrival_link = ArrivalLink(self.log)

        self.ipp = ipp_server.IppServer(
            self.host, self.ports["ipp"], ["/ipp/print", "/", "/ipp", "/printers"],
            self.device, self.log,
            auth=ipp_spec.get("auth"),
            mode=ipp_spec.get("mode", "answer"),
            response_delay=ipp_spec.get("response_delay", 0.0),
            http_error_on_ipp_error=ipp_spec.get("http_error_on_ipp_error", False),
            stop_event=self._stop,
            silent_hold_seconds=self.silent_hold_seconds,
            unsupported_attributes_status=ipp_spec.get("unsupported_attributes_status"),
            capture=self.capture,
            arrival_link=arrival_link,
        )
        self.ipp.start()

        if ipp_spec.get("tls"):
            self.ipps = ipp_server.IppServer(
                self.host, self.ports["ipps"], ["/ipp/print", "/"],
                self.device, self.log,
                auth=ipp_spec.get("tls_auth", ipp_spec.get("auth")),
                mode=ipp_spec.get("mode", "answer"),
                stop_event=self._stop,
                silent_hold_seconds=self.silent_hold_seconds,
                unsupported_attributes_status=ipp_spec.get("unsupported_attributes_status"),
                tls=True,
                web_ui=ipp_spec.get("web_ui", True),
                # A scenario may present its own certificate pair, which is how the
                # expired / broken-chain / untrusted fixtures work. Without one the
                # device presents the lab's own certificate.
                cert=self._resolve_cert(self.scenario.get("tls_cert")),
                key=self._resolve_cert(self.scenario.get("tls_key")),
                capture=self.capture,
            )
            self.ipps.start()

        snmp_spec = self.scenario["snmp"]
        self.agent = snmp.SnmpAgent(
            self.host, self.ports["snmp"], self.model.build_mib(),
            communities=snmp_spec.get("communities") or (),
            users=self._build_users(),
            mode=snmp_spec.get("mode", "answer"),
            log=self.log,
        )
        self.agent.start()

        lpd_spec = self.scenario["lpd"]
        self.lpd = lpd_raw.LpdServer(
            self.host, self.ports["lpd"], self.device, self.log,
            mode=lpd_spec.get("mode", "answer"),
            stop_event=self._stop,
            capture=self.capture,
        )
        self.lpd.start()

        raw_spec = self.scenario["raw"]
        raw_spec = self.scenario["raw"]
        self.raw = lpd_raw.RawServer(
            self.host, self.ports["raw"], self.device, self.log,
            mode=raw_spec.get("mode", "answer"),
            pjl_mode=raw_spec.get("pjl", "answer"),
            stop_event=self._stop,
            capture=self.capture,
        )
        self.raw.start()

        # Every listener now reports the port its socket actually holds, so a caller can ask for 0 and
        # let the kernel choose. The manifest, the mDNS records and anything built from self.ports follow
        # the sockets rather than the request - otherwise a device started on port 0 would advertise
        # tcp/0 to whatever reads this.
        for key, server in (("snmp", self.agent), ("lpd", self.lpd), ("raw", self.raw)):
            self.ports[key] = getattr(server, "port", self.ports[key])

        mdns_spec = self.scenario.get("mdns") if self.mdns_enabled else None
        if mdns_spec:
            services = []
            for service_type, port_key in (mdns_spec.get("services")
                                           or DEFAULT_MDNS_SERVICES).items():
                port = (mdns_spec.get("port_override") or {}).get(service_type)
                if port is None:
                    port = self.ports[port_key]
                services.append({
                    "type": service_type,
                    "port": port,
                    "txt": self._mdns_txt(service_type),
                })
            self.mdns = mdns.MdnsResponder(
                services,
                hostname=mdns_spec.get("hostname", "tolbaprint-lab"),
                address=mdns_spec.get("address") or self._advertise_host(),
                log=self.log,
                port=mdns_spec.get("port", self.ports.get("mdns", mdns.MDNS_PORT)),
                instance=self.model.name,
            )
            self.mdns.start()

        # §51.11 / row 51.56: the UPnP half. A device that advertises over SSDP answers
        # M-SEARCH and serves its description document, which is what a control point
        # reads to learn deviceType, manufacturer and modelName.
        ssdp_spec = self.scenario.get("ssdp") if self.ssdp_enabled else None
        if ssdp_spec:
            ssdp_port = self.ports.get("ssdp")
            if ssdp_port is None:
                ssdp_port = ssdp_spec.get("port", ssdp.SSDP_PORT)
            self.ssdp = ssdp.SsdpResponder(
                self.log,
                address=ssdp_spec.get("address") or self._advertise_host(),
                port=ssdp_port,
                device_type=ssdp_spec.get("device_type", ssdp.DEFAULT_DEVICE_TYPE),
                uuid=ssdp_spec.get("uuid") or "tolbaprint-%s" % self.scenario["key"],
                manufacturer=ssdp_spec.get("manufacturer") or "TolbaPrint Lab",
                model_name=ssdp_spec.get("model_name") or self.model.name,
                model_number=ssdp_spec.get("model_number") or self.model.name,
                friendly_name=ssdp_spec.get("friendly_name"),
                description_host=ssdp_spec.get("description_host", "127.0.0.1"),
                description_port=ssdp_spec.get("description_port", 0),
                response_delay=ssdp_spec.get("response_delay", 0.0),
            )
            self.ssdp.start()
            # The socket's real port, so a caller that asked for 0 reads the port it got.
            self.ports["ssdp"] = self.ssdp.port

        if self.escl_port is not None:
            from .escl import EsclServer
            escl_spec = self.scenario.get("escl") or {}
            self.escl = EsclServer(
                self.model,
                host=self.host,
                port=self.escl_port,
                log=self.log,
                capture=self.capture,
                pages=int(escl_spec.get("pages", 1)),
                document_format=escl_spec.get("document_format", "application/pdf"),
            )
            self.escl.start()
            self.log("harness", "eSCL scanner on tcp/%d" % self.escl.port)

        if self.control_port is not None:
            from .control import ControlServer
            self.control = ControlServer(self.model, self.device, self.scenario["key"],
                                         port=self.control_port, arrival_link=arrival_link)
            self.control.start()
            self.log("harness", "control on http://127.0.0.1:%d" % self.control.port)

        self.log("harness", "scenario %r started" % self.scenario["key"])
        return self

    def _resolve_cert(self, relative):
        """A certificate path from the scenario, resolved next to this package."""
        if not relative:
            return None
        if os.path.isabs(relative):
            return relative
        return os.path.join(os.path.dirname(os.path.abspath(__file__)), relative)

    def _mdns_txt(self, service_type):
        """The TXT record a real printer publishes for this service type.

        Values come from the device itself, so a client that trusts TXT over IPP
        still sees what this printer really is.
        """
        model = self.model
        common = {
            "txtvers": "1",
            "ty": model.make_model,
            "product": "(%s)" % model.make_model,
            "note": model.location,
            "adminurl": "http://%s:%d/" % (model.ipp_host, self.ports["ipp"]),
            "Color": "T" if model.color_supported else "F",
            "Duplex": "T" if any("two-sided" in s for s in model.sides_supported) else "F",
            "usb_MDL": model.make_model,
            "usb_MFG": model.make_model.split(" ")[0],
        }
        # 'pdl' is the device's own format list, in every profile. It used to be a
        # fixed string ending in image/urf, which no scenario's device accepts: a
        # printer that advertises a format it cannot take is the same defect as one
        # that advertises a capability it does not have. A device that reports no
        # formats publishes no 'pdl' key rather than a guessed one.
        formats = list(model.formats_supported or [])
        if formats:
            common["pdl"] = ",".join(formats)
        if service_type.startswith("_ipp"):
            common["rp"] = model.ipp_path.lstrip("/")
            common["qtotal"] = "1"
            common["UUID"] = "sim-%s" % model.serial
        if model.profile != "classic":
            # The modern profile publishes what the device actually is: the same UUID
            # IPP reports, the formats it really accepts, and the TLS version it
            # really speaks (IPP Everywhere 4.2: 'UUID' is REQUIRED, 'TLS' is the
            # highest version supported, 'none' when the service is not encrypted).
            from . import modern
            common["UUID"] = modern.printer_uuid(model)
            if model.ipps_port and service_type.startswith("_ipps"):
                common["TLS"] = "1.3" if ssl.HAS_TLSv1_3 else "1.2"
        return common

    # ---- going away ------------------------------------------------------
    def _go_away(self, reason):
        """Model the device leaving the network: listeners close, SNMP goes silent."""
        if self._gone.is_set():
            return
        self._gone.set()
        self.log("harness", "DEVICE GONE: %s" % reason)
        try:
            self.ipp.stop()
        except Exception:
            pass
        if self.ipps:
            try:
                self.ipps.stop()
            except Exception:
                pass
        if self.mdns:
            # A device that leaves the network withdraws its advertisement: TTL 0.
            try:
                self.mdns.stop()
            except Exception:
                pass
        if self.ssdp:
            # Same for UPnP: byebye NOTIFYs, not silence.
            try:
                self.ssdp.stop()
            except Exception:
                pass
        try:
            self.lpd.stop()
        except Exception:
            pass
        try:
            self.raw.stop()
        except Exception:
            pass
        if self.agent:
            self.agent.mode = "silent"

    @property
    def gone(self):
        return self._gone.is_set()

    # ---- teardown --------------------------------------------------------
    def stop(self):
        self._stop.set()
        for server in (self.control, self.escl):
            if server:
                try:
                    server.stop()
                except Exception:
                    pass
        for server in (self.ipp, self.ipps, self.lpd, self.raw):
            if server:
                try:
                    server.stop()
                except Exception:
                    pass
        if self.mdns:
            try:
                self.mdns.stop()
            except Exception:
                pass
            self.mdns = None
        if self.ssdp:
            try:
                self.ssdp.stop()
            except Exception:
                pass
            self.ssdp = None
        if self.agent:
            self.agent.stop()
        if self.device:
            self.device.stop()
        self.log("harness", "scenario %r stopped" % self.scenario["key"])
        self.log.close()

    # ---- reporting -------------------------------------------------------
    def snapshot(self):
        return {
            "scenario": self.scenario["key"],
            "title": self.scenario["title"],
            "started_at": self.started_at,
            "device_gone": self.gone,
            "ports": dict(self.ports),
            "addresses": local_addresses(),
            "device": self.device.describe() if self.device else {},
            "capture": self.capture.summary() if self.capture else None,
            "escl": self.escl.describe() if self.escl else None,
            "control": ("http://127.0.0.1:%d" % self.control.port) if self.control else None,
            "printer_attributes": {
                "name": self.model.name,
                "make_and_model": self.model.make_model,
                "state": self.model.state,
                "state_reasons": self.model.state_reasons,
                "media_supported": self.model.media_supported,
                "media_ready": self.model.media_ready,
                "formats_supported": self.model.formats_supported,
                "supplies": [
                    {"name": s.description, "level": s.level, "max": s.max_capacity,
                     "unit": s.unit} for s in self.model.supplies
                ],
                "trays": [
                    {"name": t.name, "media": t.media_name, "level": t.level,
                     "max": t.max_capacity} for t in self.model.trays
                ],
            },
            "snmp_requests": self.agent.requests_seen if self.agent else 0,
            "snmp_versions": self.agent.versions_seen if self.agent else {},
            "mdns": self.mdns.describe() if self.mdns else None,
            "ssdp": self.ssdp.describe() if self.ssdp else None,
            "tls": bool(self.ipps),
            "lpd_jobs": self.lpd.describe() if self.lpd else [],
            "raw_received": self.raw.describe() if self.raw else [],
        }

    def write_manifest(self, directory=None):
        directory = directory or os.path.dirname(self.log.path or ".") or "."
        os.makedirs(directory, exist_ok=True)
        path = os.path.join(directory, "manifest-%s.json" % self.scenario["key"])
        with open(path, "w", encoding="utf-8") as handle:
            json.dump({
                "scenario": self.scenario["key"],
                "title": self.scenario["title"],
                "intent": self.scenario["intent"],
                "credentials": self.scenario["credentials"],
                "expected": self.scenario["expected"],
                "must_not": self.scenario["must_not"],
                "ports": self.ports,
                "addresses": local_addresses(),
            }, handle, indent=2, ensure_ascii=False)
        return path
