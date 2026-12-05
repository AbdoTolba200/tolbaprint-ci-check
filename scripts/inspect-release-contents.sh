#!/usr/bin/env bash
# Spec 23.1: check what is actually inside a release APK or AAB (Flutter, Rust, native libs).
# Usage: scripts/inspect-release-contents.sh <file.apk|file.aab> [...]
# Prints sizes and fails if the Rust engine, the Flutter engine or the Flutter assets are missing.
# Written, not run.
set -u
[ "$#" -ge 1 ] || { echo "usage: $0 <apk|aab>..."; exit 2; }
status=0
for f in "$@"; do
  [ -f "$f" ] || { echo "::error::$f not found"; status=1; continue; }
  echo "== $f: $(stat -c%s "$f") bytes"
  listing=$(unzip -l "$f") || { echo "::error::cannot read $f"; status=1; continue; }
  echo "-- native libraries (bytes, path)"
  echo "$listing" | awk '$4 ~ /\.so$/ {print $1, $4}' | sort -k2
  echo "-- flutter_assets total bytes"
  echo "$listing" | awk '$4 ~ /flutter_assets\// {s+=$1} END {print s+0}'
  echo "-- largest 10 entries"
  echo "$listing" | awk 'NF>=4 && $1 ~ /^[0-9]+$/ {print $1, $4}' | sort -rn | head -10
  echo "$listing" | grep -q 'libprinter_core\.so' || { echo "::error::$f has no libprinter_core.so (Rust engine)"; status=1; }
  echo "$listing" | grep -q 'libflutter\.so' || { echo "::error::$f has no libflutter.so (Flutter engine)"; status=1; }
  echo "$listing" | grep -q 'flutter_assets/' || { echo "::error::$f has no flutter_assets"; status=1; }
done
exit $status
