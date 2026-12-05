#!/usr/bin/env python3
"""Run several simulated printers at once, one command, one fleet.

Why this exists: the emulator pass has been one printer per run. A run that has
IPP on 631, RAW on 9100, LPD on 515 and SNMP on 161 in the same second is the
same device answering four protocols, which is what a real modern printer does;
several devices at once is a different thing and this file does both, with the
limit stated rather than hidden:

    On the Android emulator only 10.0.2.2 reaches the host (the emulator's own
    alias for the host loopback). The app builds ONE candidate per IP address,
    so a fleet sharing one address shows the app ONE printer however many ports
    answer. Several printers that the app must DISCOVER therefore need several
    reachable addresses in 10.0.2.0/24, and that is a networking question, not a
    harness question. `run` prints this warning when every printer shares an
    address instead of letting a reader assume otherwise.

Usage, from the repo root (the package is tools/printer-sim):

    python3 tools/printer-sim/fleet.py run --config tools/printer-sim/fleet.json \
        --log-dir /tmp/sim-fleet

    python3 tools/printer-sim/fleet.py status --config tools/printer-sim/fleet.json

`run` stays in the foreground, writes one wire log per printer, writes
fleet-status.json beside them, and stops every printer on Ctrl-C or SIGTERM.
`status` re-probes the configured ports from the host and prints a table; it
exits non-zero if any configured port does not answer, so a step can refuse to
test the app against a fleet that is not up.

This file changes nothing in the app or in the package. It imports the package
and drives Harness directly.
"""

import argparse
import inspect
import json
import os
import signal
import socket
import sys
import threading
import time

HERE = os.path.dirname(os.path.abspath(__file__))
if HERE not in sys.path:
    sys.path.insert(0, HERE)

TCP_PROTOCOLS = ("ipp", "ipps", "raw", "lpd")
ALL_PROTOCOLS = TCP_PROTOCOLS + ("snmp",)


def load_config(path):
    with open(path, "r", encoding="utf-8") as handle:
        config = json.load(handle)
    printers = config.get("printers") or []
    if not printers:
        raise SystemExit("fleet: %s lists no printers" % path)
    ids = set()
    for index, printer in enumerate(printers):
        printer.setdefault("id", "printer-%d" % (index + 1))
        printer.setdefault("scenario", "healthy")
        printer.setdefault("host", config.get("host", "0.0.0.0"))
        printer.setdefault("ports", {})
        printer.setdefault("protocols", sorted(printer["ports"]) or list(TCP_PROTOCOLS))
        if printer["id"] in ids:
            raise SystemExit("fleet: duplicate printer id %r" % printer["id"])
        ids.add(printer["id"])
        unknown = [p for p in printer["protocols"] if p not in ALL_PROTOCOLS]
        if unknown:
            raise SystemExit("fleet: printer %r names unknown protocol(s) %s"
                             % (printer["id"], ", ".join(unknown)))
    # Two printers cannot bind the same address and port. Catch it here, before
    # anything starts, because a half-started fleet is worse than a refusal.
    seen = {}
    for printer in printers:
        for name, port in printer["ports"].items():
            if not str(port).isdigit() or not 1 <= int(port) <= 65535:
                raise SystemExit("fleet: printer %r gives %s the port %r, which is not a "
                                 "port number (1-65535)" % (printer["id"], name, port))
            key = (printer["host"], int(port))
            if key in seen:
                raise SystemExit(
                    "fleet: printers %r and %r both want %s:%d (%s); give each printer "
                    "its own port, or its own address when several must share a port"
                    % (seen[key], printer["id"], key[0], key[1], name))
            seen[key] = printer["id"]
    return config, printers


def device_keys():
    """The keyword names PrinterModel accepts, so a bad identity key is named
    here rather than as a TypeError from inside the package."""
    try:
        from tolbaprint_sim.printer_model import PrinterModel
    except Exception as exc:  # package not importable yet
        raise SystemExit("fleet: cannot import tolbaprint_sim (%s); run from the repo "
                         "root or add tools/printer-sim to PYTHONPATH" % exc)
    params = inspect.signature(PrinterModel.__init__).parameters
    return {name for name in params if name != "self"}


def _model_profile_module():
    """The profile loader, from the package when it has one and from the copy that
    ships beside this file otherwise. The loader uses a relative import because it
    lives inside the package, so the file copy is registered under the package's
    own name rather than imported as a loose module."""
    try:
        from tolbaprint_sim import model_profile
        return model_profile
    except ImportError:
        pass
    import importlib.util
    try:
        import tolbaprint_sim  # noqa: F401  (the relative import inside needs the package)
    except ImportError as exc:
        raise SystemExit("fleet: cannot import the tolbaprint_sim package (%s); run from the "
                         "repo root or set PYTHONPATH to tools/printer-sim" % exc)
    path = os.path.join(HERE, "model_profile.py")
    if not os.path.exists(path):
        raise SystemExit("fleet: the package has no model_profile module and there is none "
                         "beside fleet.py (%s)" % path)
    spec = importlib.util.spec_from_file_location("tolbaprint_sim.model_profile", path)
    module = importlib.util.module_from_spec(spec)
    sys.modules["tolbaprint_sim.model_profile"] = module
    spec.loader.exec_module(module)
    return module


def profile_device(printer, config_path):
    """The device block for this printer, from a model profile when it names one.

    The profile loader is the one already used for the model profiles, so a profile
    that names a key PrinterModel does not accept fails here with that key named,
    rather than as a TypeError inside the package."""
    path = printer.get("profile")
    if not path:
        return None
    if not os.path.isabs(path):
        candidates = [os.path.join(os.path.dirname(os.path.abspath(config_path)), path),
                      os.path.join(HERE, path), os.path.join(os.getcwd(), path)]
        path = next((c for c in candidates if os.path.exists(c)), path)
    if not os.path.exists(path):
        raise SystemExit("fleet: printer %r names profile %r and no such file exists"
                         % (printer["id"], printer["profile"]))
    model_profile = _model_profile_module()
    try:
        profile = model_profile.load(path)
        return model_profile.device_kwargs(profile, printer.get("device"))
    except model_profile.ProfileError as exc:
        raise SystemExit("fleet: printer %r profile %s: %s" % (printer["id"], path, exc))


def apply_identity(harness, printer, config_path):
    """Give this printer its own identity: the device dict the scenario would have
    built, with the profile and any inline overrides on top. Harness reads
    scenario["device"] in _build_model at start(), so this has to happen before
    start()."""
    device = profile_device(printer, config_path)
    overrides = printer.get("device") or {}
    if device is None:
        if not overrides:
            return {}
        allowed = device_keys()
        bad = sorted(set(overrides) - allowed)
        if bad:
            raise SystemExit(
                "fleet: printer %r sets device key(s) PrinterModel does not accept: %s. "
                "Accepted keys are: %s"
                % (printer["id"], ", ".join(bad), ", ".join(sorted(allowed))))
        device = dict(overrides)
    scenario = dict(harness.scenario)
    merged = dict(scenario.get("device") or {})
    merged.update(device)
    scenario["device"] = merged
    harness.scenario = scenario
    return {"make_model": merged.get("make_model", ""), "source":
            printer.get("profile") or "inline device keys"}


def probe(host, port, timeout=1.5):
    """Is something answering on this TCP port from here? Loopback counts as here."""
    target = host if host not in ("0.0.0.0", "", None) else "127.0.0.1"
    started = time.time()
    sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    sock.settimeout(timeout)
    try:
        sock.connect((target, int(port)))
        return True, round((time.time() - started) * 1000, 1), ""
    except OSError as exc:
        return False, round((time.time() - started) * 1000, 1), str(exc)
    finally:
        sock.close()


def cmd_run(args):
    from tolbaprint_sim.harness import Harness

    config, printers = load_config(args.config)
    log_dir = args.log_dir or os.path.join(os.getcwd(), "sim-fleet")
    os.makedirs(log_dir, exist_ok=True)

    hosts = {printer["host"] for printer in printers}
    if len(hosts) == 1:
        print("fleet: all %d printers share one address (%s). The app builds one "
              "candidate per IP, so it will show ONE printer from this fleet however "
              "many ports answer. That is a protocol-coverage run, not a "
              "several-printers-discovered run." % (len(printers), hosts.pop()))

    started = []
    stop = threading.Event()

    def _stop_all(*_):
        stop.set()
        for harness in started:
            try:
                harness.stop()
            except Exception as exc:
                print("fleet: stopping %s raised %s" % (harness.scenario.get("key"), exc))
        raise SystemExit(0)

    signal.signal(signal.SIGINT, _stop_all)
    signal.signal(signal.SIGTERM, _stop_all)

    for printer in printers:
        ports = {name: int(port) for name, port in printer["ports"].items()}
        harness = Harness(
            printer["scenario"],
            host=printer["host"],
            ports=ports,
            log_path=os.path.join(log_dir, "%s.jsonl" % printer["id"]),
            echo=False,
            mdns_enabled=False,
        )
        identity = apply_identity(harness, printer, args.config)
        try:
            harness.start()
        except Exception as exc:  # a bad port raises OverflowError, not OSError
            _stop_all()
            raise SystemExit("fleet: printer %r could not start on %s (%s); nothing is "
                             "left running" % (printer["id"], ports, exc))
        started.append(harness)
        print("fleet: %-10s %-22s %s  -> %s"
              % (printer["id"], identity.get("make_model", "(scenario identity)"),
                 " ".join("%s=%d" % (k, v) for k, v in sorted(ports.items())),
                 os.path.join(log_dir, "%s.jsonl" % printer["id"])))

    # Readiness: the fleet says it is up only when every configured port answers
    # from this side. A printer that failed to bind must not read as running.
    status = {"started_at": time.time(), "log_dir": log_dir, "printers": []}
    bad = []
    for printer, harness in zip(printers, started):
        entry = {"id": printer["id"], "scenario": printer["scenario"],
                 "host": printer["host"], "ports": printer["ports"],
                 "identity": harness.model.make_model if harness.model else "",
                 "serial": harness.model.serial if harness.model else "",
                 "log": os.path.join(log_dir, "%s.jsonl" % printer["id"]),
                 "probes": {}}
        for name in printer["protocols"]:
            if name == "snmp":
                entry["probes"]["snmp"] = {"probed": False,
                                           "note": "UDP; not probed from here"}
                continue
            ok, ms, err = probe(printer["host"], printer["ports"][name])
            entry["probes"][name] = {"probed": True, "answering": ok, "ms": ms,
                                     "error": err}
            if not ok:
                bad.append("%s:%s" % (printer["id"], name))
        status["printers"].append(entry)
    status_path = os.path.join(log_dir, "fleet-status.json")
    with open(status_path, "w", encoding="utf-8") as handle:
        json.dump(status, handle, indent=2, ensure_ascii=False)
    if bad:
        _stop_all()
        raise SystemExit("fleet: these configured ports did not answer: %s. "
                         "Nothing is left running." % ", ".join(bad))
    print("fleet: %d printers up, every configured TCP port answering; status %s"
          % (len(started), status_path))
    print("fleet: Ctrl-C stops all of them.")
    try:
        while not stop.wait(1.0):
            pass
    except KeyboardInterrupt:
        _stop_all()
    return 0


def cmd_status(args):
    config, printers = load_config(args.config)
    rows = []
    missing = []
    for printer in printers:
        for name in printer["protocols"]:
            if name == "snmp":
                rows.append((printer["id"], name, printer["ports"].get("snmp"), "udp", ""))
                continue
            ok, ms, err = probe(printer["host"], printer["ports"][name])
            rows.append((printer["id"], name, printer["ports"][name],
                         "yes %sms" % ms if ok else "NO", err))
            if not ok:
                missing.append("%s:%s" % (printer["id"], name))
    width = max(len(row[0]) for row in rows)
    for printer_id, name, port, state, err in rows:
        print("%-*s  %-5s %-6s %s%s"
              % (width, printer_id, name, port, state, ("  " + err) if err else ""))
    if missing:
        print("fleet: not answering: %s" % ", ".join(missing))
        return 1
    return 0


def main(argv=None):
    parser = argparse.ArgumentParser(prog="fleet.py")
    sub = parser.add_subparsers(dest="command")
    run = sub.add_parser("run", help="start every printer in the fleet")
    run.add_argument("--config", required=True)
    run.add_argument("--log-dir")
    run.set_defaults(func=cmd_run)
    status = sub.add_parser("status", help="probe the fleet's ports from here")
    status.add_argument("--config", required=True)
    status.set_defaults(func=cmd_status)
    args = parser.parse_args(argv)
    if not getattr(args, "func", None):
        parser.print_help()
        return 1
    return args.func(args)


if __name__ == "__main__":
    sys.exit(main())
