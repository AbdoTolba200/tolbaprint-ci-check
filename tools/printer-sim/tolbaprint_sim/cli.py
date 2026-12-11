"""Command line entry point.

    python -m tolbaprint_sim.cli list
    python -m tolbaprint_sim.cli serve --scenario busy
    python -m tolbaprint_sim.cli serve --scenario healthy --log-dir ./logs
    python -m tolbaprint_sim.cli selftest
    python -m tolbaprint_sim.cli expectations --out EXPECTATIONS.md
"""

import argparse
import json
import os
import signal
import sys
import time

from . import harness as harness_mod
from . import scenarios


def _print_banner(run):
    scenario = run.scenario
    addresses = harness_mod.local_addresses()
    print("=" * 78)
    print("TolbaPrint simulated printer: %s" % scenario["key"])
    print("  %s" % scenario["title"])
    print("  %s" % scenario["intent"])
    print("-" * 78)
    print("Point the app at one of these addresses:")
    for address in addresses:
        print("  %-16s ipp://%s:%d/ipp/print" % ("", address, run.ports["ipp"]))
        print("  %-16s host %s  (LPD %d, raw %d, SNMP udp %d)"
              % ("", address, run.ports["lpd"], run.ports["raw"], run.ports["snmp"]))
    credentials = scenario["credentials"]
    print("-" * 78)
    if credentials.get("ipp"):
        user, password, requirement = credentials["ipp"]
        print("  IPP credentials: %s / %s  (%s)" % (user, password, requirement))
    else:
        print("  IPP: no listener or no credentials in this scenario")
    print("  SNMP community : %s" % (credentials.get("snmp_community") or "none"))
    if credentials.get("snmp_v3"):
        user, auth, priv = credentials["snmp_v3"]
        print("  SNMPv3 USM     : user %s  auth SHA %s  priv AES %s"
              % (user, auth, priv))
    else:
        print("  SNMPv3 USM     : none configured in this scenario")
    print("  LPD queue      : %s" % credentials.get("lpd_queue", "lp"))
    print("-" * 78)
    print("What the app must do:")
    for line in scenario["expected"]:
        print("  + %s" % line)
    print("What it must not claim:")
    for line in scenario["must_not"]:
        print("  - %s" % line)
    print("=" * 78)


def cmd_list(_args):
    print("%-22s %s" % ("scenario", "what it simulates"))
    print("-" * 78)
    for key in sorted(scenarios.SCENARIOS):
        scenario = scenarios.SCENARIOS[key]
        print("%-22s %s" % (key, scenario["title"]))
    return 0


def cmd_serve(args):
    ports = {}
    for name in ("ipp", "ipps", "snmp", "lpd", "raw"):
        value = getattr(args, "%s_port" % name)
        if value is not None:
            ports[name] = value
    log_dir = args.log_dir or os.path.join(os.getcwd(), "tolba-sim-logs")
    os.makedirs(log_dir, exist_ok=True)
    # The pid belongs in the name. A second of resolution is not enough when two
    # simulators of the same scenario start together - `cargo test` runs the wire
    # tests in parallel and two of them use "healthy" - and two processes writing
    # one path is how log lines got spliced and lost.
    log_path = os.path.join(log_dir, "%s-%s-%d.jsonl"
                            % (args.scenario, time.strftime("%Y%m%d-%H%M%S"),
                               os.getpid()))

    try:
        run = harness_mod.Harness(args.scenario, host=args.host, ports=ports,
                                  log_path=log_path, echo=not args.quiet,
                                  mdns_enabled=not args.no_mdns,
                                  ssdp_enabled=not args.no_ssdp,
                                  capture_dir=args.capture_dir,
                                  control_port=args.control_port,
                                  escl_port=args.escl_port)
        run.start()
    except PermissionError as exc:
        print("cannot bind: %s" % exc, file=sys.stderr)
        print("Ports below 1024 need root or admin. Run with sudo, or pass "
              "--ipp-port/--ipps-port/--snmp-port/--lpd-port/--raw-port. The app's LPD "
              "client only talks to 515, so LPD needs the real port.", file=sys.stderr)
        return 2
    except OSError as exc:
        print("cannot start: %s" % exc, file=sys.stderr)
        return 2

    _print_banner(run)
    print("Log: %s" % log_path)
    manifest = run.write_manifest(log_dir)
    print("Manifest: %s" % manifest)
    print("Ctrl-C to stop.")

    stopping = {"flag": False}

    def _handle(signum, frame):
        stopping["flag"] = True

    signal.signal(signal.SIGINT, _handle)
    signal.signal(signal.SIGTERM, _handle)
    try:
        while not stopping["flag"]:
            time.sleep(0.3)
    finally:
        snapshot = run.snapshot()
        run.stop()
        snapshot_path = os.path.join(log_dir, "%s-snapshot-%s-%d.json"
                                     % (args.scenario, time.strftime("%Y%m%d-%H%M%S"),
                                        os.getpid()))
        with open(snapshot_path, "w", encoding="utf-8") as handle:
            json.dump(snapshot, handle, indent=2, ensure_ascii=False)
        print("\nStopped. Snapshot: %s" % snapshot_path)
        print("Send the .jsonl and the snapshot back with the app result.")
    return 0


def cmd_expectations(args):
    from .expectations_doc import render
    text = render()
    if args.out:
        with open(args.out, "w", encoding="utf-8") as handle:
            handle.write(text)
        print("wrote %s" % args.out)
    else:
        print(text)
    return 0


def cmd_selftest(args):
    from . import selftest
    only = [k.strip() for k in args.only.split(",")] if args.only else None
    return selftest.run(verbose=not args.quiet, only=only)


def main(argv=None):
    parser = argparse.ArgumentParser(prog="tolbaprint_sim")
    sub = parser.add_subparsers(dest="command")

    list_parser = sub.add_parser("list", help="list scenarios")
    list_parser.set_defaults(func=cmd_list)

    serve = sub.add_parser("serve", help="run one scenario")
    serve.add_argument("--scenario", required=True, choices=sorted(scenarios.SCENARIOS))
    serve.add_argument("--host", default="0.0.0.0")
    serve.add_argument("--ipp-port", type=int)
    serve.add_argument("--ipps-port", type=int)
    serve.add_argument("--snmp-port", type=int)
    serve.add_argument("--lpd-port", type=int)
    serve.add_argument("--raw-port", type=int)
    serve.add_argument("--log-dir")
    serve.add_argument("--quiet", action="store_true")
    serve.add_argument("--no-mdns", action="store_true",
                       help="do not advertise: for machines where multicast is absent or "
                            "shared, and for the emulator pass where it cannot be reached")
    serve.add_argument("--no-ssdp", action="store_true",
                       help="do not answer SSDP M-SEARCH: the same multicast caveat as "
                            "--no-mdns, and the emulator pass cannot reach it either")
    serve.add_argument("--capture-dir",
                       help="write every request body and payload here, with index.jsonl")
    serve.add_argument("--escl-port", type=int,
                       help="serve the eSCL scanner half on this port")
    serve.add_argument("--control-port", type=int,
                       help="serve the loopback control surface on this port: it moves the "
                            "simulated device's state and reports the Print-Job count, so a "
                            "scenario can check what the printer accepted rather than what a "
                            "screen says")
    serve.set_defaults(func=cmd_serve)

    expectations = sub.add_parser("expectations", help="write the expectations document")
    expectations.add_argument("--out")
    expectations.set_defaults(func=cmd_expectations)

    selftest_parser = sub.add_parser("selftest", help="prove the harness itself works")
    selftest_parser.add_argument("--quiet", action="store_true")
    selftest_parser.add_argument("--only", help="comma-separated scenario keys")
    selftest_parser.set_defaults(func=cmd_selftest)

    args = parser.parse_args(argv)
    if not getattr(args, "func", None):
        parser.print_help()
        return 1
    return args.func(args)


if __name__ == "__main__":
    sys.exit(main())
