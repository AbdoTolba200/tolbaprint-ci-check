#!/usr/bin/env python3
"""Ask the running simulator what it has seen. For steps files.

The claim "the app did not print twice" is settled by counting the Print-Job requests the
printer received. A screen that says "sent once" is the app's opinion about itself, so it
is the wrong evidence for that row and this is the right one.

    python3 tools/sim/simcount.py --port 18631 --key print_jobs_received

Exit 0 with the number on stdout. Exit 2 when the control surface cannot be reached, and
exit 3 when it answers without the key: a step that cannot get the count must fail, not
pass on absence.
"""
import argparse
import json
import sys
import urllib.request


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--port", type=int, required=True)
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--key", default="print_jobs_received")
    parser.add_argument("--json", action="store_true")
    args = parser.parse_args()

    url = "http://%s:%d/counts" % (args.host, args.port)
    try:
        with urllib.request.urlopen(url, timeout=5) as response:
            counts = json.loads(response.read().decode("utf-8"))
    except Exception as exc:
        print("cannot reach the simulator's control surface at %s: %s" % (url, exc),
              file=sys.stderr)
        return 2
    if args.json:
        print(json.dumps(counts, sort_keys=True))
        return 0
    if args.key not in counts:
        print("the control surface answered without %r: %s" % (args.key, sorted(counts)),
              file=sys.stderr)
        return 3
    print(counts[args.key])
    return 0


if __name__ == "__main__":
    sys.exit(main())
