#!/usr/bin/env python3
"""16 KB page-size check for native libraries (stdlib only).
Usage: check_elf_align.py [--only-arm64] FILE.apk|FILE.so ...
For every lib/<abi>/*.so: every PT_LOAD segment must have p_align >= 16384 (0x4000) and the ELF must be 64-bit little endian for arm64-v8a.
For a library stored UNCOMPRESSED in an APK its data offset must also be a multiple of 16384 (zipalign -P 16).
A compressed library is reported as 'compressed' (extracted at install, so zip alignment does not apply; ELF alignment still does).
--only-arm64 also fails if any other ABI folder holds libraries (the AI build ships arm64-v8a only).
Exit 0 = ok, 1 = a check failed, 2 = bad input."""
import struct, sys, zipfile, io

PT_LOAD = 1
PAGE = 16384

def elf_loads(data):
    if data[:4] != b"\x7fELF": raise ValueError("not an ELF file")
    cls, endian = data[4], data[5]
    if cls != 2 or endian != 1: raise ValueError("only 64-bit little-endian ELF is supported (arm64-v8a)")
    e_phoff = struct.unpack_from("<Q", data, 32)[0]
    e_phentsize, e_phnum = struct.unpack_from("<HH", data, 54)
    out = []
    for i in range(e_phnum):
        off = e_phoff + i * e_phentsize
        p_type = struct.unpack_from("<I", data, off)[0]
        if p_type == PT_LOAD:
            p_offset, p_vaddr = struct.unpack_from("<QQ", data, off + 8)
            p_align = struct.unpack_from("<Q", data, off + 48)[0]
            out.append((p_offset, p_vaddr, p_align))
    return out

def check_so(name, data):
    errs = []
    try: loads = elf_loads(data)
    except Exception as e: return [f"{name}: {e}"]
    if not loads: errs.append(f"{name}: no PT_LOAD segment")
    for off, va, al in loads:
        if al < PAGE: errs.append(f"{name}: PT_LOAD p_align={al} < {PAGE}")
        if al and (off - va) % max(al, 1) != 0 and al >= PAGE: errs.append(f"{name}: PT_LOAD offset/vaddr not congruent mod {al}")
    return errs

def local_data_offset(zf, info):
    raw = zf.fp
    raw.seek(info.header_offset)
    h = raw.read(30)
    nlen, elen = struct.unpack("<HH", h[26:30])
    return info.header_offset + 30 + nlen + elen

def check_apk(path, only_arm64):
    errs = []; seen = []
    with zipfile.ZipFile(path) as zf:
        for info in zf.infolist():
            if not (info.filename.startswith("lib/") and info.filename.endswith(".so")): continue
            abi = info.filename.split("/")[1]
            seen.append(info.filename)
            if only_arm64 and abi != "arm64-v8a": errs.append(f"{info.filename}: ABI {abi} present, arm64-v8a only expected"); continue
            if abi != "arm64-v8a": continue
            errs += check_so(f"{path}!{info.filename}", zf.read(info.filename))
            if info.compress_type == zipfile.ZIP_STORED:
                off = local_data_offset(zf, info)
                if off % PAGE != 0: errs.append(f"{info.filename}: stored at offset {off}, not a multiple of {PAGE} (run zipalign -P 16)")
            else: print(f"note: {info.filename} is compressed (zip alignment not applicable)")
    if not seen: errs.append(f"{path}: no native libraries found")
    return errs, seen

def main(argv):
    only = "--only-arm64" in argv; files = [a for a in argv if not a.startswith("--")]
    if not files: print(__doc__); return 2
    errs = []
    for f in files:
        try:
            if f.endswith(".apk"):
                e, seen = check_apk(f, only); errs += e; print(f"{f}: checked {len(seen)} libraries")
            else:
                errs += check_so(f, open(f, "rb").read()); print(f"{f}: checked")
        except Exception as e:
            print("bad input:", e, file=sys.stderr); return 2
    for e in errs: print("FAIL", e)
    print("RESULT:", "16 KB alignment OK" if not errs else f"{len(errs)} problem(s)")
    return 0 if not errs else 1

if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
