#!/usr/bin/env python3
"""Every symbol the app declares is implemented in the committed native library.

JNI here binds by symbol name. An `external fun` in RustNetBridge compiles with nothing behind it, and
the failure is an UnsatisfiedLinkError the first time that call is reached on a device - not at build
time, not in a unit test, and not in the workflow that compares the committed library's bytes against
what the crate builds. Push 17 shipped exactly that: nativeResolveMarginChoice was declared and called,
the committed arm64 library exported 93 symbols without it, and every job that could have noticed was
green.

So the pinned export list - which the contract test already keeps in step with the crate and with the
Kotlin declarations - is read here and compared with what the committed library actually exports. It
reads files and runs nm; it builds nothing, which is why it can run on every push and not only on a
push that touches native/.

Exit 1 with the names when they disagree. A check that cannot fail is not a check: this one is run
against a library that predates a declaration in its own test below.
"""

from __future__ import annotations

import re
import subprocess
import sys

CONTRACT = "native/printer_core/tests/jni_export_contract.rs"
LIBRARY = "app/src/main/jniLibs/arm64-v8a/libprinter_core.so"
PREFIX = "Java_com_mtolba_printerhubpro_"
# A pin this small means the reader broke, not that the crate shrank. Both sides count 94 today.
FLOOR = 80


def pinned_exports(contract_path: str = CONTRACT) -> set[str]:
    source = open(contract_path, encoding="utf-8").read()
    block = source.split("const PINNED_EXPORTS", 1)[1].split("];", 1)[0]
    return set(re.findall(r'"(Java_[A-Za-z0-9_]+)"', block))


def library_exports(library_path: str = LIBRARY) -> set[str]:
    listing = subprocess.run(
        ["nm", "-D", "--defined-only", library_path], capture_output=True, text=True
    )
    if listing.returncode != 0:
        raise RuntimeError(f"nm failed on {library_path}: {listing.stderr.strip()}")
    exported = set()
    for line in listing.stdout.splitlines():
        parts = line.split()
        # "0000000000123456 T Java_..." - T is a defined text symbol, which is what JNI needs.
        if len(parts) >= 3 and parts[-2] in ("T", "t"):
            exported.add(parts[-1])
    return {name for name in exported if name.startswith(PREFIX)}


def compare(pinned: set[str], exported: set[str]) -> tuple[list[str], list[str]]:
    return sorted(pinned - exported), sorted(exported - pinned)


def main() -> int:
    pinned = pinned_exports()
    if len(pinned) < FLOOR:
        print(
            f"::error title=The pinned export list could not be read::only {len(pinned)} names were "
            f"found in {CONTRACT}, so this check would pass by accident. Fix the reader before "
            "trusting the result."
        )
        return 1
    try:
        exported = library_exports()
    except (RuntimeError, FileNotFoundError) as error:
        print(f"::error title=The committed library could not be read::{error}")
        return 1

    missing, extra = compare(pinned, exported)
    print(f"pinned {len(pinned)} symbols, {LIBRARY} exports {len(exported)} of them")

    if extra:
        print(
            "::error title=The committed library exports symbols the pin does not list::"
            + ", ".join(extra)
            + " - either the pin is behind the crate, or the library came from another source."
        )
    if missing:
        print(
            "::error title=The committed library is missing a symbol the app declares::"
            + ", ".join(missing)
            + " - an external declaration with no implementation compiles and then throws "
            "UnsatisfiedLinkError on a device. Rebuild and commit the libraries, or remove the "
            "declaration."
        )
    if missing or extra:
        return 1
    print("Every pinned symbol is implemented in the committed library.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
