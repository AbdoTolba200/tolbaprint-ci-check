"""A minimal SSDP responder: the UPnP advertisement a printer puts on the LAN.

SSDP is the discovery half of UPnP. A control point multicasts an M-SEARCH to
239.255.255.250:1900; a device answers unicast with an HTTP-over-UDP response
carrying ST (the search target it is answering for), USN (its unique service
name) and LOCATION, where its description document lives. The control point then
GETs the description and reads deviceType, manufacturer and modelName.

This responder answers M-SEARCH for ssdp:all, upnp:rootdevice, its own uuid and
its device type, and it serves the description document on its own HTTP port, so
LOCATION is a URL a control point can actually fetch rather than a string. At
start it sends the alive NOTIFYs and at stop the byebye NOTIFYs, which is what a
device joining and leaving the network does.

Multicast is best effort, the same as mDNS. On a machine with no multicast route
the join or the send fails, the responder says so in the wire log, and it still
answers any M-SEARCH that reaches it directly. The emulator pass turns this off
for the same reason it turns mDNS off.
"""

import random
import socket
import threading
import time
from datetime import datetime, timezone
from email.utils import format_datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

SSDP_ADDRESS = "239.255.255.250"
SSDP_PORT = 1900

SSDP_ALL = "ssdp:all"
ROOT_DEVICE = "upnp:rootdevice"
DEFAULT_DEVICE_TYPE = "urn:schemas-upnp-org:device:Printer:1"
DESCRIPTION_PATH = "/description.xml"


def description_document(uuid, device_type, manufacturer, model_name, friendly_name,
                         model_number, server):
    """The UPnP device description the LOCATION URL points at.

    The element names are the ones UPnP Device Architecture 1.1 defines and the
    ones a control point reads: deviceType, friendlyName, manufacturer,
    modelName, modelNumber, UDN.
    """
    return (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<root xmlns="urn:schemas-upnp-org:device-1-0">\n'
        '  <specVersion><major>1</major><minor>0</minor></specVersion>\n'
        '  <device>\n'
        '    <deviceType>%s</deviceType>\n'
        '    <friendlyName>%s</friendlyName>\n'
        '    <manufacturer>%s</manufacturer>\n'
        '    <modelDescription>%s</modelDescription>\n'
        '    <modelName>%s</modelName>\n'
        '    <modelNumber>%s</modelNumber>\n'
        '    <UDN>uuid:%s</UDN>\n'
        '    <serviceList>\n'
        '      <service>\n'
        '        <serviceType>urn:schemas-upnp-org:service:PrintBasic:1</serviceType>\n'
        '        <serviceId>urn:upnp-org:serviceId:PrintBasic</serviceId>\n'
        '        <SCPDURL>/printbasic.xml</SCPDURL>\n'
        '        <controlURL>/control</controlURL>\n'
        '        <eventSubURL>/event</eventSubURL>\n'
        '      </service>\n'
        '    </serviceList>\n'
        '    <presentationURL>/</presentationURL>\n'
        '  </device>\n'
        '</root>\n'
    ) % (device_type, friendly_name, manufacturer, friendly_name, model_name,
         model_number, uuid)


class _DescriptionHandler(BaseHTTPRequestHandler):
    """Serves the description document. Everything else is a 404, not a 200."""

    document = b""
    seen = 0

    def do_GET(self):  # noqa: N802 - the name is BaseHTTPRequestHandler's contract
        if self.path.split("?")[0] != DESCRIPTION_PATH:
            self.send_response(404)
            self.send_header("Content-Length", "0")
            self.end_headers()
            return
        type(self).seen += 1
        body = type(self).document
        self.send_response(200)
        self.send_header("Content-Type", 'text/xml; charset="utf-8"')
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, _format, *_args):
        pass


class DescriptionServer:
    """The HTTP half: LOCATION has to resolve, or a control point learns nothing."""

    def __init__(self, document, host="127.0.0.1", port=0):
        handler = type("_Handler", (_DescriptionHandler,), {"document": document.encode("utf-8"),
                                                             "seen": 0})
        self._server = ThreadingHTTPServer((host, port), handler)
        self._server.daemon_threads = True
        self._thread = threading.Thread(target=self._server.serve_forever,
                                        name="ssdp-description", daemon=True)
        self.handler = handler

    @property
    def port(self):
        return self._server.server_address[1]

    @property
    def fetched(self):
        return self.handler.seen

    def start(self):
        self._thread.start()

    def stop(self):
        try:
            self._server.shutdown()
            self._server.server_close()
        except OSError:
            pass


class SsdpResponder:
    def __init__(self, log, address, port=SSDP_PORT, group=SSDP_ADDRESS,
                 device_type=DEFAULT_DEVICE_TYPE, uuid="tolbaprint-lab-0001",
                 manufacturer="TolbaPrint Lab", model_name="LP-100",
                 model_number="LP-100", friendly_name=None, server="TolbaPrint-Sim/1.0 UPnP/1.1",
                 ttl=1800, boot_id=1, config_id=1, description_host="127.0.0.1",
                 description_port=0, response_delay=0.0):
        self.log = log
        self.address = address
        self.port = port
        self.group = group
        self.device_type = device_type
        self.uuid = uuid
        self.manufacturer = manufacturer
        self.model_name = model_name
        self.model_number = model_number
        self.friendly_name = friendly_name or model_name
        self.server = server
        self.ttl = int(ttl)
        self.boot_id = int(boot_id)
        self.config_id = int(config_id)
        self.description_host = description_host
        self.description_port = description_port
        self.response_delay = response_delay
        self._socket = None
        self._thread = None
        self._stop = threading.Event()
        self.description = None
        self.queries_seen = 0
        self.responses_sent = 0
        self.targets_seen = []
        self.multicast_joined = False

    # ---- what this device answers for -----------------------------------
    def targets(self):
        return [ROOT_DEVICE, "uuid:%s" % self.uuid, self.device_type]

    def _usn(self, target):
        if target == "uuid:%s" % self.uuid:
            return "uuid:%s" % self.uuid
        return "uuid:%s::%s" % (self.uuid, target)

    def location(self):
        port = self.description.port if self.description else self.description_port
        return "http://%s:%d%s" % (self.description_host, port, DESCRIPTION_PATH)

    def describe(self):
        return {
            "port": self.port,
            "uuid": self.uuid,
            "device_type": self.device_type,
            "manufacturer": self.manufacturer,
            "model_name": self.model_name,
            "location": self.location(),
            "description_fetched": self.description.fetched if self.description else 0,
            "queries_seen": self.queries_seen,
            "responses_sent": self.responses_sent,
            "targets_seen": list(self.targets_seen),
            "multicast_joined": self.multicast_joined,
        }

    # ---- wire format -----------------------------------------------------
    def _response(self, target, date_header):
        return (
            "HTTP/1.1 200 OK\r\n"
            "CACHE-CONTROL: max-age=%d\r\n"
            "DATE: %s\r\n"
            "EXT:\r\n"
            "LOCATION: %s\r\n"
            "SERVER: %s\r\n"
            "ST: %s\r\n"
            "USN: %s\r\n"
            "BOOTID.UPNP.ORG: %d\r\n"
            "CONFIGID.UPNP.ORG: %d\r\n"
            "\r\n"
        ) % (self.ttl, date_header, self.location(), self.server, target,
             self._usn(target), self.boot_id, self.config_id)

    def _notify(self, target, alive, date_header):
        return (
            "NOTIFY * HTTP/1.1\r\n"
            "HOST: %s:%d\r\n"
            "CACHE-CONTROL: max-age=%d\r\n"
            "DATE: %s\r\n"
            "LOCATION: %s\r\n"
            "NT: %s\r\n"
            "NTS: %s\r\n"
            "SERVER: %s\r\n"
            "USN: %s\r\n"
            "BOOTID.UPNP.ORG: %d\r\n"
            "CONFIGID.UPNP.ORG: %d\r\n"
            "\r\n"
        ) % (self.group, self.port, self.ttl if alive else 0, date_header,
             self.location(), target, "ssdp:alive" if alive else "ssdp:bye-bye",
             self.server, self._usn(target), self.boot_id, self.config_id)

    # ---- lifecycle -------------------------------------------------------
    def start(self):
        document = description_document(
            self.uuid, self.device_type, self.manufacturer, self.model_name,
            self.friendly_name, self.model_number, self.server)
        self.description = DescriptionServer(document, host=self.description_host,
                                             port=self.description_port)
        self.description.start()

        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        try:
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEPORT, 1)
        except (AttributeError, OSError):
            pass
        sock.bind(("", self.port))
        self.port = sock.getsockname()[1]
        try:
            membership = socket.inet_aton(self.group) + socket.inet_aton("0.0.0.0")
            sock.setsockopt(socket.IPPROTO_IP, socket.IP_ADD_MEMBERSHIP, membership)
            self.multicast_joined = True
        except OSError as exc:
            self.log("ssdp", "multicast join failed (%s); answering direct queries only" % exc)
        sock.settimeout(0.05)
        self._socket = sock
        self._thread = threading.Thread(target=self._loop, name="ssdp", daemon=True)
        self._thread.start()
        self.log("ssdp", "listening on udp/%d as %r, description at %s%s" % (
            self.port, self.device_type, self.location(),
            "" if self.multicast_joined else " - no multicast"))
        self.announce(alive=True)

    def announce(self, alive=True):
        date_header = format_datetime(datetime.now(timezone.utc), usegmt=True)
        for target in self.targets():
            self._send_raw(self._notify(target, alive, date_header),
                           (self.group, self.port))
        self.log("ssdp", "%s: %d NOTIFY" % ("alive" if alive else "bye-bye",
                                            len(self.targets())))

    def stop(self):
        if not self._socket:
            return
        self.announce(alive=False)
        self._stop.set()
        if self._thread:
            self._thread.join(timeout=2.0)
        try:
            self._socket.close()
        except OSError:
            pass
        self._socket = None
        if self.description:
            self.description.stop()

    # ---- message handling ------------------------------------------------
    def _loop(self):
        while not self._stop.is_set():
            try:
                data, address = self._socket.recvfrom(9000)
            except socket.timeout:
                continue
            except OSError:
                break
            try:
                self._handle(data, address)
            except Exception as exc:  # a malformed packet must never kill the responder
                self.log("ssdp", "ignored a malformed packet from %s: %s"
                         % (address[0], exc))

    def _handle(self, data, address):
        text = data.decode("latin-1", "replace")
        lines = [line.strip("\r") for line in text.split("\n")]
        if not lines or not lines[0].upper().startswith("M-SEARCH"):
            return
        headers = {}
        for line in lines[1:]:
            if ":" not in line:
                continue
            name, _, value = line.partition(":")
            headers[name.strip().lower()] = value.strip()
        man = headers.get("man", "")
        if "ssdp:discover" not in man.lower():
            self.log("ssdp", "M-SEARCH from %s without MAN ssdp:discover - ignored" % address[0])
            return
        st = headers.get("st", "").strip()
        self.queries_seen += 1
        self.targets_seen.append(st)
        if st == SSDP_ALL:
            answers = self.targets()
        elif st in self.targets():
            answers = [st]
        else:
            self.log("ssdp", "M-SEARCH from %s for %r - not ours" % (address[0], st))
            return
        date_header = format_datetime(datetime.now(timezone.utc), usegmt=True)
        for target in answers:
            if self.response_delay:
                time.sleep(random.uniform(0, self.response_delay))
            self._send_raw(self._response(target, date_header), address)
            self.responses_sent += 1
        self.log("ssdp", "M-SEARCH from %s for %r -> %d response(s)" % (
            address[0], st, len(answers)))

    def _send_raw(self, payload, address):
        if not self._socket:
            return
        try:
            self._socket.sendto(payload.encode("utf-8"), address)
        except OSError as exc:
            self.log("ssdp", "send to %s:%s failed: %s" % (address[0], address[1], exc))
