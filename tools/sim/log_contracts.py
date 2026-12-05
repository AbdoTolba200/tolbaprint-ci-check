"""The app's own log lines, resolved from the source tree at run time.

A scenario that greps logcat for a hardcoded string is only a check while that string is
still what the app writes. When the app renames a line, the grep does not fail - it finds
nothing, and "nothing found" reads exactly like "the thing did not happen". That is the
same defect as a status badge with no evidence behind it, so this module removes the
hardcoding: every string a scenario depends on is looked up in the source before anything
is driven, and a missing string fails the scenario there instead of passing quietly.

Usage:
    python3 tools/sim/log_contracts.py --json [--root REPO_ROOT]

Exit codes: 0 all resolved, 1 a contract could not be resolved (message on stderr naming
the contract, the prefix and the file) or a source file is missing.
"""

import argparse
import json
import os
import re
import subprocess
import sys

# Each contract is (id, file candidates, literal prefix). The prefix is what the app's log
# line starts with, quoted from the source at the ref this table was written against
# (ec57c2a). When the app renames a line, the fix is this table - and the scenario fails
# loudly until it is fixed, which is the point.
SOURCE_CANDIDATES = [
    "app/src/main/java/com/mtolba/printerhubpro/network/PrinterNetworkTools.kt",
    "app/src/main/java/com/mtolba/printerhubpro/PrinterNetworkTools.kt",
]

CONTRACTS = [
    ("sweep_start", "Starting LAN sweep: "),
    ("sweep_refused", "LAN sweep refused by the engine: "),
    ("sweep_truncated", "LAN sweep truncated: "),
    ("sweep_summary", "LAN sweep: "),
    ("candidates", "LAN scan found "),
]

LITERAL = re.compile(r'"((?:[^"\\]|\\.)*)"')


def find_source(root):
    for candidate in SOURCE_CANDIDATES:
        path = os.path.join(root, candidate)
        if os.path.isfile(path):
            return path
    return None


def resolve(root):
    path = find_source(root)
    if path is None:
        raise SystemExit(
            "log_contracts: none of the source files exist under %s:\n  %s\n"
            "The file moved. Update SOURCE_CANDIDATES in tools/sim/log_contracts.py; "
            "until then a scenario cannot check what it depends on."
            % (root, "\n  ".join(SOURCE_CANDIDATES)))
    with open(path, "r", encoding="utf-8") as handle:
        source = handle.read()
    literals = LITERAL.findall(source)
    resolved, missing = {}, []
    for contract_id, prefix in CONTRACTS:
        matches = [lit for lit in literals if lit.startswith(prefix)]
        if matches:
            resolved[contract_id] = matches[0]
        else:
            missing.append((contract_id, prefix))
    if missing:
        lines = ["log_contracts: the app no longer writes these lines in %s:" % path]
        for contract_id, prefix in missing:
            lines.append('  %-16s expected a literal starting with %r' % (contract_id, prefix))
        lines.append("A scenario that greps for a line the app does not write would report "
                     '"nothing found" for a run where the thing happened. Fix the prefix in '
                     "tools/sim/log_contracts.py against the current source.")
        raise SystemExit("\n".join(lines))
    resolved["_source"] = os.path.relpath(path, root)
    # The ref matters as much as the string: a scenario that resolves its strings from an
    # older tree than the one it tests has the same defect one layer down. Recorded so a run
    # can show what it was looking for and where it read it.
    resolved["_ref"] = _git_ref(root)
    return resolved


def _git_ref(root):
    try:
        out = subprocess.run(["git", "-C", root, "rev-parse", "HEAD"],
                             stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                             timeout=10, check=False)
    except (OSError, subprocess.SubprocessError):
        return "unknown (git not available)"
    ref = out.stdout.decode("utf-8", "replace").strip()
    return ref or "unknown (not a git tree)"


def main(argv=None):
    parser = argparse.ArgumentParser(add_help=True)
    parser.add_argument("--root", default=os.environ.get("REPO_ROOT", os.getcwd()))
    parser.add_argument("--json", action="store_true")
    args = parser.parse_args(argv)
    resolved = resolve(args.root)
    if args.json:
        json.dump(resolved, sys.stdout)
        sys.stdout.write("\n")
    else:
        for key, value in resolved.items():
            print("%s\t%s" % (key, value))
    return 0


if __name__ == "__main__":
    sys.exit(main())
