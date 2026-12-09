#!/usr/bin/env python3
"""Fail on an import of a class that only exists in a JDK module Android does not ship.

Why this exists. `com.sun.net.httpserver.HttpServer` compiles on a desktop JVM and is absent from
Android's unit-test compile classpath. A test that imports it takes the whole test source set down:
the Gradle job fails on `compileDebugUnitTestKotlin`, not on a named test, and the run reports
"0 tests executed". Three files in B0's Wi-Fi Direct stack did exactly that and got through a
review because they compile anywhere except where they run. This checks the files themselves,
before any compile, so the report names the file and the line instead of a compiler cascade.

What it proves: no file under app/ imports from a JDK-only module. What it does not prove: that
every other import resolves on Android, or that the code behind these imports works. It prints how
many files it read and how many imports it checked, because a green that does not say what it
looked at is not a measurement.

Adding a prefix here is a deliberate act: the list below is the set of JDK modules Android does not
ship, not a guess at "unusual imports".
"""

import pathlib
import re
import sys

# Packages that live in JDK modules absent from android.jar. Each entry is a package prefix.
JDK_ONLY = (
    "com.sun.",          # jdk.httpserver, jdk.attach, tools.jar internals
    "sun.",              # JDK internals
    "jdk.",              # jdk.* module packages
    "java.lang.management.",   # java.management
    "javax.management.",       # java.management
    "javax.naming.",           # java.naming
    "javax.script.",           # java.scripting
    "javax.smartcardio.",      # java.smartcardio
    "javax.security.sasl.",    # java.security.sasl
    "javax.transaction.xa.",   # java.transaction.xa
    "javax.rmi.",              # java.rmi
    "javax.xml.bind.",         # java.xml.bind (removed in 11)
    "javax.annotation.processing.",  # java.compiler
    "org.ietf.jgss.",          # java.security.jgss
)

IMPORT = re.compile(r"^\s*import\s+(static\s+)?([A-Za-z0-9_.]+)")
SOURCES = ("app",)


def main() -> int:
    root = pathlib.Path(__file__).resolve().parent.parent
    files = 0
    imports = 0
    offenders = []
    for top in SOURCES:
        base = root / top
        if not base.is_dir():
            continue
        for path in sorted(base.rglob("*")):
            if path.suffix not in (".kt", ".java"):
                continue
            if any(part == "build" for part in path.parts):
                continue
            files += 1
            try:
                text = path.read_text(encoding="utf-8", errors="replace")
            except OSError as exc:
                offenders.append((path, 0, "unreadable: %s" % exc))
                continue
            for number, line in enumerate(text.splitlines(), start=1):
                match = IMPORT.match(line)
                if not match:
                    continue
                imports += 1
                name = match.group(2)
                for prefix in JDK_ONLY:
                    if name.startswith(prefix):
                        offenders.append((path, number, name))
                        break

    print("files read: %d, imports checked: %d, JDK-only imports: %d" % (files, imports, len(offenders)))
    if not files:
        print("::error title=Nothing was checked::no Kotlin or Java sources were found under app/, so a green here means nothing")
        return 1
    for path, number, name in offenders:
        rel = path.relative_to(root)
        where = "%s:%d" % (rel, number) if number else str(rel)
        print("::error title=JDK-only import::%s imports %s, which Android does not ship" % (where, name))
    if offenders:
        print("FAILED: %d JDK-only import(s). Use a class Android ships, or a test fixture that does." % len(offenders))
        return 1
    print("OK: every import under app/ comes from a package Android ships.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
