"""A minimal mDNS/DNS-SD responder: the advertisement a printer puts on the LAN.

Real printers announce themselves so a phone can find them without scanning
every address. Android's NsdManager browses DNS-SD service types, so what
matters is the record set: a PTR per service type, an SRV with the port, a TXT
with the details a client uses to choose, and an A record for the host.

This responder answers queries for the names it owns and sends one unsolicited
announcement at start and a goodbye (TTL 0) at stop. It is deliberately small:
no probing, no conflict resolution, no cache maintenance.

Multicast is best effort. On a machine with no multicast route (many containers,
some CI runners) the group join or the send fails; the responder still answers
queries that reach it directly, and says so in the wire log rather than
pretending the announcement went out.
"""

import socket
import struct
import threading
import time

MDNS_ADDRESS = "224.0.0.251"
MDNS_PORT = 5353

TYPE_A = 1
TYPE_PTR = 12
TYPE_TXT = 16
TYPE_SRV = 33
TYPE_ANY = 255
CLASS_IN = 1
CLASS_FLUSH = 0x8000

TTL = 120


# ---------------------------------------------------------------------------
# DNS wire format
# ---------------------------------------------------------------------------

def encode_name(name):
    out = bytearray()
    for label in name.rstrip(".").split("."):
        if not label:
            continue
        raw = label.encode("utf-8")
        if len(raw) > 63:
            raise ValueError("label too long: %r" % label)
        out.append(len(raw))
        out.extend(raw)
    out.append(0)
    return bytes(out)


def decode_name(data, offset):
    labels = []
    end = offset
    jumped = False
    guard = 0
    while True:
        guard += 1
        if guard > 128:
            raise ValueError("name loop")
        if offset >= len(data):
            raise ValueError("truncated name")
        length = data[offset]
        if length & 0xC0 == 0xC0:
            if offset + 1 >= len(data):
                raise ValueError("truncated pointer")
            pointer = ((length & 0x3F) << 8) | data[offset + 1]
            if not jumped:
                end = offset + 2
            offset = pointer
            jumped = True
            continue
        if length == 0:
            if not jumped:
                end = offset + 1
            break
        labels.append(data[offset + 1:offset + 1 + length].decode("utf-8", "replace"))
        offset += 1 + length
    return ".".join(labels), end


def encode_txt(values):
    out = bytearray()
    for key, value in values:
        item = ("%s=%s" % (key, value)) if value is not None else key
        raw = item.encode("utf-8")
        if len(raw) > 255:
            raw = raw[:255]
        out.append(len(raw))
        out.extend(raw)
    if not out:
        out.append(0)
    return bytes(out)


def decode_txt(rdata):
    values = {}
    index = 0
    while index < len(rdata):
        length = rdata[index]
        index += 1
        item = rdata[index:index + length].decode("utf-8", "replace")
        index += length
        if "=" in item:
            key, _, value = item.partition("=")
            values[key] = value
        elif item:
            values[item] = ""
    return values


def build_record(name, rtype, rdata, ttl=TTL, cache_flush=False):
    rclass = CLASS_IN | (CLASS_FLUSH if cache_flush else 0)
    return (encode_name(name) + struct.pack(">HHIH", rtype, rclass, ttl, len(rdata)) + rdata)


def build_message(records, answers_for=None):
    """A response message: header, no questions, then the answers."""
    header = struct.pack(">HHHHHH", 0, 0x8400, 0, 0, len(records), 0)
    body = b"".join(build_record(*record) for record in records)
    return header + body


def parse_message(data):
    """Return (questions, records) with records as dicts."""
    if len(data) < 12:
        raise ValueError("short DNS message")
    _id, flags, qdcount, ancount, nscount, arcount = struct.unpack(">HHHHHH", data[:12])
    offset = 12
    questions = []
    for _ in range(qdcount):
        name, offset = decode_name(data, offset)
        if offset + 4 > len(data):
            raise ValueError("truncated question")
        qtype, qclass = struct.unpack(">HH", data[offset:offset + 4])
        offset += 4
        questions.append({"name": name, "type": qtype, "class": qclass & 0x7FFF})
    records = []
    for _ in range(ancount + nscount + arcount):
        name, offset = decode_name(data, offset)
        if offset + 10 > len(data):
            raise ValueError("truncated record")
        rtype, rclass, ttl, length = struct.unpack(">HHIH", data[offset:offset + 10])
        offset += 10
        rdata = data[offset:offset + length]
        offset += length
        record = {"name": name, "type": rtype, "class": rclass & 0x7FFF,
                  "ttl": ttl, "rdata": rdata}
        if rtype == TYPE_PTR:
            record["target"], _ = decode_name(data, offset - length)
        elif rtype == TYPE_SRV:
            priority, weight, port = struct.unpack(">HHH", rdata[:6])
            target, _ = decode_name(data, offset - length + 6)
            record.update(priority=priority, weight=weight, port=port, target=target)
        elif rtype == TYPE_TXT:
            record["txt"] = decode_txt(rdata)
        elif rtype == TYPE_A and len(rdata) == 4:
            record["address"] = ".".join(str(byte) for byte in rdata)
        records.append(record)
    return questions, records


# ---------------------------------------------------------------------------
# The responder
# ---------------------------------------------------------------------------

class MdnsResponder:
    def __init__(self, services, hostname, address, log, port=MDNS_PORT,
                 group=MDNS_ADDRESS, instance=None):
        self.services = list(services)
        self.hostname = hostname
        self.address = address
        self.log = log
        self.port = port
        self.group = group
        self.instance = instance or hostname
        self._socket = None
        self._thread = None
        self._stop = threading.Event()
        self.queries_seen = 0
        self.answers_sent = 0
        self.multicast_joined = False

    # ---- record set ------------------------------------------------------
    def records(self, ttl=TTL):
        records = []
        host = "%s.local" % self.hostname
        for service in self.services:
            service_type = service["type"]
            instance_name = "%s.%s" % (self.instance, service_type)
            records.append((service_type, TYPE_PTR, encode_name(instance_name), ttl))
            srv = struct.pack(">HHH", 0, 0, int(service["port"])) + encode_name(host)
            records.append((instance_name, TYPE_SRV, srv, ttl))
            txt = encode_txt(sorted((service.get("txt") or {}).items()))
            records.append((instance_name, TYPE_TXT, txt, ttl))
        records.append((host, TYPE_A, socket.inet_aton(self.address), ttl))
        return records

    def describe(self):
        return {
            "port": self.port,
            "instance": self.instance,
            "hostname": "%s.local" % self.hostname,
            "address": self.address,
            "services": [{"type": s["type"], "port": s["port"]} for s in self.services],
            "queries_seen": self.queries_seen,
            "answers_sent": self.answers_sent,
            "multicast_joined": self.multicast_joined,
        }

    # ---- lifecycle -------------------------------------------------------
    def start(self):
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        try:
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEPORT, 1)
        except (AttributeError, OSError):
            pass
        sock.bind(("", self.port))
        try:
            membership = socket.inet_aton(self.group) + socket.inet_aton("0.0.0.0")
            sock.setsockopt(socket.IPPROTO_IP, socket.IP_ADD_MEMBERSHIP, membership)
            self.multicast_joined = True
        except OSError as exc:
            self.log("mdns", "multicast join failed (%s); answering direct queries only" % exc)
        sock.settimeout(0.05)
        self._socket = sock
        self._thread = threading.Thread(target=self._loop, name="mdns", daemon=True)
        self._thread.start()
        self.log("mdns", "listening on udp/%d as %r (%d service types)%s" % (
            self.port, self.instance, len(self.services),
            "" if self.multicast_joined else " - no multicast"))
        self.announce()

    def announce(self, ttl=TTL):
        self._send(self.records(ttl=ttl), "announcement" if ttl else "goodbye")

    def stop(self):
        if not self._socket:
            return
        self.announce(ttl=0)
        self._stop.set()
        if self._thread:
            self._thread.join(timeout=2.0)
        try:
            self._socket.close()
        except OSError:
            pass
        self._socket = None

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
                self.log("mdns", "ignored a malformed packet from %s: %s"
                         % (address[0], exc))

    def _handle(self, data, address):
        questions, _records = parse_message(data)
        if not questions:
            return
        self.queries_seen += 1
        answers = []
        for question in questions:
            answers.extend(self._answers_for(question["name"], question["type"]))
        if not answers:
            self.log("mdns", "query from %s for %s - not ours" % (
                address[0], ", ".join(q["name"] for q in questions)))
            return
        self.log("mdns", "query from %s for %s -> %d record(s)" % (
            address[0], ", ".join(q["name"] for q in questions), len(answers)))
        payload = build_message(answers)
        self.answers_sent += 1
        # Unicast back to the asker, and multicast as a real responder would.
        self._send_raw(payload, address)
        if self.multicast_joined:
            self._send_raw(payload, (self.group, self.port))

    def _answers_for(self, name, qtype):
        wanted = name.rstrip(".").lower()
        owned = self.records()
        by_name = {}
        for record in owned:
            by_name.setdefault(record[0].lower(), []).append(record)

        matched = []
        for record_name, records in by_name.items():
            if record_name != wanted:
                continue
            for record in records:
                if qtype in (TYPE_ANY, record[1]):
                    matched.append(record)

        # A PTR query for a service type also wants the SRV/TXT/A behind it,
        # because that is what a browser needs to resolve the instance.
        for record_name, records in by_name.items():
            if record_name == wanted and qtype == TYPE_PTR:
                for record in records:
                    if record[1] == TYPE_PTR:
                        instance = decode_name(record[2], 0)[0].lower()
                        for extra_name, extras in by_name.items():
                            if extra_name == instance:
                                matched.extend(extras)
                        host = "%s.local" % self.hostname
                        for extra_name, extras in by_name.items():
                            if extra_name == host.lower():
                                matched.extend(extras)
        seen = set()
        unique = []
        for record in matched:
            key = (record[0], record[1], record[2])
            if key in seen:
                continue
            seen.add(key)
            unique.append(record)
        return unique

    def _send(self, records, label):
        if not records:
            return
        payload = build_message(records)
        self._send_raw(payload, (self.group, self.port))
        self.log("mdns", "%s: %d record(s)%s" % (
            label, len(records), "" if self.multicast_joined else " (multicast unavailable)"))

    def _send_raw(self, payload, address):
        if not self._socket:
            return
        try:
            self._socket.sendto(payload, address)
        except OSError as exc:
            self.log("mdns", "send to %s:%s failed: %s" % (address[0], address[1], exc))
