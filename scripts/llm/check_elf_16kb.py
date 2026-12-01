#!/usr/bin/env python3
"""Fail unless every arm64 ELF shared library / executable is 16 KB page-size compatible.

Checks every PT_LOAD segment: p_align must be a multiple of 16384 (0x4000) and
p_offset % p_align must equal p_vaddr % p_align. Pure Python, no binutils needed.

Usage:  check_elf_16kb.py PATH [PATH...]
PATH may be a .so, a directory (scanned recursively) or an .apk/.aab (lib/arm64-v8a/*.so only).
For APKs also run:  zipalign -c -P 16 -v 4 app.apk   (Android build-tools 35+), which checks
that uncompressed .so entries are 16 KB aligned inside the zip.
Exit code 0 = all good, 1 = at least one bad library, 2 = nothing to check.
"""
import struct
import sys
import tempfile
import zipfile
from pathlib import Path

PAGE = 16384
PT_LOAD = 1


def check_elf(data: bytes, name: str):
    """Returns (ok, message). Only little-endian 64-bit ELF (arm64) is supported."""
    if data[:4] != b"\x7fELF":
        return True, f"{name}: not ELF, skipped"
    if data[4] != 2 or data[5] != 1:
        return False, f"{name}: not 64-bit little-endian ELF"
    e_machine = struct.unpack_from("<H", data, 18)[0]
    e_phoff, = struct.unpack_from("<Q", data, 32)
    e_phentsize, e_phnum = struct.unpack_from("<HH", data, 54)
    bad = []
    for i in range(e_phnum):
        off = e_phoff + i * e_phentsize
        p_type, _flags, p_offset, p_vaddr, _paddr, _filesz, _memsz, p_align = struct.unpack_from("<IIQQQQQQ", data, off)
        if p_type != PT_LOAD:
            continue
        if p_align % PAGE != 0:
            bad.append(f"segment {i}: p_align=0x{p_align:x} not a multiple of 0x4000")
        elif p_offset % p_align != p_vaddr % p_align:
            bad.append(f"segment {i}: offset/vaddr misaligned")
    arch = {183: "aarch64", 62: "x86_64", 40: "arm"}.get(e_machine, str(e_machine))
    if bad:
        return False, f"{name} ({arch}): " + "; ".join(bad)
    return True, f"{name} ({arch}): ok"


def iter_targets(path: Path):
    if path.is_dir():
        for p in sorted(path.rglob("*")):
            if p.is_file() and (p.suffix == ".so" or p.name.endswith("_cli") or p.suffix == ""):
                yield p.name, p.read_bytes()
    elif path.suffix in (".apk", ".aab"):
        with zipfile.ZipFile(path) as z:
            for n in sorted(z.namelist()):
                if n.endswith(".so") and "arm64-v8a" in n:
                    yield n, z.read(n)
    elif path.is_file():
        yield path.name, path.read_bytes()


def main(argv):
    if not argv:
        print(__doc__)
        return 2
    seen = 0
    failed = 0
    for a in argv:
        for name, data in iter_targets(Path(a)):
            if data[:4] != b"\x7fELF":
                continue
            seen += 1
            ok, msg = check_elf(data, name)
            print(("OK   " if ok else "FAIL ") + msg)
            failed += 0 if ok else 1
    if seen == 0:
        print("nothing to check")
        return 2
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
