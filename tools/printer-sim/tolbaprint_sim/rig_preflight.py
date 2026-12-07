"""What the rig can actually offer the app, checked before anything is run.

The emulator reaches the host through 10.0.2.2, which is the host's loopback. So
whether the app can find a simulated printer depends on one thing this script
measures: whether the process running the harness can hold the ports the app
probes. Manual add types an address and then probes 631, 9100 and 515
(PrinterNetworkTools.candidatePrinterPorts / detectOpenPrinterPorts), and 631 and
515 are privileged ports. A rig that cannot bind them is not a rig that failed -
it is a rig that cannot see the app's IPP and LPD paths at all, and saying so
beforehand is the difference between a BLOCKED run and a false failure.

    python3 -m tolbaprint_sim.rig_preflight            # human readable
    python3 -m tolbaprint_sim.rig_preflight --json     # for a CI step

Exit status comes from the same single readiness value that prints the verdict
word, so the two can never disagree: 0 only when the verdict says READY (or
SELF-CHECK PASS), 1 when it says BLOCKED (or SELF-CHECK FAIL). A required check
that fails blocks the run and is named in the verdict; the optional eSCL port is
reported and does not.
"""

import json
import os
import socket
import sys
import tempfile
import time

from . import ipp
from .clients import IppClient
from .harness import Harness

# What the app probes, in the order its own code probes it, with why it matters.
PROBE_PORTS = (
    (631, "ipp", "IPP: what the app asks for attributes and sends jobs over"),
    (9100, "raw", "RAW/PJL: the plain 9100 print path"),
    (515, "lpd", "LPD: the queue-based path, fixed at 515 in the app's client"),
)
OPTIONAL_PORTS = ((8080, "escl", "eSCL scanner"),)


def required_missing_early(usable):
    return any(name not in usable for _port, name, _why in PROBE_PORTS)


def _report(results, required_missing, limited, verbose, override=None):
    if not verbose:
        return
    print("TolbaPrint rig preflight")
    print("=" * 78)
    for item in results:
        if "port" in item:
            if override and not item["required"]:
                mark = "INFO" if not item["available"] else "PASS"
            else:
                mark = "PASS" if item["available"] else ("BLOCKED" if item["required"] else "MISSING")
            detail = "tcp/%d %s" % (item["port"], item["name"])
        else:
            mark = "PASS" if item["available"] else "BLOCKED"
            detail = item["name"]
        print("  %-8s %-28s %s" % (mark, detail, item["error"][:60]))
    print()
    if override:
        # Only the harness-side rows, not the port rows that happen to share a name
        # (the optional eSCL port is called "escl" too).
        green = all(r["available"] for r in results
                    if "port" not in r and r["name"] in ("harness", "capture", "escl"))
        print("Verdict: SELF-CHECK %s on stand-in ports. %s"
              % ("PASS" if green else "FAIL",
                 "The harness, the capture and the scanner work;" if green else
                 "The rows marked BLOCKED above did not work, so the rig is not ready;"))
        print("that says nothing about tcp/631, tcp/515 or tcp/9100, which the app dials -")
        print("the rows above are the only statement about those.")
        print("Reminder: the emulator reaches this host as 10.0.2.2, which is the host's")
        print("loopback - so binding 127.0.0.1 is enough.")
        return
    if required_missing:
        print("Verdict: BLOCKED - %d required check(s) failed, and this rig must not be "
              "used for a run:" % len(required_missing))
        for item in required_missing:
            if "port" in item:
                print("  tcp/%d (%s) cannot be bound here: %s"
                      % (item["port"], item["name"], item["error"]))
            else:
                print("  %s: %s" % (item["name"], item["error"]))
        print("  The app dials 631, 9100 and 515 on the typed address. Without them the")
        print("  manual-add probe cannot see those services, so an emulator run would be")
        print("  reporting the rig's limits as the app's behaviour. Run the harness as root")
        print("  or with CAP_NET_BIND_SERVICE, or record the run as LIMITED to the paths")
        print("  that did bind.")
    elif limited:
        print("Verdict: READY - every required check passed. Optional and missing: %s"
              % ", ".join("%s (%s)" % (item["name"], item["error"]) for item in limited))
    else:
        print("Verdict: READY. Every port the app probes is available, the harness "
              "answers, and a capture is written.")
    print("Reminder: the emulator reaches this host as 10.0.2.2, which is the host's")
    print("loopback - so binding 127.0.0.1 is enough, and binding only a LAN address")
    print("is not.")


def _bindable(host, port):
    sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    try:
        sock.bind((host, port))
        return True, ""
    except OSError as exc:
        return False, str(exc)
    finally:
        sock.close()


def check(host="127.0.0.1", verbose=True, override=None):
    results = []
    usable = {}
    for port, name, why in PROBE_PORTS + OPTIONAL_PORTS:
        ok, error = _bindable(host, port)
        # In a self-check the real ports are reported, never required: the run is
        # deliberately not claiming anything about them, so letting them decide the
        # exit code would print SELF-CHECK PASS and exit 1 in the same breath.
        required = (port, name, why) in PROBE_PORTS and not override
        results.append({"port": port, "name": name, "why": why,
                        "required": required, "available": ok, "error": error})
        if ok:
            usable[name] = port

    # A harness on the ports that are free, to prove the rest of the rig works and
    # that a capture is written. Ports that could not be bound are left out rather
    # than replaced with other numbers, because a different number is a different
    # test: the app dials these three and nothing else.
    ports = dict(usable)
    if override:
        # Stand-in ports, for checking this script rather than the rig. Never
        # evidence about the app: the app dials 631, 9100 and 515 and nothing else.
        ports.update(override)
        usable = dict(ports)
    for name in ("ipps", "snmp"):
        ports[name] = 0
    harness = None
    harness_error = ""
    capture_dir = tempfile.mkdtemp(prefix="tolba-preflight-")
    if required_missing_early(usable) and not override:
        # Starting the harness now would raise on the missing privileged port and
        # report "harness BLOCKED", which says nothing useful: the harness is fine,
        # the rig's privileges are not. Say that instead of testing a thing that
        # cannot work.
        results.append({"name": "harness", "available": False, "required": True, "error":
                        "not attempted: the ports the app probes are not bindable here",
                        "why": "the harness starts and answers"})
        results.append({"name": "capture", "available": False, "required": True,
                        "error": "not attempted, for the same reason",
                        "why": "a request that arrives is written to disk"})
        results.append({"name": "escl", "available": False, "required": True,
                        "error": "not attempted, for the same reason",
                        "why": "the eSCL scanner answers"})
        required_missing = [r for r in results if r.get("required") and not r["available"]]
        limited = [r for r in results if not r.get("required") and not r["available"]]
        _report(results, required_missing, limited, verbose, override=override)
        return {"host": host, "ready": False, "results": results,
                "blocked": [r["name"] for r in required_missing],
                "missing_optional": [r["name"] for r in limited]}
    try:
        harness = Harness("healthy", host=host, ports=ports, echo=False,
                          mdns_enabled=False, capture_dir=capture_dir,
                          control_port=0, escl_port=0)
        harness.start()
        time.sleep(0.2)
        status = None
        if "ipp" in usable:
            client = IppClient(host, harness.ipp.port)
            status, _headers, payload = client.get_printer_attributes(["printer-state"])
            if status != 200 or ipp.parse_response(payload).status != 0:
                harness_error = "IPP answered http %s" % status
        captured = len(harness.capture.summary()["counts"])
        results.append({"name": "harness", "available": not harness_error, "required": True,
                        "error": harness_error,
                        "why": "the harness starts and answers on the ports that exist"})
        results.append({"name": "capture", "available": captured >= 1, "required": True,
                        "error": "" if captured else "nothing was captured",
                        "why": "a request that arrives is written to the capture directory"})
        results.append({"name": "escl", "available": harness.escl is not None,
                        "required": True,
                        "error": "" if harness.escl else "scanner did not start",
                        "why": "the eSCL scanner answers on its own port"})
    except Exception as exc:
        results.append({"name": "harness", "available": False, "required": True,
                        "error": repr(exc), "why": "the harness starts"})
    finally:
        if harness:
            try:
                harness.stop()
            except Exception:
                pass

    # One list decides both the verdict word and the exit status, so they cannot
    # disagree. Anything marked required that failed blocks the run; the optional
    # ports (eSCL) are reported but do not.
    required_missing = [r for r in results if r.get("required") and not r["available"]]
    limited = [r for r in results if not r.get("required") and not r["available"]]
    ready = not required_missing

    if verbose:
        _report(results, required_missing, limited, verbose, override=override)

    return {"host": host, "ready": ready, "selfcheck": bool(override), "results": results,
            "blocked": [r["name"] for r in required_missing],
            "missing_optional": [r["name"] for r in limited]}


def check_ports(host="127.0.0.1", ports=(631, 9100, 515, 8080), verbose=True):
    """Are these ports accepting connections right now?

    Separate from the bind test above: this is the question "did the harness I just
    started actually take the ports", which a running process does not answer.
    """
    missing = []
    for port in ports:
        sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        sock.settimeout(1.0)
        try:
            if sock.connect_ex((host, port)) != 0:
                missing.append(port)
        finally:
            sock.close()
    if verbose:
        if missing:
            print("not accepting connections on %s: %s" % (host, missing))
        else:
            print("all of %s accept connections on %s" % (list(ports), host))
    return {"host": host, "ports": list(ports), "missing": missing,
            "ok": not missing}


def main(argv=None):
    argv = list(sys.argv[1:] if argv is None else argv)
    host = "127.0.0.1"
    if "--host" in argv:
        host = argv[argv.index("--host") + 1]
    as_json = "--json" in argv
    if "--check-ports" in argv:
        ports = (631, 9100, 515, 8080)
        if "--ports" in argv:
            ports = tuple(int(part) for part in argv[argv.index("--ports") + 1].split(","))
        result = check_ports(host=host, ports=ports, verbose=not as_json)
        if as_json:
            print(json.dumps(result, indent=2))
        return 0 if result["ok"] else 1
    override = None
    if "--selfcheck-ports" in argv:
        override = {"ipp": 1631, "raw": 19100, "lpd": 1515, "escl": 18080}
        print("SELF-CHECK: using stand-in ports %s. This checks the script, not the rig, "
              "and proves nothing about the ports the app dials." % override,
              file=sys.stderr if as_json else sys.stdout)
    report = check(host=host, verbose=not as_json, override=override)
    if as_json:
        print(json.dumps(report, indent=2))
    return 0 if report["ready"] else 1


if __name__ == "__main__":
    sys.exit(main())
