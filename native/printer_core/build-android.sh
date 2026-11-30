#!/usr/bin/env bash
# Linux/macOS counterpart of build-android.ps1 (used by CI and non-Windows dev machines).
# Usage: build-android.sh [-o OUTPUT_DIR] [-a armeabi-v7a,arm64-v8a,x86_64] [-d]
set -euo pipefail

OUT_DIR=""
ABIS="armeabi-v7a,arm64-v8a,x86_64"
PROFILE_FLAG="--release"
while getopts "o:a:d" opt; do
  case "$opt" in
    o) OUT_DIR="$OPTARG" ;;
    a) ABIS="$OPTARG" ;;
    d) PROFILE_FLAG="" ;;
    *) echo "usage: $0 [-o out] [-a abis] [-d]" >&2; exit 2 ;;
  esac
done

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
[ -n "$OUT_DIR" ] || OUT_DIR="$REPO_ROOT/app/src/main/jniLibs"

# cargo may live in ~/.cargo/bin without being on PATH in non-interactive shells.
if ! command -v cargo >/dev/null 2>&1; then
  for bin in "${CARGO_HOME:-}/bin" "$HOME/.cargo/bin"; do
    if [ -x "$bin/cargo" ]; then PATH="$bin:$PATH"; break; fi
  done
fi
command -v cargo >/dev/null 2>&1 || { echo "cargo not found. Install Rust (https://rustup.rs)." >&2; exit 1; }
cargo ndk --version >/dev/null 2>&1 || { echo "cargo-ndk missing. Run: cargo install cargo-ndk --locked" >&2; exit 1; }

# Resolve the NDK: explicit env first, then the newest one under the SDK.
if [ -z "${ANDROID_NDK_HOME:-}" ]; then ANDROID_NDK_HOME="${ANDROID_NDK_ROOT:-}"; fi
if [ -z "$ANDROID_NDK_HOME" ] || [ ! -d "$ANDROID_NDK_HOME" ]; then
  for sdk in "${ANDROID_SDK_ROOT:-}" "${ANDROID_HOME:-}"; do
    if [ -n "$sdk" ] && [ -d "$sdk/ndk" ]; then
      latest="$(ls -1 "$sdk/ndk" | sort -V | tail -n 1)"
      if [ -n "$latest" ]; then ANDROID_NDK_HOME="$sdk/ndk/$latest"; break; fi
    fi
  done
fi
[ -d "${ANDROID_NDK_HOME:-/nonexistent}" ] || { echo "Android NDK not found. Set ANDROID_NDK_HOME or install it under <sdk>/ndk." >&2; exit 1; }
export ANDROID_NDK_HOME ANDROID_NDK_ROOT="$ANDROID_NDK_HOME"

echo "Rust Android build"
echo "  Cargo: $(command -v cargo)"
echo "  NDK:   $ANDROID_NDK_HOME"
echo "  Out:   $OUT_DIR"
echo "  ABIs:  $ABIS"

mkdir -p "$OUT_DIR"
TARGETS=()
IFS=',' read -r -a ABI_LIST <<< "$ABIS"
for abi in "${ABI_LIST[@]}"; do
  abi="$(echo "$abi" | tr -d '[:space:]')"
  [ -n "$abi" ] && TARGETS+=(-t "$abi")
done
[ "${#TARGETS[@]}" -gt 0 ] || { echo "No ABIs were provided." >&2; exit 1; }

cd "$SCRIPT_DIR"
# shellcheck disable=SC2086
cargo ndk "${TARGETS[@]}" -o "$OUT_DIR" build $PROFILE_FLAG
echo "Rust Android build completed."
