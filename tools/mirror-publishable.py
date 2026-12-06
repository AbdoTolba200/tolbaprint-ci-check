#!/usr/bin/env python3
"""Which paths the PUBLIC mirror may publish. One rule engine, two callers.

push-gated.sh asks it what to copy into the mirror; tools/mirror-sync.sh asks it what the mirror
is allowed to hold. Keeping one engine is the point: when the copy step and the gate each had
their own idea of what was publishable, the gate proved a copy that was already wrong.

The decision is made by tools/mirror-allow.txt alone - never by a file suffix or a directory
name. That is what makes it fail closed: a kind of file nobody thought of is simply not listed,
so it is refused, instead of being published because no exclusion named it.

Usage:
  mirror-publishable.py ALLOWLIST < paths            # print the publishable ones
  mirror-publishable.py ALLOWLIST --refused < paths  # print the ones that are refused

Paths are read from stdin, one per line.
"""
import sys

# Never published, even inside an allowed prefix: a private key is not app code.
DENY = {
    'tools/printer-sim/tolbaprint_sim/certs/printer-cert.pem',
    'tools/printer-sim/tolbaprint_sim/certs/printer-key.pem',
}


def load_allowlist(path):
    entries = []
    with open(path, encoding='utf-8') as fh:
        for line in fh:
            line = line.strip()
            if not line or line.startswith('#'):
                continue
            entries.append(line)
    if not entries:
        raise SystemExit('REFUSED: %s lists nothing, so nothing is publishable' % path)
    return entries


def publishable(path, entries):
    if path in DENY:
        return False
    for entry in entries:
        if entry.endswith('/'):
            if path.startswith(entry):
                return True
        elif path == entry:
            return True
    return False


def main(argv):
    if len(argv) < 2:
        raise SystemExit('usage: mirror-publishable.py ALLOWLIST [--refused]')
    entries = load_allowlist(argv[1])
    want_refused = '--refused' in argv[2:]
    for line in sys.stdin:
        path = line.rstrip('\n')
        if not path:
            continue
        if publishable(path, entries) != want_refused:
            sys.stdout.write(path + '\n')
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv))
