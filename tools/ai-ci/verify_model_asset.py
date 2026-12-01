#!/usr/bin/env python3
"""Model file integrity check (stdlib only).
Usage:
  verify_model_asset.py --file model.gguf --sha256 HEX          # the file on disk
  verify_model_asset.py --apk app.apk --asset assets/models/x.gguf --sha256 HEX   # the copy inside the APK
HEX may be given as --sha256-file PATH (first token of the first line, `sha256sum` format accepted).
For an APK asset the entry must be STORED (uncompressed), as the user decision requires (copy to app storage on first run, SHA-256 verified).
Exit 0 ok, 1 mismatch / compressed, 2 bad input."""
import argparse, hashlib, sys, zipfile

def sha(stream):
    h = hashlib.sha256()
    for chunk in iter(lambda: stream.read(1 << 20), b""): h.update(chunk)
    return h.hexdigest()

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--file"); ap.add_argument("--apk"); ap.add_argument("--asset")
    ap.add_argument("--sha256"); ap.add_argument("--sha256-file")
    a = ap.parse_args()
    exp = a.sha256 or (open(a.sha256_file).readline().split()[0] if a.sha256_file else None)
    if not exp or len(exp) != 64: print("need a 64-hex --sha256 or --sha256-file", file=sys.stderr); return 2
    exp = exp.lower()
    try:
        if a.apk:
            with zipfile.ZipFile(a.apk) as zf:
                info = zf.getinfo(a.asset)
                if info.compress_type != zipfile.ZIP_STORED:
                    print(f"FAIL {a.asset} is compressed; it must be stored uncompressed (aaptOptions/androidResources noCompress)"); return 1
                got = sha(zf.open(info))
        else:
            got = sha(open(a.file, "rb"))
    except (KeyError, OSError, zipfile.BadZipFile) as e:
        print("bad input:", e, file=sys.stderr); return 2
    if got != exp: print(f"FAIL sha256 mismatch: expected {exp}, got {got}"); return 1
    print("OK sha256", got); return 0

if __name__ == "__main__":
    sys.exit(main())
