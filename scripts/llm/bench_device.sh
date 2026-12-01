#!/usr/bin/env bash
# Device benchmark: load time, tokens/s, peak RAM for Q4_K_M vs Q5_K_M vs Q8_0.
# Needs: adb, one arm64 phone with USB debugging. Not run in CI. Not part of the APK.
#
# 1. Build the CLI and libs for arm64 (NDK r28+):
#      cmake -S app/src/main/cpp -B build-llm-cli -DCMAKE_TOOLCHAIN_FILE=$ANDROID_NDK/build/cmake/android.toolchain.cmake \
#            -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 -DTOLBA_BUILD_CLI=ON -DCMAKE_BUILD_TYPE=Release
#      cmake --build build-llm-cli --target tolba_llm_cli -j
# 2. Download the GGUF files (IFM/Jais-3-0.9B-GGUF): Jais-3-0.9B-Q4_K_M.gguf, -Q5_K_M.gguf, -Q8_0.gguf
# 3. Run:  scripts/llm/bench_device.sh build-llm-cli /path/to/models 5 [threads]
#    (runs per prompt = 5; threads default 4). Close other apps, keep the phone cool and unplugged
#    from heavy use; the script waits between quants so thermal throttling does not skew the 2nd model.
set -euo pipefail
BUILD=${1:?build dir}; MODELS=${2:?models dir}; RUNS=${3:-5}; THREADS=${4:-4}
HERE=$(cd "$(dirname "$0")" && pwd)
OUT=bench_out; mkdir -p "$OUT"
DEV_DIR=/data/local/tmp/tolba
MODEL_NAME=$(adb shell getprop ro.product.model | tr -d '\r' | tr ' ' '_')
SOC=$(adb shell getprop ro.soc.model | tr -d '\r')
RAM=$(adb shell "grep MemTotal /proc/meminfo" | tr -d '\r')
echo "device=$MODEL_NAME soc=$SOC $RAM" | tee "$OUT/${MODEL_NAME}__info.txt"

adb shell "mkdir -p $DEV_DIR"
CLI=$(find "$BUILD" -name tolba_llm_cli -type f | head -1)
[ -n "$CLI" ] || { echo "tolba_llm_cli not found under $BUILD"; exit 1; }
adb push "$CLI" "$DEV_DIR/tolba_llm_cli" >/dev/null
find "$BUILD" \( -name 'libllama.so' -o -name 'libggml*.so' \) -type f | while read -r so; do adb push "$so" "$DEV_DIR/" >/dev/null; done
adb push "$HERE/bench_prompts.txt" "$DEV_DIR/prompts.txt" >/dev/null
adb shell "chmod +x $DEV_DIR/tolba_llm_cli"

for Q in Q4_K_M Q5_K_M Q8_0; do
  F="$MODELS/Jais-3-0.9B-$Q.gguf"
  [ -f "$F" ] || { echo "skip $Q: $F missing"; continue; }
  adb push "$F" "$DEV_DIR/model.gguf" >/dev/null
  # drop page cache effects: first run in a fresh process is the cold load number we report.
  echo "== $Q"
  adb shell "cd $DEV_DIR && LD_LIBRARY_PATH=$DEV_DIR ./tolba_llm_cli model.gguf $DEV_DIR prompts.txt $RUNS $THREADS 8000" \
    | tee "$OUT/${MODEL_NAME}__${Q}.jsonl"
  adb shell "rm -f $DEV_DIR/model.gguf"
  echo "cooling 90 s"; sleep 90
done
python3 "$HERE/summarize_bench.py" "$OUT"/${MODEL_NAME}__Q*.jsonl | tee "$OUT/${MODEL_NAME}__summary.md"
