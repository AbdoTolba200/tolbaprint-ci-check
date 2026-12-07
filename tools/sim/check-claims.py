#!/usr/bin/env python3
"""Check the citations in the simulator step files against the tree they cite.

Why this exists: three step files carried claims like "the LAN sweep scans
settings.defaultSubnet, which is 192.168.1 (Models.kt:183, SettingsStore.kt:331)"
and "IPPS cannot be expressed (manual_add_printer_screen.dart:112)". Every one was
true when it was written and false by the time it was read, and every one read as a
measurement rather than as a note. A note that names a file and a line can be
checked; a note that explains why the app behaves as it does cannot, and must not be
written as though it were observed.

What this checks, and only this:
  * every "path.ext:LINE" citation names a file that exists in the tree;
  * the line number is inside that file;
  * the file's extension is one this tree actually builds from.

It does not check that the line still says what the note claims - that is a human
reading, and pretending otherwise would be the same mistake in a new coat. What it
does do is fail loudly when a citation points at nothing, which is how the three
stale claims above survived.

Usage: python3 tools/sim/check-claims.py [--root .] [files...]
Exit 0 when every citation resolves, 1 when any does not.
"""
from __future__ import annotations

import os
import re
import sys

CITATION = re.compile(r"([A-Za-z0-9_./-]+\.(?:kt|dart|rs|py|sh|yml|yaml|json|md|arb)):(\d+)")
KNOWN_SUFFIXES = {".kt", ".dart", ".rs", ".py", ".sh", ".yml", ".yaml", ".json", ".md", ".arb"}

# Files whose citations are checked. The step files are the ones that carry claims
# about the app; lib.sh and drive-app.sh carry the harness's own notes.
DEFAULT_GLOBS = ("tools/sim/steps", "tools/sim")


def find_sources(root: str, extra: list[str]) -> list[str]:
    if extra:
        return extra
    out: list[str] = []
    for relative in DEFAULT_GLOBS:
        base = os.path.join(root, relative)
        if not os.path.isdir(base):
            continue
        for name in sorted(os.listdir(base)):
            if name.endswith(".sh"):
                out.append(os.path.join(base, name))
    return out


def index_tree(root: str) -> dict[str, str]:
    """Map basename -> full path for every file with a suffix this tree builds from."""
    index: dict[str, str] = {}
    for directory, _, names in os.walk(root):
        if "/.git" in directory or directory.endswith("/.git"):
            continue
        for name in names:
            if os.path.splitext(name)[1] in KNOWN_SUFFIXES:
                index.setdefault(name, os.path.join(directory, name))
    return index


def line_count(path: str) -> int:
    with open(path, "rb") as handle:
        return handle.read().count(b"\n") + 1


def main(argv: list[str]) -> int:
    root = "."
    extra: list[str] = []
    args = argv[1:]
    while args:
        arg = args.pop(0)
        if arg == "--root":
            root = args.pop(0)
        else:
            extra.append(arg)

    index = index_tree(root)
    failures = 0
    checked = 0
    for source in find_sources(root, extra):
        with open(source, encoding="utf-8", errors="replace") as handle:
            text = handle.read()
        for match in CITATION.finditer(text):
            cited, line_text = match.group(1), match.group(2)
            checked += 1
            base = os.path.basename(cited)
            target = index.get(base)
            where = f"{os.path.relpath(source, root)}: {cited}"
            if target is None:
                print(f"FAIL {where} - no such file in the tree")
                failures += 1
                continue
            total = line_count(target)
            line = int(line_text)
            if line < 1 or line > total:
                print(f"FAIL {where} - {os.path.relpath(target, root)} has {total} lines")
                failures += 1
                continue
            # Printed on success too: a checker whose green is silent cannot be told from one
            # that never ran.
            print(f"ok   {where} - {os.path.relpath(target, root)} line {line} of {total}")
    print(f"checked {checked} citation(s) in {len(find_sources(root, extra))} file(s); {failures} unresolved")
    return 0 if failures == 0 else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))
