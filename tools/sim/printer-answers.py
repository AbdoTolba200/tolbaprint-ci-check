#!/usr/bin/env python3
"""Ask the simulated printer what it holds, in its own words, for the printer screen.

Main, 18:33: the user gets a picture of the app's printer screen beside the values the device itself
answered - model, supplies, trays, capabilities - so a value the screen shows and the device never
sent is visible as an invention rather than argued about. This script is the "device itself" half: a
plain IPP Get-Printer-Attributes from outside the app, parsed by the simulator package's own decoder,
written before any screen is read.

    printer-answers.py <host> <port> [out.json]

One block on stdout, and the full answer as JSON when a path is given. Every attribute the device
answers is kept; the block prints the ones the printer screen claims to show, plus the count, so a
curated list cannot pass for the whole answer. An attribute the device did NOT answer is named as
missing, because that is the case where an app must say "unknown" instead of printing a value.
"""

import json
import os
import socket
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "..", "printer-sim"))

from tolbaprint_sim import ipp as ipp_mod
from tolbaprint_sim.clients import IppClient, SnmpClient

# What the printer screen shows, in the order a person reads it.
WANTED = [
    ("model", "printer-make-and-model"),
    ("info", "printer-info"),
    ("name", "printer-name"),
    ("state", "printer-state"),
    ("state-reasons", "printer-state-reasons"),
    ("accepting-jobs", "printer-is-accepting-jobs"),
    ("supplies: names", "marker-names"),
    ("supplies: levels", "marker-levels"),
    ("supplies: colors", "marker-colors"),
    ("supplies: types", "marker-types"),
    ("trays: media-source-supported", "media-source-supported"),
    ("trays: media-ready", "media-ready"),
    ("paper: media-supported", "media-supported"),
    ("paper: media-default", "media-default"),
    ("capability: sides-supported", "sides-supported"),
    ("capability: sides-default", "sides-default"),
    ("capability: orientation-requested-supported", "orientation-requested-supported"),
    ("capability: print-color-mode-supported", "print-color-mode-supported"),
    ("capability: color-supported", "color-supported"),
    ("capability: document-format-supported", "document-format-supported"),
    ("capability: printer-resolution-supported", "printer-resolution-supported"),
    ("capability: ipp-versions-supported", "ipp-versions-supported"),
    ("capability: operations-supported (count)", "operations-supported"),
]

PRINTER_STATES = {3: "idle", 4: "processing", 5: "stopped"}

# The app's capability card names a source for every value, and the model it shows can come from
# either of these two rather than from IPP. So the device side asks the same two questions the
# app's extractor asks, and prints "no answer" when a port is closed instead of leaving the reader
# to guess whether the app invented a model or read it off the wire.
PJL_ID = b"\x1b%-12345X@PJL INFO ID\r\n\x1b%-12345X"
SNMP_MODEL_OIDS = ["1.3.6.1.2.1.1.1.0", "1.3.6.1.2.1.25.3.2.1.3.1", "1.3.6.1.2.1.43.5.1.1.16.1"]


def pjl_identity(host, port, timeout=4.0):
    try:
        sock = socket.create_connection((host, port), timeout)
    except Exception as exc:
        return "no answer on %s:%d (%s)" % (host, port, exc)
    try:
        sock.settimeout(timeout)
        sock.sendall(PJL_ID)
        received = b""
        try:
            while len(received) < 4096:
                chunk = sock.recv(4096)
                if not chunk:
                    break
                received += chunk
                if b"\x1b%-12345X" in received.split(b"@PJL", 1)[-1]:
                    break
        except socket.timeout:
            pass
        text = received.decode("utf-8", "replace")
        line = [l.strip() for l in text.splitlines() if l.strip().startswith('"')]
        return line[0] if line else "answered %d bytes without an INFO ID line: %r" % (
            len(received), received[:120])
    finally:
        sock.close()


def snmp_model(host, port):
    try:
        answer = SnmpClient(host, port, timeout=2.0).get(SNMP_MODEL_OIDS)
    except Exception as exc:
        return "no answer on %s:%d (%s)" % (host, port, exc)
    varbinds = answer[3] if isinstance(answer, tuple) and len(answer) > 3 else answer
    if isinstance(varbinds, dict):
        varbinds = varbinds.get("varbinds", [])
    names = {SNMP_MODEL_OIDS[0]: "sysDescr",
             SNMP_MODEL_OIDS[1]: "hrDeviceDescr",
             SNMP_MODEL_OIDS[2]: "prtGeneralPrinterName"}
    parts = []
    for oid, _tag, value in varbinds:
        dotted = ".".join(str(part) for part in oid) if isinstance(oid, tuple) else str(oid)
        parts.append("%s=%r" % (names.get(dotted, dotted), value))
    return ", ".join(parts) if parts else "answered without a varbind"


def main(argv):
    host = argv[1] if len(argv) > 1 else "127.0.0.1"
    port = int(argv[2]) if len(argv) > 2 else 631
    out = argv[3] if len(argv) > 3 else ""
    raw_port = int(os.environ.get("SIM_RAW_PORT", "9100"))
    snmp_port = int(os.environ.get("SIM_SNMP_PORT", "161"))
    client = IppClient(host, port, timeout=6.0)
    try:
        status, _, payload = client.get_printer_attributes(None)
        answer = ipp_mod.parse_response(payload)
    except Exception as exc:
        print("device: no answer (%s)" % exc)
        return 2
    printer = answer.group(ipp_mod.DELIM_PRINTER)
    everything = {name: value for name, _tag, value in printer}
    print("device %s:%d answered %d printer attributes to Get-Printer-Attributes "
          "(requested: all), status %s" % (host, port, len(everything), answer.status_name))
    missing = []
    for label, name in WANTED:
        if name not in everything:
            missing.append(name)
            continue
        value = everything[name]
        if name == "printer-state":
            value = "%s (%s)" % (PRINTER_STATES.get(value, value), value)
        if name == "operations-supported":
            value = "%d operations" % len(value) if isinstance(value, list) else value
        print("  %-46s %s" % (label + ":", value))
    print("  pjl: INFO ID over the raw port:      %s" % pjl_identity(host, raw_port))
    print("  snmp: sysDescr / hrDeviceDescr:      %s" % snmp_model(host, snmp_port))
    if missing:
        print("  NOT answered by the device: %s" % ", ".join(missing))
    else:
        print("  every attribute this list asks for was answered")
    if out:
        with open(out, "w", encoding="utf-8") as handle:
            json.dump({"host": host, "port": port, "status": answer.status_name,
                       "attributes": {k: v for k, v in everything.items()}},
                      handle, indent=2, sort_keys=True, default=str)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
