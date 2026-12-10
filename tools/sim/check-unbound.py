#!/usr/bin/env python3
"""Find shell names a script uses and nothing defines.

Written after a run died at _common.sh:1282 on PREVIEW_SCROLL_HOW: unbound variable. The
name was assigned inside _scroll_preview, which only runs when the preview has to be
scrolled, so the message that mentioned it was fine whenever a scroll had happened and
fatal when it had not. Under set -u that is not a message, it is the end of the run.

    python3 check-unbound.py tools/sim/lib.sh tools/sim/steps/_common.sh tools/sim/steps/*.sh

Exit 1 when a name is used and never assigned. Names a caller is expected to export are
listed in CALLER_VARS; anything else has to be assigned in one of the files scanned.
"""
import glob
import os
import re
import sys

CALLER_VARS = {
    # set by drive-app.sh and by the workflow before these files are sourced
    "ARTIFACTS", "UI", "ADB", "SERIAL", "SIM_HOST", "SIM_PORT", "IPPS_PORT",
    "PACKAGE", "FRONTEND", "STEP_RESULTS", "FIXTURE_PDF", "FIXTURE_SLIDES",
    "LIB", "HERE", "PWD", "HOME", "PATH", "TMPDIR", "BASH_SOURCE", "RANDOM",
    "WAIT", "SCROLL_LOOKS", "TAP_WAIT_SECONDS", "STEP_TIMEOUT", "ADB_TIMEOUT",
    "ADB_LONG_TIMEOUT", "PDF_REMOTE", "SLIDES_REMOTE", "SLIDES_MIME",
    "SLIDE_COUNT", "GITHUB_WORKSPACE", "ANDROID_HOME", "ANDROID_SDK_ROOT",
    "GITHUB_STEP_SUMMARY", "GITHUB_RUN_ID", "SIM_SCENARIO", "CI",
}

ASSIGN = re.compile(r"""(?:^|[\s;&|(])(?:local\s+|export\s+|readonly\s+|declare\s+)*"""
                    r"""([A-Za-z_][A-Za-z0-9_]*)=|"""
                    r"""(?:local|export|readonly|declare)\s+(?:-[a-zA-Z]+\s+)*"""
                    r"""([A-Za-z_][A-Za-z0-9_]*)(?=[\s=]|$)""")
FOR = re.compile(r"\bfor\s+([A-Za-z_][A-Za-z0-9_]*)\s+in\b")
READ = re.compile(r"\bread\s+(?:-[a-zA-Z]+\s+)*([A-Za-z_][A-Za-z0-9_ ]*)")
# ${NAME:-x} and ${NAME:=x} carry their own default, so an unset NAME is not a crash.
# ${NAME:-x} and ${NAME:=x} carry their own default, so an unset NAME is not a crash.
# The default is captured rather than lookahead-rejected: a lookahead makes the engine
# backtrack into a shorter name, which is how the first version reported ADB_LONG_TIMEOU.
USE = re.compile(r"\$\{([A-Za-z_][A-Za-z0-9_]*)(:?[-=][^}]*)?\}|\$([A-Za-z_][A-Za-z0-9_]*)")
LOCAL = re.compile(r"^\s*(?:local|declare|readonly)\s+(?:-[a-zA-Z]+\s+)*(.+)$")
FUNC = re.compile(r"^\s*([A-Za-z_][A-Za-z0-9_]*)\(\)\s*\{", re.M)


def scan(paths):
    assigned, used, funcs = set(), {}, set()
    for path in paths:
        with open(path, encoding="utf-8", errors="replace") as handle:
            text = handle.read()
        funcs |= set(FUNC.findall(text))
        for line in text.splitlines():
            stripped = line.strip()
            if stripped.startswith("#"):
                continue
            for match in ASSIGN.finditer(line):
                name = match.group(1) or match.group(2)
                if name:
                    assigned.add(name)
            assigned |= set(FOR.findall(line))
            for group in READ.findall(line):
                assigned |= set(group.split())
            for match in USE.finditer(line):
                if match.group(2):
                    continue          # carries a default: safe under set -u
                name = match.group(1) or match.group(3)
                used.setdefault(name, []).append((path, stripped[:120]))
    return assigned, used, funcs


def functions(text):
    """(name, start line, end line) for each top-level function, by the next definition.

    Not a parser: these files put every function at the top level and none of them nests,
    which is all this needs. A name used in one function and only ever assigned inside
    another is the shape that killed run 68, and that shape does not need a parser.
    """
    marks = [(match.start(), match.group(1)) for match in FUNC.finditer(text)]
    spans = []
    for index, (offset, name) in enumerate(marks):
        start = text.count("\n", 0, offset)
        end = (text.count("\n", 0, marks[index + 1][0]) if index + 1 < len(marks)
               else text.count("\n"))
        spans.append((name, start, end))
    return spans


def cross_function_uses(paths):
    """Names used in a function that only some other function assigns.

    Reported because the fix is one line: give the name a default, or assign it in the
    function that reads it. This is the PREVIEW_SCROLL_HOW defect, and a run ended on it.
    """
    findings = []
    for path in paths:
        with open(path, encoding="utf-8", errors="replace") as handle:
            lines = handle.read().splitlines()
        spans = functions("\n".join(lines))
        if not spans:
            continue
        top_end = spans[0][1]
        assigned_anywhere, assigned_at_top, per_function = set(), set(), {}
        for name, start, end in spans:
            body = "\n".join(lines[start:end])
            local = set()
            for match in ASSIGN.finditer(body):
                local.add(match.group(1) or match.group(2))
            for line in body.splitlines():
                declared = LOCAL.match(line)
                if declared:
                    for word in declared.group(1).split():
                        if re.match(r"^[A-Za-z_][A-Za-z0-9_]*$", word):
                            local.add(word)
            local |= set(FOR.findall(body))
            per_function[name] = local
            assigned_anywhere |= local
        for match in ASSIGN.finditer("\n".join(lines[:top_end])):
            assigned_at_top.add(match.group(1) or match.group(2))
        for name, start, end in spans:
            body = lines[start:end]
            for offset, line in enumerate(body):
                if line.strip().startswith("#"):
                    continue
                for match in USE.finditer(line):
                    if match.group(2):
                        continue
                    used = match.group(1) or match.group(3)
                    if (used in assigned_at_top or used in per_function[name]
                            or used in CALLER_VARS):
                        continue
                    if used in assigned_anywhere:
                        findings.append((path, start + offset + 1, name, used, line.strip()[:110]))
    return findings


def main(argv):
    paths = []
    for pattern in argv[1:] or ["tools/sim/lib.sh", "tools/sim/steps/_common.sh"]:
        paths.extend(sorted(glob.glob(pattern)) or [pattern])
    paths = [p for p in paths if os.path.exists(p)]
    if not paths:
        print("no files to scan", file=sys.stderr)
        return 3
    assigned, used, funcs = scan(paths)
    missing = {name: where for name, where in used.items()
               if name not in assigned and name not in CALLER_VARS and name not in funcs}
    for name in sorted(missing):
        path, line = missing[name][0]
        print("%s: %s is used and never assigned" % (os.path.basename(path), name))
        print("    %s" % line)
    cross = cross_function_uses(paths)
    for path, line_no, func, name, line in cross:
        print("%s:%d: %s is read in %s() but only assigned in another function"
              % (os.path.basename(path), line_no, name, func))
        print("    %s" % line)
    print("\n%d file(s), %d name(s) used, %d unassigned, %d assigned elsewhere only"
          % (len(paths), len(used), len(missing), len(cross)))
    return 1 if (missing or cross) else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
